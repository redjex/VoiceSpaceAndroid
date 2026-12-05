package com.voicespace.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Background, non-blocking RSA-2048 encrypted chat sync. Never blocks local usage. */
final class CloudSync {
    private static final String KEY_ALIAS = "voicespace_sync_wrap";
    private static final String PREFS = "sync_keys";
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final AtomicInteger GENERATION = new AtomicInteger();

    private static final class Pending {
        final RecordingStore store;
        final String userId, token;
        final Runnable onMerged;
        Pending(RecordingStore store, String userId, String token, Runnable onMerged) {
            this.store = store; this.userId = userId; this.token = token; this.onMerged = onMerged;
        }
    }

    private final Context context;
    private final Object lock = new Object();
    private boolean running;
    private Pending pending;
    private volatile String cachedServerKeyId;
    private volatile PublicKey cachedServerPublicKey;

    CloudSync(Context context) {
        this.context = context.getApplicationContext();
    }

    void cancel() {
        GENERATION.incrementAndGet();
        synchronized (lock) { pending = null; }
    }

    void syncAsync(RecordingStore store, String userId, String token, Runnable onMerged) {
        if (store == null || userId == null || userId.isEmpty()
                || token == null || token.isEmpty() || BuildConfig.AUTH_BASE_URL.isEmpty()) return;
        Pending job = new Pending(store, userId, token, onMerged);
        synchronized (lock) {
            if (running) { pending = job; return; }
            running = true;
        }
        dispatch(job);
    }

    private void dispatch(Pending job) {
        final int gen = GENERATION.get();
        WORKER.execute(() -> {
            try {
                if (gen != GENERATION.get()) return;
                boolean merged = syncBlocking(job.store, job.userId, job.token, gen);
                if (merged && gen == GENERATION.get() && job.onMerged != null) job.onMerged.run();
            } catch (Exception ignored) {
                /* Offline or transient server failure: keep local data untouched and retry later. */
            } finally {
                Pending next;
                synchronized (lock) {
                    next = pending;
                    pending = null;
                    if (next == null) running = false;
                }
                if (next != null) dispatch(next);
            }
        });
    }

    private boolean syncBlocking(RecordingStore store, String userId, String token, int gen) throws Exception {
        KeyPair deviceKey = loadOrCreateDeviceKey();
        String clientKeyId = SyncCrypto.keyId(deviceKey.getPublic());
        ensureServerKey(token);
        if (gen != GENERATION.get()) return false;
        ensureDeviceKeyRegistered(userId, clientKeyId, deviceKey.getPublic(), token);

        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<RecordingStore.Entry> local = store.list();
        for (RecordingStore.Entry entry : local) {
            if (gen != GENERATION.get()) return false;
            if ("recording".equals(entry.status) || "processing".equals(entry.status)) continue;
            if (entry.id == null || !entry.id.matches(RecordingStore.UUID_PATTERN)) continue;
            if (entry.segments.isEmpty()) continue;
            // Strict account isolation: never upload another account's synced entries.
            if (entry.ownerId != null && !entry.ownerId.isEmpty() && !userId.equals(entry.ownerId)) continue;
            long version = Math.max(entry.updatedAt, Math.max(entry.createdAt, 1L));
            String uploadedKey = "up_" + userId + "_" + entry.id;
            if (prefs.getLong(uploadedKey, 0L) >= version) continue;
            try {
                uploadEntry(entry, userId, clientKeyId, deviceKey.getPublic(), token);
                store.claimOwner(entry.id, userId);
                prefs.edit().putLong(uploadedKey, version).apply();
            } catch (SyncHttpError error) {
                if (error.status == 401) throw error;
                /* Skip single bad/oversized entry without aborting remaining sync. */
            }
        }

        String cursorKey = "cursor_" + userId + "_" + clientKeyId;
        long cursor = prefs.getLong(cursorKey, 0L);
        boolean merged = false;
        for (int page = 0; page < 50; page++) {
            if (gen != GENERATION.get()) return merged;
            JSONObject remote = request("GET",
                    "/sync/chats?clientKeyId=" + URLEncoder.encode(clientKeyId, "UTF-8")
                            + "&since=" + cursor + "&limit=50", null, token);
            JSONArray chats = remote.optJSONArray("chats");
            if (chats != null) {
                for (int i = 0; i < chats.length(); i++) {
                    if (gen != GENERATION.get()) return merged;
                    JSONObject item = chats.optJSONObject(i);
                    if (item == null) continue;
                    String id = item.optString("id", "");
                    if (!id.matches(RecordingStore.UUID_PATTERN)) continue;
                    try {
                        SyncCrypto.Envelope env = new SyncCrypto.Envelope(
                                item.getString("iv"),
                                item.getString("ciphertext"),
                                item.getString("wrappedKeyClient"),
                                "");
                        byte[] plain = SyncCrypto.decrypt(env, userId, id, deviceKey.getPrivate());
                        RecordingStore.Entry entry = parseEntry(
                                new JSONObject(new String(plain, StandardCharsets.UTF_8)), id, userId);
                        if (entry != null && gen == GENERATION.get() && store.saveSynced(entry)) merged = true;
                    } catch (Exception ignored) {
                        /* Skip undecryptable or malformed record without breaking remaining chats. */
                    }
                }
            }
            long nextCursor = remote.optLong("nextCursor", cursor);
            if (nextCursor > cursor) {
                cursor = nextCursor;
                prefs.edit().putLong(cursorKey, cursor).apply();
            }
            if (!remote.optBoolean("hasMore", false)) break;
        }
        return merged;
    }

    private void uploadEntry(RecordingStore.Entry entry, String userId, String clientKeyId,
            PublicKey clientPublic, String token) throws Exception {
        byte[] payload = serializeEntry(entry).toString().getBytes(StandardCharsets.UTF_8);
        for (int attempt = 0; attempt < 2; attempt++) {
            ensureServerKey(token);
            SyncCrypto.Envelope env = SyncCrypto.encrypt(payload, userId, entry.id, clientPublic, cachedServerPublicKey);
            JSONObject body = new JSONObject()
                    .put("updatedAt", Math.max(entry.updatedAt, Math.max(entry.createdAt, 1L)))
                    .put("iv", env.iv)
                    .put("ciphertext", env.ciphertext)
                    .put("wrappedKeyClient", env.wrappedKeyClient)
                    .put("wrappedKeyServer", env.wrappedKeyServer)
                    .put("clientKeyId", clientKeyId)
                    .put("serverKeyId", cachedServerKeyId);
            try {
                request("PUT", "/sync/chats/" + entry.id, body, token);
                return;
            } catch (SyncHttpError error) {
                if (error.status == 409 && attempt == 0) {
                    cachedServerKeyId = null;
                    cachedServerPublicKey = null;
                    continue;
                }
                throw error;
            }
        }
    }

    private void ensureServerKey(String token) throws Exception {
        if (cachedServerPublicKey != null && cachedServerKeyId != null) return;
        JSONObject response = request("GET", "/sync/public-key", null, token);
        PublicKey key = SyncCrypto.parsePublicPem(response.getString("publicKeyPem"));
        String computedId = SyncCrypto.keyId(key);
        if (!computedId.equals(response.optString("keyId"))) {
            throw new IllegalStateException("Server key fingerprint mismatch");
        }
        cachedServerPublicKey = key;
        cachedServerKeyId = computedId;
    }

    private void ensureDeviceKeyRegistered(String userId, String clientKeyId,
            PublicKey publicKey, String token) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String marker = userId + ":" + clientKeyId;
        if (marker.equals(prefs.getString("registered", null))) return;
        JSONObject body = new JSONObject().put("publicKeyPem", SyncCrypto.toPublicPem(publicKey));
        request("POST", "/sync/device-key", body, token);
        prefs.edit().putString("registered", marker).apply();
    }

    private static JSONObject serializeEntry(RecordingStore.Entry entry) throws Exception {
        JSONObject json = new JSONObject()
                .put("id", entry.id)
                .put("title", entry.title == null ? "" : entry.title)
                .put("status", entry.status == null ? "completed" : entry.status)
                .put("createdAt", entry.createdAt)
                .put("updatedAt", Math.max(entry.updatedAt, entry.createdAt))
                .put("durationMs", entry.durationMs)
                .put("speakerCount", entry.speakerCount);
        JSONArray segments = new JSONArray();
        for (RecordingStore.Segment s : entry.segments) {
            segments.put(new JSONObject()
                    .put("startMs", s.startMs)
                    .put("endMs", s.endMs)
                    .put("speaker", s.speaker == null ? "" : s.speaker)
                    .put("text", s.text == null ? "" : s.text));
        }
        json.put("segments", segments);
        return json;
    }

    private static String sanitizeStatus(String status) {
        if ("completed".equals(status) || "speaker_error".equals(status)
                || "no_speech".equals(status) || "saved".equals(status) || "failed".equals(status)) {
            return status;
        }
        return "completed";
    }

    private static RecordingStore.Entry parseEntry(JSONObject json, String expectedId, String ownerId) throws Exception {
        if (!expectedId.equals(json.optString("id"))) return null;
        RecordingStore.Entry entry = new RecordingStore.Entry();
        entry.id = expectedId;
        entry.title = json.optString("title", "");
        entry.status = sanitizeStatus(json.optString("status", "completed"));
        entry.ownerId = ownerId;
        entry.createdAt = json.optLong("createdAt", 0L);
        entry.updatedAt = Math.max(json.optLong("updatedAt", entry.createdAt), entry.createdAt);
        entry.durationMs = json.optLong("durationMs", 0L);
        entry.speakerCount = json.optInt("speakerCount", 0);
        entry.audioPath = "";
        JSONArray segments = json.optJSONArray("segments");
        if (segments != null) {
            for (int i = 0; i < segments.length(); i++) {
                JSONObject item = segments.getJSONObject(i);
                RecordingStore.Segment s = new RecordingStore.Segment();
                s.startMs = item.optLong("startMs", 0L);
                s.endMs = item.optLong("endMs", 0L);
                s.speaker = item.optString("speaker", "");
                s.text = item.optString("text", "");
                entry.segments.add(s);
            }
        }
        return entry;
    }

    private synchronized KeyPair loadOrCreateDeviceKey() throws Exception {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String pubPem = prefs.getString("rsa_pub", null);
        String packedPriv = prefs.getString("rsa_priv", null);
        if (pubPem != null && packedPriv != null) {
            byte[] privDer = null;
            try {
                PublicKey pub = SyncCrypto.parsePublicPem(pubPem);
                privDer = decryptLocal(packedPriv);
                PrivateKey priv = SyncCrypto.parsePrivateDer(privDer);
                return new KeyPair(pub, priv);
            } catch (GeneralSecurityException | IllegalArgumentException broken) {
                deleteWrapKey();
                prefs.edit().remove("rsa_pub").remove("rsa_priv").remove("registered").commit();
            } finally {
                if (privDer != null) Arrays.fill(privDer, (byte) 0);
            }
        }
        KeyPair created = SyncCrypto.generateKeyPair();
        byte[] encodedPriv = created.getPrivate().getEncoded();
        try {
            String newPubPem = SyncCrypto.toPublicPem(created.getPublic());
            String newPrivPacked = encryptLocal(encodedPriv);
            if (!prefs.edit().putString("rsa_pub", newPubPem).putString("rsa_priv", newPrivPacked)
                    .remove("registered").commit()) {
                throw new IOException("Cannot persist device sync key");
            }
            return created;
        } finally {
            if (encodedPriv != null) Arrays.fill(encodedPriv, (byte) 0);
        }
    }

    private void deleteWrapKey() {
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS);
        } catch (Exception ignored) { }
    }

    private SecretKey wrapKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(KEY_ALIAS)) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
            generator.generateKey();
        }
        return (SecretKey) store.getKey(KEY_ALIAS, null);
    }

    private String encryptLocal(byte[] plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey());
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(cipher.doFinal(plain), Base64.NO_WRAP);
    }

    private byte[] decryptLocal(String packed) throws Exception {
        String[] parts = packed.split(":");
        if (parts.length != 2) throw new IllegalArgumentException("Malformed wrapped key");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, wrapKey(),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP));
    }

    private JSONObject request(String method, String path, JSONObject body, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(BuildConfig.AUTH_BASE_URL + path).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(20000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        try {
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            InputStream source = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (source == null) throw new SyncHttpError(code, "network_error");
            try (InputStream in = source; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                    if (out.size() > MAX_RESPONSE_BYTES) throw new SyncHttpError(code, "response_too_large");
                }
                JSONObject json = new JSONObject(out.toString("UTF-8"));
                if (code >= 300) throw new SyncHttpError(code, json.optString("error", "sync_error"));
                return json;
            }
        } finally {
            conn.disconnect();
        }
    }

    static final class SyncHttpError extends Exception {
        final int status;
        SyncHttpError(int status, String code) { super(code); this.status = status; }
    }
}
