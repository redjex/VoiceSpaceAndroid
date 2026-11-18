package com.voicespace.app;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

public class ModelMirrorTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private static final String MIRROR = "https://mirror.example/models/";
    private static final String[] SPEC = {"tiny.onnx", "3",
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "https://upstream.example/pinned/"};

    private static HttpURLConnection response(URL url, String body, int status, String range, String requested) {
        return new HttpURLConnection(url) {
            public int getResponseCode() {
                assertEquals(requested, getRequestProperty("Range"));
                assertEquals("identity", getRequestProperty("Accept-Encoding"));
                return status;
            }
            public String getHeaderField(String name) { return range; }
            public InputStream getInputStream() { return new ByteArrayInputStream(body.getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
            public void connect() {}
            public void disconnect() {}
            public boolean usingProxy() { return false; }
        };
    }

    private void verify(SpeechModels.ConnectionFactory factory) throws Exception {
        File part = new File(folder.getRoot(), "tiny.part");
        new SpeechModels(folder.getRoot(), new String[][] {SPEC}, factory, MIRROR)
                .downloadVerified(SPEC, part, (n, total) -> {});
        assertArrayEquals(new byte[]{97,98,99}, Files.readAllBytes(part.toPath()));
    }

    @Test public void cacheableMirrorUrl() throws Exception {
        verify(url -> {
            assertEquals(MIRROR + SPEC[0], url.toString());
            return response(url, "abc", 200, null, null);
        });
    }

    private void fallback(String mirrorBody, boolean resume) throws Exception {
        AtomicInteger requests = new AtomicInteger();
        verify(url -> {
            if (requests.incrementAndGet() == 1) {
                assertEquals(MIRROR + SPEC[0], url.toString());
                return response(url, mirrorBody, 200, null, null);
            }
            assertTrue(url.toString().startsWith(SPEC[3] + SPEC[0] + "?"));
            return resume ? response(url, "bc", 206, "bytes 1-2/3", "bytes=1-")
                          : response(url, "abc", 200, null, null);
        });
        assertEquals(2, requests.get());
    }
    @Test public void truncatedMirrorResumesUpstream() throws Exception { fallback("a", true); }
    @Test public void corruptMirrorRestartsUpstream() throws Exception { fallback("bad", false); }
    @Test public void corruptUpstreamAlsoRejected() {
        assertThrows(IOException.class, () -> verify(url -> response(url, "bad", 200, null, null)));
        assertFalse(new File(folder.getRoot(), "tiny.part").exists());
    }
}
