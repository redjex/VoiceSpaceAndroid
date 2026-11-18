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
        public String id, title, audioPath, status = "awaiting_models";
        public long createdAt, durationMs;
        public int speakerCount;
        public List<Segment> segments = new ArrayList<>();
        boolean hasCompleteText() {
            return !segments.isEmpty() && ("completed".equals(status) || "speaker_error".equals(status));
        }
        Entry snapshot() {
            Entry copy = new Entry();
            copy.id = id; copy.title = title; copy.audioPath = audioPath; copy.status = status;
            copy.createdAt = createdAt; copy.durationMs = durationMs; copy.speakerCount = speakerCount;
            copy.segments = new ArrayList<>(segments);
            return copy;
        }
    }
    private final File directory;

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
    public Entry create(String title, String extension) {
        Entry entry = new Entry();
        entry.id = UUID.randomUUID().toString();
        entry.title = title;
        entry.createdAt = System.currentTimeMillis();
        entry.audioPath = new File(directory, entry.id + extension).getAbsolutePath();
        return entry;
    }
    private File metadata(String id) {
        if (!id.matches("[a-f0-9-]{36}")) throw new IllegalArgumentException("Invalid recording id");
        return new File(directory, id + ".json");
    }
    public synchronized void save(Entry entry) throws Exception {
        JSONObject json = new JSONObject().put("id", entry.id).put("title", entry.title)
                .put("audioFile", new File(entry.audioPath).getName()).put("status", entry.status)
                .put("createdAt", entry.createdAt).put("durationMs", entry.durationMs)
                .put("speakerCount", entry.speakerCount);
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
    public synchronized List<Entry> list() {
        List<Entry> entries = new ArrayList<>();
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".json"));
        if (files != null) for (File file : files) {
            try {
                JSONObject json = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8));
                Entry entry = new Entry();
                entry.id = json.getString("id");
                entry.title = json.getString("title");
                File audio = new File(directory, json.getString("audioFile"));
                if (!audio.getCanonicalFile().getParentFile().equals(directory.getCanonicalFile()) || !audio.isFile()) continue;
                entry.audioPath = audio.getAbsolutePath();
                entry.createdAt = json.getLong("createdAt");
                entry.durationMs = json.getLong("durationMs");
                entry.status = json.optString("status", "awaiting_models");
                entry.speakerCount = json.optInt("speakerCount");
                JSONArray segments = json.optJSONArray("segments");
                if (segments != null) for (int i = 0; i < segments.length(); i++) {
                    JSONObject item = segments.getJSONObject(i);
                    Segment segment = new Segment();
                    segment.startMs = item.getLong("startMs"); segment.endMs = item.getLong("endMs");
                    segment.speaker = item.getString("speaker"); segment.text = item.getString("text");
                    entry.segments.add(segment);
                }
                entries.add(entry);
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
