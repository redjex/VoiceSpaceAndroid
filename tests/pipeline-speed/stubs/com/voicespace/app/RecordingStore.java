package com.voicespace.app;
import java.util.ArrayList;
import java.util.List;
// Android-free DTOs with the production field names; no persistence.
final class RecordingStore {
    static final class Segment { public long startMs, endMs; public String speaker = "", text = ""; }
    static final class Entry {
        public String id, title, audioPath, status = "awaiting_models";
        public long createdAt, durationMs;
        public int speakerCount;
        public List<Segment> segments = new ArrayList<>();
    }
}
