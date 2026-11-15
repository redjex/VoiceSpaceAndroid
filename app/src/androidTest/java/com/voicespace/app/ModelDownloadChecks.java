package com.voicespace.app;

import android.app.Instrumentation;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.FileVisitResult;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Exercises the real installer with tiny files; never opens a real connection or shared model directory. */
final class ModelDownloadChecks {
    private static final byte[] MODEL = "tiny-pinned-model-payload".getBytes(StandardCharsets.UTF_8);
    private static final String NAME = "fixture.onnx";
    private static final int PREFIX = 5;

    static String run(Instrumentation test) throws Exception {
        require(!Thread.currentThread().isInterrupted(), "test thread must not already be interrupted");
        Path root = Files.createTempDirectory(test.getTargetContext().getCacheDir().toPath(), "model-download-checks-");
        try {
            fullInstallAndVerifiedSkip(root.resolve("full").toFile());
            resume(root.resolve("resume").toFile());
            ignoredRange(root.resolve("ignored-range").toFile());
            interruptedThenResume(root.resolve("interrupted").toFile());
            wrongHash(root.resolve("wrong-hash").toFile());
            wrongRange(root.resolve("wrong-range").toFile());
            wrongEndRange(root.resolve("wrong-end-range").toFile());
            forbidden(root.resolve("forbidden").toFile());
            dnsFailure(root.resolve("dns-failure").toFile());
            return "PASS model downloads: HTTP 200/SHA/readiness, verified network skip, 206 Range resume, "
                    + "ignored Range truncation, interrupted resume, corrupt-part removal, invalid Content-Range, HTTP 403, DNS diagnostics; fake HTTP only.";
        } finally {
            // Walk only the unique directory this invocation created; do not follow symbolic links.
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    Files.delete(file); return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                    if (error != null) throw error;
                    Files.delete(directory); return FileVisitResult.CONTINUE;
                }
            });
        }
    }

    private static void fullInstallAndVerifiedSkip(File directory) throws Exception {
        byte[] vocabulary = "one\ntwo\n".getBytes(StandardCharsets.UTF_8);
        Script connections = new Script(response(200, MODEL, null), response(200, vocabulary, null));
        String[][] manifest = {spec(NAME, MODEL), spec("fixture.txt", vocabulary)};
        SpeechModels models = new SpeechModels(directory, manifest, connections);
        require(!models.ready(), "fresh install is not ready");
        require(models.totalBytes() == MODEL.length + vocabulary.length, "manifest total bytes");
        require(models.remainingBytes() == models.totalBytes(), "fresh remaining bytes");
        Progress progress = new Progress(models.totalBytes());
        models.download(progress);
        require(models.ready(), "200 install writes readiness marker");
        require(new File(directory, ".verified").isFile(), "verification marker exists");
        require(models.remainingBytes() == 0, "installed remaining bytes");
        installed(directory, NAME, MODEL);
        installed(directory, "fixture.txt", vocabulary);
        progress.finished();
        connections.exhausted();
        for (FakeConnection connection : connections.responses) {
            require(connection.getRequestProperty("Range") == null, "fresh request has no Range");
            require("identity".equals(connection.getRequestProperty("Accept-Encoding")), "identity encoding");
        }
        // A fresh installer instance must trust verified files without opening any connection.
        Script noNetwork = new Script();
        SpeechModels reopened = new SpeechModels(directory, manifest, noNetwork);
        require(reopened.ready(), "readiness survives installer recreation");
        Progress skipped = new Progress(reopened.totalBytes());
        reopened.download(skipped);
        skipped.finished();
        noNetwork.exhausted();
        require(reopened.ready(), "verified skip remains ready");
    }

    private static void resume(File directory) throws Exception {
        Script connections = new Script(response(206, tail(), validRange()));
        SpeechModels models = model(directory, connections);
        seedPart(directory);
        require(models.remainingBytes() == MODEL.length - PREFIX, "partial reduces remaining bytes");
        Progress progress = new Progress(MODEL.length);
        models.download(progress);
        require(progress.first == PREFIX, "resume progress starts at existing prefix");
        progress.finished();
        require(models.ready(), "206 resume ready");
        installed(directory, NAME, MODEL);
        rangeRequest(connections.responses.get(0));
        connections.exhausted();
    }

    private static void ignoredRange(File directory) throws Exception {
        Script connections = new Script(response(200, MODEL, null));
        SpeechModels models = model(directory, connections);
        seedPart(directory);
        Progress progress = new Progress(MODEL.length);
        models.download(progress);
        require(progress.first == 0, "ignored Range resets progress");
        progress.finished();
        require(models.ready(), "ignored Range install ready");
        installed(directory, NAME, MODEL); // Exact bytes prove replacement, not prefix + full body.
        rangeRequest(connections.responses.get(0));
        connections.exhausted();
    }

    private static void interruptedThenResume(File directory) throws Exception {
        FakeConnection initial = response(200, MODEL, null);
        initial.chunkSize = PREFIX;
        Script connections = new Script(initial, response(206, tail(), validRange()));
        SpeechModels models = model(directory, connections);
        boolean interrupted = false;
        try {
            models.download((completed, total) -> {
                if (completed == PREFIX) Thread.currentThread().interrupt();
            });
        } catch (InterruptedException expected) {
            interrupted = true;
        } finally {
            // This test alone set the flag; clear it so subsequent checks and the parent can run.
            Thread.interrupted();
        }
        require(interrupted, "download propagates thread interruption");
        require(connections.opened == 1 && initial.disconnected, "interruption closes connection without retries");
        require(!models.ready(), "interrupted download is not ready");
        require(Arrays.equals(Files.readAllBytes(part(directory).toPath()), Arrays.copyOf(MODEL, PREFIX)),
                "interruption preserves only written prefix");
        Progress progress = new Progress(MODEL.length);
        models.download(progress);
        require(progress.first == PREFIX, "interrupted resume keeps progress");
        progress.finished();
        require(models.ready(), "interrupted download can resume");
        installed(directory, NAME, MODEL);
        rangeRequest(connections.responses.get(1));
        connections.exhausted();
    }

    private static void wrongHash(File directory) throws Exception {
        byte[] corrupt = MODEL.clone(); corrupt[0] ^= 1;
        Script connections = new Script(response(200, corrupt, null));
        SpeechModels models = model(directory, connections);
        IOException failure = fails(models, new Progress(MODEL.length));
        require(failure.getMessage().contains("SHA-256"), "wrong hash reports verification failure");
        require(!models.ready(), "wrong hash is not ready");
        require(!part(directory).exists(), "corrupt part is removed");
        require(!new File(directory, NAME).exists(), "corrupt file is not promoted");
        require(!new File(directory, ".verified").exists(), "wrong hash has no verification marker");
        connections.exhausted();
    }

    private static void wrongRange(File directory) throws Exception {
        String wrong = "bytes " + (PREFIX + 1) + "-" + (MODEL.length - 1) + "/" + MODEL.length;
        Script connections = new Script(response(206, tail(), wrong), response(206, tail(), wrong),
                response(206, tail(), wrong));
        SpeechModels models = model(directory, connections);
        seedPart(directory);
        IOException failure = fails(models, new Progress(MODEL.length));
        require(failure.getCause() instanceof IOException, "invalid range surfaces transfer failure");
        require(!models.ready(), "invalid Content-Range is not ready");
        require(Arrays.equals(Files.readAllBytes(part(directory).toPath()), Arrays.copyOf(MODEL, PREFIX)),
                "invalid Content-Range leaves prefix untouched");
        require(!new File(directory, NAME).exists(), "invalid range is not promoted");
        for (FakeConnection connection : connections.responses) {
            rangeRequest(connection);
            require(!connection.inputOpened, "invalid range rejected before body read");
        }
        connections.exhausted();
    }

    private static void forbidden(File directory) throws Exception {
        Script connections = new Script(response(403, new byte[0], null), response(403, new byte[0], null),
                response(403, new byte[0], null));
        SpeechModels models = model(directory, connections);
        seedPart(directory);
        IOException failure = fails(models, new Progress(MODEL.length));
        require(failure.getMessage().contains("403"), "HTTP failure includes status");
        require(!models.ready(), "403 is not ready");
        require(Arrays.equals(Files.readAllBytes(part(directory).toPath()), Arrays.copyOf(MODEL, PREFIX)),
                "403 preserves resumable prefix");
        require(models.remainingBytes() == MODEL.length - PREFIX, "403 preserves remaining progress");
        for (FakeConnection connection : connections.responses) {
            rangeRequest(connection);
            require(!connection.inputOpened, "403 body not opened");
        }
        connections.exhausted();
    }
    private static void dnsFailure(File directory) throws Exception {
        int[] attempts = {0};
        SpeechModels models = new SpeechModels(directory, new String[][] {spec(NAME, MODEL)}, url -> {
            attempts[0]++;
            throw new UnknownHostException("Unable to resolve host model-check.invalid");
        });
        seedPart(directory);
        IOException failure = fails(models, new Progress(MODEL.length));
        require(attempts[0] == 1, "DNS failure does not repeat cached resolution failure");
        require(failure.getCause() instanceof UnknownHostException, "DNS cause retained");
        require(failure.getMessage().contains("DNS"), "DNS failure gives actionable diagnostic");
        require(!models.ready(), "DNS failure never marks models ready");
        require(Arrays.equals(Files.readAllBytes(part(directory).toPath()), Arrays.copyOf(MODEL, PREFIX)),
                "DNS failure preserves resumable prefix");
    }
    private static void wrongEndRange(File directory) throws Exception {
        String range = "bytes " + PREFIX + "-999/" + MODEL.length;
        Script connections = new Script(response(206, tail(), range), response(206, tail(), range), response(206, tail(), range));
        SpeechModels models = model(directory, connections);
        seedPart(directory);
        fails(models, new Progress(MODEL.length));
        require(!models.ready(), "invalid range end not ready");
        for (FakeConnection connection : connections.responses) require(!connection.inputOpened, "invalid end rejected before reading");
        connections.exhausted();
    }

    private static SpeechModels model(File directory, Script connections) throws Exception {
        return new SpeechModels(directory, new String[][] {spec(NAME, MODEL)}, connections);
    }
    private static String[] spec(String name, byte[] content) throws Exception {
        return new String[] {name, Integer.toString(content.length), sha(content), "https://model-check.invalid/"};
    }
    private static String sha(byte[] content) throws Exception {
        StringBuilder hex = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(content))
            hex.append(String.format(Locale.ROOT, "%02x", value & 255));
        return hex.toString();
    }
    private static void installed(File directory, String name, byte[] expected) throws Exception {
        byte[] actual = Files.readAllBytes(new File(directory, name).toPath());
        require(Arrays.equals(actual, expected), "installed bytes: " + name);
        require(sha(actual).equals(sha(expected)), "installed SHA-256: " + name);
        require(!new File(directory, name + ".part").exists(), "installed part moved: " + name);
    }
    private static File part(File directory) { return new File(directory, NAME + ".part"); }
    private static void seedPart(File directory) throws IOException {
        Files.write(part(directory).toPath(), Arrays.copyOf(MODEL, PREFIX));
    }
    private static byte[] tail() { return Arrays.copyOfRange(MODEL, PREFIX, MODEL.length); }
    private static String validRange() { return "bytes " + PREFIX + "-" + (MODEL.length - 1) + "/" + MODEL.length; }
    private static void rangeRequest(FakeConnection connection) {
        require(("bytes=" + PREFIX + "-").equals(connection.getRequestProperty("Range")), "resume Range header");
    }
    private static IOException fails(SpeechModels models, SpeechModels.Progress progress) throws Exception {
        try { models.download(progress); }
        catch (IOException expected) { return expected; }
        throw new AssertionError("download should have failed");
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError("Model downloads: " + message);
    }

    private static final class Progress implements SpeechModels.Progress {
        final long expectedTotal;
        long first = -1, last = -1;
        Progress(long expectedTotal) { this.expectedTotal = expectedTotal; }
        @Override public void update(long completed, long total) {
            require(total == expectedTotal, "progress total");
            require(completed >= 0 && completed <= total, "progress within bounds");
            require(completed >= last, "progress monotonic within successful attempt");
            if (first < 0) first = completed;
            last = completed;
        }
        void finished() { require(last == expectedTotal, "progress reaches manifest total"); }
    }

    private static FakeConnection response(int status, byte[] body, String contentRange) throws Exception {
        return new FakeConnection(status, body, contentRange);
    }
    private static final class Script implements SpeechModels.ConnectionFactory {
        final List<FakeConnection> responses;
        final List<URL> requests = new ArrayList<>();
        int opened;
        Script(FakeConnection... responses) { this.responses = Arrays.asList(responses); }
        @Override public HttpURLConnection open(URL url) {
            require("model-check.invalid".equals(url.getHost()), "only fixture URLs requested");
            require(url.getQuery() != null && url.getQuery().startsWith("download=true&request="), "fresh resolver query");
            require(opened < responses.size(), "unexpected network attempt (all connections must be scripted)");
            requests.add(url);
            return responses.get(opened++);
        }
        void exhausted() {
            require(opened == responses.size(), "all scripted responses consumed");
            for (FakeConnection response : responses) require(response.disconnected, "connection disconnected");
        }
    }
    private static final class FakeConnection extends HttpURLConnection {
        final int status;
        final byte[] body;
        final String contentRange;
        int chunkSize = Integer.MAX_VALUE;
        boolean disconnected, inputOpened;
        FakeConnection(int status, byte[] body, String contentRange) throws Exception {
            super(new URL("https://model-check.invalid/fixture"));
            this.status = status; this.body = body; this.contentRange = contentRange;
        }
        @Override public int getResponseCode() { return status; }
        @Override public String getHeaderField(String name) {
            return "Content-Range".equalsIgnoreCase(name) ? contentRange : null;
        }
        @Override public InputStream getInputStream() {
            inputOpened = true;
            return new ByteArrayInputStream(body) {
                @Override public synchronized int read(byte[] buffer, int offset, int length) {
                    return super.read(buffer, offset, Math.min(length, chunkSize));
                }
            };
        }
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { /* Deliberately no network. */ }
    }
}
