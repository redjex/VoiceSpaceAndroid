package com.voicespace.app;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Locale;

/** Compact CPU exports of the same model families; pinned, resumable and SHA-256 checked. */
final class SpeechModels {
    interface Progress { void update(long completed, long total); }
    interface ConnectionFactory { HttpURLConnection open(URL url) throws IOException; }
    static final long RESERVE = 96L * 1024 * 1024;
    private static final String ASR = "https://huggingface.co/istupakov/gigaam-v3-onnx/resolve/322c3b29492673eb7d0b434bfa9dfb8653e34d02/";
    private static final String DIAR = "https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX/resolve/353b6f8ad2cac3580e982d7fbdf0a010786b0406/onnx/";
    static final String[][] FILES = {
        {"v3_e2e_rnnt_encoder.int8.onnx", "224570477", "4e0e076a6076cd110277e529b8ac8f32cd5297f7fbebad5341ae8ddb7d00817b", ASR},
        {"v3_e2e_rnnt_decoder.onnx", "4599910", "7b0a16d67fd2cb37061decc93c69e364a9ab27afee3c57495d55b1c974cf7231", ASR},
        {"v3_e2e_rnnt_joint.onnx", "2712896", "602ff7017a93311aad34df1437c8d7f49911353c13d6eae7a6ee7b041339465c", ASR},
        {"v3_e2e_rnnt_vocab.txt", "13354", "39abae20e692998290c574e606f11a9edef2902a1995463fcff63d1490cf22b7", ASR},
        {"model_quantized.onnx", "364375", "fff7d18c7439c9fdc1c6c4dfec924cb42d3344264ca879780dfaf7ee886e6c1e", DIAR},
        {"model_quantized.onnx_data", "120479872", "002d7483e1c865c35c82220fdb378f185ff213c6d35922b38ae421c8ec72c338", DIAR}
    };
    final File directory;
    private final String[][] manifest;
    private final ConnectionFactory connections;
    private final String mirror;
    private Context context;
    SpeechModels(Context context) {
        this(new File(context.getNoBackupFilesDir(), "speech-compact-v2"), FILES,
                url -> (HttpURLConnection) url.openConnection(), BuildConfig.MODEL_BASE_URL);
        this.context = context.getApplicationContext();
    }
    // Tiny manifests and injected connections exercise the real installer in Android tests.
    SpeechModels(File directory, String[][] manifest, ConnectionFactory connections) {
        this(directory, manifest, connections, "");
    }
    SpeechModels(File directory, String[][] manifest, ConnectionFactory connections, String mirror) {
        this.mirror = mirror;
        this.directory = directory; this.manifest = manifest; this.connections = connections;
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("Cannot create model directory");
    }
    boolean ready() {
        try {
            AtomicFile marker = new AtomicFile(new File(directory, ".verified"));
            if (!manifestStamp().equals(new String(marker.readFully(), StandardCharsets.UTF_8))) return false;
            for (String[] spec : manifest) if (new File(directory, spec[0]).length() != Long.parseLong(spec[1])) return false;
            return true;
        } catch (Exception error) { return false; }
    }
    long totalBytes() {
        long total = 0; for (String[] spec : manifest) total += Long.parseLong(spec[1]); return total;
    }
    long remainingBytes() {
        long remaining = 0;
        for (String[] spec : manifest) {
            long expected = Long.parseLong(spec[1]);
            if (new File(directory, spec[0]).length() == expected) continue;
            remaining += Math.max(0, expected - Math.min(expected, new File(directory, spec[0] + ".part").length()));
        }
        return remaining;
    }
    private String text(int id, Object... args) {
        // The file/connection-only constructor is also used by installer tests without a UI context.
        return context == null ? "Model operation: " + id : AppLanguage.wrap(context).getString(id, args);
    }
    String storageSummary() { return text(R.string.op_storage_summary, localizedMb(totalBytes()), localizedMb(directory.getUsableSpace())); }
    String localizedMb(long bytes) { return text(R.string.op_megabytes, (bytes + 999999) / 1000000); }
    void download(Progress progress) throws Exception {
        checkSpace(remainingBytes());
        long completed = 0, total = totalBytes();
        for (String[] spec : manifest) {
            interrupted();
            File target = new File(directory, spec[0]);
            long expected = Long.parseLong(spec[1]);
            if (target.length() == expected && spec[2].equals(hash(target))) {
                completed += expected; progress.update(completed, total); continue;
            }
            File partial = new File(directory, spec[0] + ".part");
            if (partial.length() > expected) Files.delete(partial.toPath());
            checkSpace(expected - partial.length());
            final long base = completed;
            downloadVerified(spec, partial, (bytes, ignored) -> progress.update(base + bytes, total));
            interrupted();
            Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            completed += expected; progress.update(completed, total);
        }
        interrupted();
        AtomicFile marker = new AtomicFile(new File(directory, ".verified"));
        FileOutputStream output = null;
        try {
            output = marker.startWrite();
            output.write(manifestStamp().getBytes(StandardCharsets.UTF_8));
            marker.finishWrite(output);
        } catch (Exception error) { if (output != null) marker.failWrite(output); throw error; }
    }
    private String failureDetail(IOException error) {
        if (error instanceof UnknownHostException)
            return text(R.string.op_dns_error, error.getMessage());
        return error.getMessage();
    }
    void downloadVerified(String[] spec, File partial, Progress progress) throws Exception {
        IOException last = null;
        long expected = Long.parseLong(spec[1]);
        for (int attempt = mirror.isEmpty() ? 0 : -1; attempt < 3; attempt++) {
            interrupted();
            String address = attempt < 0 ? mirror + spec[0]
                    : spec[3] + spec[0] + "?download=true&request=" + System.currentTimeMillis();
            try {
                String actual = partial.length() == expected ? hash(partial)
                        : transfer(new URL(address), expected, partial, progress);
                if (spec[2].equals(actual)) return;
                Files.deleteIfExists(partial.toPath());
                throw new IOException(text(R.string.op_checksum_error, spec[0]));
            } catch (IOException error) {
                last = error;
                if (context != null) Log.w("SpeechModels", "Download failed: " + spec[0], error);
                if (attempt >= 0 && error instanceof UnknownHostException) break;
            }
        }
        throw new IOException(text(R.string.op_file_download_error, spec[0], failureDetail(last)), last);
    }
    private String transfer(URL url, long expected, File partial, Progress progress) throws Exception {
        long offset = partial.length();
        for (int redirects = 0; redirects <= 8; redirects++) {
            interrupted();
            if (!"https".equals(url.getProtocol())) throw new IOException("HTTPS required");
            HttpURLConnection connection = connections.open(url);
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(20000); connection.setReadTimeout(20000);
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing redirect location");
                    url = new URL(url, location);
                    continue;
                }
                return receive(connection, status, offset, expected, partial, progress);
            } finally { connection.disconnect(); }
        }
        throw new IOException("Too many HTTPS redirects");
    }
    private String receive(HttpURLConnection connection, int status, long offset, long expected,
            File partial, Progress progress) throws Exception {
            if (status != 200 && status != 206) throw new IOException(text(R.string.op_http_error, status));
            if (status == 206) {
                String range = connection.getHeaderField("Content-Range");
                if (!("bytes " + offset + "-" + (expected - 1) + "/" + expected).equals(range))
                    throw new IOException(text(R.string.op_range_error));
            } else offset = 0; // Ignored Range: truncate, never append a second full file.
            checkSpace(expected - partial.length()); // A 200 replaces the existing prefix.
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (offset > 0) digestFile(partial, digest);
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(partial, offset > 0)) {
                byte[] bytes = new byte[65536]; int count; long received = offset;
                long lastUpdate = System.nanoTime();
                progress.update(received, expected);
                while ((count = input.read(bytes)) != -1) {
                    interrupted();
                    if (received + count > expected) throw new IOException(text(R.string.op_file_too_large));
                    output.write(bytes, 0, count); digest.update(bytes, 0, count); received += count;
                    long now = System.nanoTime();
                    if (now - lastUpdate >= 100_000_000L) {
                        progress.update(received, expected); lastUpdate = now;
                    }
                }
                if (received != expected) throw new IOException(text(R.string.op_connection_interrupted));
                output.getFD().sync();
                return hex(digest.digest());
            }
    }
    private void checkSpace(long required) throws IOException {
        if (directory.getUsableSpace() < required + RESERVE)
            throw new IOException(text(R.string.op_space_error, localizedMb(directory.getUsableSpace()), localizedMb(required), localizedMb(RESERVE)));
    }
    private String manifestStamp() throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (String[] spec : manifest) digest.update(String.join("|", spec).getBytes(StandardCharsets.UTF_8));
        return hex(digest.digest());
    }
    private static void interrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }
    private static String hash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digestFile(file, digest);
        return hex(digest.digest());
    }
    private static void digestFile(File file, MessageDigest digest) throws Exception {
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] bytes = new byte[65536]; int count;
            while ((count = input.read(bytes)) != -1) { interrupted(); digest.update(bytes, 0, count); }
        }
    }
    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder();
        for (byte b : bytes) value.append(String.format(Locale.ROOT, "%02x", b & 255)); return value.toString();
    }
}
