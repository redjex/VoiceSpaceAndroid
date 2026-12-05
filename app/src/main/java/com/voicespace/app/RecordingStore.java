package com.voicespace.app;

import android.content.Context;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Private, per-account audio and atomic transcript metadata. Never synced implicitly. */
public final class RecordingStore {
    public static final class Segment {
        public long startMs, endMs;
        public String speaker = "", text = "";
    }
    public static final class Entry {
        public String id, title, audioPath = "", status = "awaiting_models", ownerId = "";
        public long createdAt, updatedAt, durationMs;
        public int speakerCount;
        public List<Segment> segments = new ArrayList<>();
        boolean hasCompleteText() {
            return !segments.isEmpty() && ("completed".equals(status) || "speaker_error".equals(status));
        }
        Entry snapshot() {
            Entry copy = new Entry();
            copy.id = id; copy.title = title; copy.audioPath = audioPath; copy.status = status; copy.ownerId = ownerId;
            copy.createdAt = createdAt; copy.updatedAt = updatedAt; copy.durationMs = durationMs; copy.speakerCount = speakerCount;
            copy.segments = new ArrayList<>(segments);
            return copy;
        }
    }
    static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private final File directory;

    public RecordingStore(Context context) {
        directory = new File(context.getFilesDir(), "recordings/local");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("Cannot open recording storage");
        migrateLegacy(new File(context.getFilesDir(), "recordings"), directory);
        migrateLegacy(new File(context.getFilesDir(), "local-recordings"), directory);
    }
    public RecordingStore(Context context, String owner) {
        this(context, owner, false);
    }
    RecordingStore(Context context, String owner, boolean local) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(owner.getBytes(StandardCharsets.UTF_8));
            StringBuilder key = new StringBuilder();
            for (byte value : digest) key.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
            directory = new File(context.getFilesDir(), (local ? "local-recordings/" : "recordings/") + key);
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("recordings directory");
        } catch (Exception error) { throw new IllegalStateException("Cannot open recording storage", error); }
    }
    static void migrateLegacy(File root, File target) {
        File[] folders = root.listFiles();
        if (folders == null) return;
        for (File folder : folders) {
            if (!folder.isDirectory() || folder.equals(target)) continue;
            File[] files = folder.listFiles();
            if (files != null) for (File file : files) {
                if (!file.isFile()) continue;
                File dest = new File(target, file.getName());
                if (!dest.exists()) file.renameTo(dest);
            }
            File[] remaining = folder.listFiles();
            if (remaining != null && remaining.length == 0) folder.delete();
        }
    }
    public Entry create(String title, String extension) {
        Entry entry = new Entry();
        entry.id = UUID.randomUUID().toString();
        entry.title = title;
        entry.createdAt = System.currentTimeMillis();
        entry.updatedAt = entry.createdAt;
        entry.audioPath = new File(directory, entry.id + extension).getAbsolutePath();
        return entry;
    }
    private File metadata(String id) {
        if (id == null || !id.matches(UUID_PATTERN)) throw new IllegalArgumentException("Invalid recording id");
        return new File(directory, id + ".json");
    }
    public synchronized void save(Entry entry) throws Exception {
        entry.updatedAt = Math.max(entry.updatedAt, Math.max(entry.createdAt, System.currentTimeMillis()));
        writeEntry(entry);
    }
    public synchronized void claimOwner(String id, String ownerId) {
        if (id == null || !id.matches(UUID_PATTERN) || ownerId == null || ownerId.isEmpty()) return;
        File meta = metadata(id);
        if (!meta.isFile()) return;
        try {
            Entry existing = readEntry(meta);
            if (existing != null && (existing.ownerId == null || existing.ownerId.isEmpty())) {
                existing.ownerId = ownerId;
                writeEntry(existing);
            }
        } catch (Exception ignored) { }
    }
    public synchronized boolean saveSynced(Entry remote) throws Exception {
        if (remote == null || remote.id == null || !remote.id.matches(UUID_PATTERN)) return false;
        File meta = metadata(remote.id);
        if (meta.isFile()) {
            Entry existing;
            try { existing = readEntry(meta); }
            catch (Exception unreadable) { return false; }
            if (existing == null) return false;
            if ("recording".equals(existing.status) || "processing".equals(existing.status)) return false;
            if (existing.updatedAt >= remote.updatedAt) return false;
            if (existing.audioPath != null && !existing.audioPath.isEmpty()) remote.audioPath = existing.audioPath;
        }
        if (remote.audioPath == null) remote.audioPath = "";
        if (remote.audioPath.isEmpty() && remote.segments.isEmpty()) return false;
        writeEntry(remote);
        return true;
    }
    private void writeEntry(Entry entry) throws Exception {
        String audioFile = entry.audioPath == null || entry.audioPath.isEmpty() ? "" : new File(entry.audioPath).getName();
        JSONObject json = new JSONObject().put("id", entry.id).put("title", entry.title)
                .put("audioFile", audioFile).put("status", entry.status)
                .put("ownerId", entry.ownerId == null ? "" : entry.ownerId)
                .put("createdAt", entry.createdAt).put("updatedAt", Math.max(entry.updatedAt, entry.createdAt))
                .put("durationMs", entry.durationMs).put("speakerCount", entry.speakerCount);
        JSONArray segments = new JSONArray();
        for (Segment segment : entry.segments) segments.put(new JSONObject().put("startMs", segment.startMs)
                .put("endMs", segment.endMs).put("speaker", segment.speaker).put("text", segment.text));
        json.put("segments", segments);
        AtomicFile file = new AtomicFile(metadata(entry.id));
        FileOutputStream output = null;
        try {
            output = file.startWrite();
            output.write(json.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch (Exception error) { if (output != null) file.failWrite(output); throw error; }
    }
    private Entry readEntry(File file) throws Exception {
        JSONObject json = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8));
        Entry entry = new Entry();
        entry.id = json.getString("id");
        entry.title = json.getString("title");
        String audioName = json.optString("audioFile", "");
        if (!audioName.isEmpty()) {
            File audio = new File(directory, audioName);
            if (!audio.getCanonicalFile().getParentFile().equals(directory.getCanonicalFile()) || !audio.isFile()) return null;
            entry.audioPath = audio.getAbsolutePath();
        } else {
            entry.audioPath = "";
        }
        entry.createdAt = json.getLong("createdAt");
        entry.updatedAt = json.optLong("updatedAt", entry.createdAt);
        entry.durationMs = json.getLong("durationMs");
        entry.status = json.optString("status", "awaiting_models");
        entry.ownerId = json.optString("ownerId", "");
        entry.speakerCount = json.optInt("speakerCount");
        JSONArray segments = json.optJSONArray("segments");
        if (segments != null) for (int i = 0; i < segments.length(); i++) {
            JSONObject item = segments.getJSONObject(i);
            Segment segment = new Segment();
            segment.startMs = item.getLong("startMs"); segment.endMs = item.getLong("endMs");
            segment.speaker = item.getString("speaker"); segment.text = item.getString("text");
            entry.segments.add(segment);
        }
        if (entry.audioPath.isEmpty() && entry.segments.isEmpty()) return null;
        return entry;
    }
    public synchronized List<Entry> list() {
        List<Entry> entries = new ArrayList<>();
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".json"));
        if (files != null) for (File file : files) {
            try {
                Entry entry = readEntry(file);
                if (entry != null) entries.add(entry);
            } catch (Exception ignored) { /* One damaged record must not hide the remaining files. */ }
        }
        entries.sort(Comparator.comparingLong((Entry entry) -> entry.createdAt).reversed());
        return entries;
    }
    public synchronized List<Entry> recoverInterrupted() {
        List<Entry> entries = list();
        for (Entry entry : entries) if ("recording".equals(entry.status) || "processing".equals(entry.status)) {
            long previousDuration = entry.durationMs;
            String previousStatus = entry.status;
            try {
                if ("recording".equals(entry.status)) entry.durationMs = PcmRecorder.recover(new File(entry.audioPath));
                entry.status = entry.durationMs > 0 ? "saved" : "failed";
                save(entry);
            } catch (Exception ignored) {
                entry.durationMs = previousDuration; entry.status = previousStatus;
            }
        }
        return entries;
    }
}
