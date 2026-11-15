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
    SpeechModels(Context context) {
        this(new File(context.getNoBackupFilesDir(), "speech-compact-v2"), FILES,
                url -> (HttpURLConnection) url.openConnection());
    }
    // Tiny manifests and injected connections exercise the real installer in Android tests.
    SpeechModels(File directory, String[][] manifest, ConnectionFactory connections) {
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
    String storageSummary() { return "Пакет " + mb(totalBytes()) + " · свободно " + mb(directory.getUsableSpace()); }
    static String mb(long bytes) { return String.format(Locale.ROOT, "%d МБ", (bytes + 999999) / 1000000); }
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
            IOException last = null;
            for (int attempt = 0; attempt < 3; attempt++) {
                interrupted();
                try {
                    transfer(spec, partial, (bytes, ignored) -> progress.update(base + bytes, total));
                    last = null; break;
                } catch (IOException network) {
                    last = network;
                    // DNS failures are cached by Android. Immediate retries only repeat the
                    // same failure (and can multiply the resolver's long timeout).
                    Log.w("SpeechModels", "Download failed: " + spec[0] + ", attempt " + (attempt + 1), network);
                    if (network instanceof UnknownHostException) break;
                }
            }
            if (last != null) throw new IOException("Не удалось скачать «" + spec[0] + "». Проверьте интернет. "
                    + "Скачанная часть сохранена — загрузку можно продолжить.\n" + failureDetail(last), last);
            interrupted();
            if (partial.length() != expected || !spec[2].equals(hash(partial))) {
                Files.deleteIfExists(partial.toPath());
                throw new IOException("Файл «" + spec[0] + "» не прошёл проверку SHA-256. Повторите загрузку; повреждённая часть удалена.");
            }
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
    private static String failureDetail(IOException error) {
        if (error instanceof UnknownHostException)
            return "Не удалось определить адрес сервера моделей (DNS). Проверьте DNS, VPN и подключение устройства. "
                    + "В Android Emulator проверьте DNS эмулятора и перезапустите его с рабочим -dns-server.\n"
                    + error.getMessage();
        return error.getMessage();
    }
    private void transfer(String[] spec, File partial, Progress progress) throws Exception {
        long expected = Long.parseLong(spec[1]), offset = partial.length();
        if (offset == expected) return;
        // Fresh resolver URLs avoid stale signed CDN redirects cached by proxies.
        URL url = new URL(spec[3] + spec[0] + "?download=true&request=" + System.currentTimeMillis());
        HttpURLConnection connection = connections.open(url);
        connection.setConnectTimeout(20000); connection.setReadTimeout(20000);
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
        try {
            int status = connection.getResponseCode();
            if (status != 200 && status != 206) throw new IOException("Сервер моделей: HTTP " + status);
            if (status == 206) {
                String range = connection.getHeaderField("Content-Range");
                if (!("bytes " + offset + "-" + (expected - 1) + "/" + expected).equals(range))
                    throw new IOException("Сервер вернул некорректный диапазон загрузки");
            } else offset = 0; // Ignored Range: truncate, never append a second full file.
            checkSpace(expected - offset);
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(partial, offset > 0)) {
                byte[] bytes = new byte[65536]; int count; long received = offset;
                progress.update(received, expected);
                while ((count = input.read(bytes)) != -1) {
                    interrupted();
                    if (received + count > expected) throw new IOException("Размер файла больше ожидаемого");
                    output.write(bytes, 0, count); received += count; progress.update(received, expected);
                }
                output.getFD().sync();
                if (received != expected) throw new IOException("Соединение прервано");
            }
        } finally { connection.disconnect(); }
    }
    private void checkSpace(long required) throws IOException {
        if (directory.getUsableSpace() < required + RESERVE)
            throw new IOException("Недостаточно места. Свободно: " + mb(directory.getUsableSpace())
                    + ". Для загрузки нужно ещё " + mb(required) + " и " + mb(RESERVE) + " запаса. Освободите место и повторите.");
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
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] bytes = new byte[65536]; int count;
            while ((count = input.read(bytes)) != -1) { interrupted(); digest.update(bytes, 0, count); }
        }
        return hex(digest.digest());
    }
    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder();
        for (byte b : bytes) value.append(String.format(Locale.ROOT, "%02x", b & 255)); return value.toString();
    }
}
