package com.voicespace.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;

/** One fresh target process per width. The reference stays host-side. */
public final class BeamImportCheck extends Instrumentation {
    private String widthArg;
    private boolean durableScratch;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        widthArg = args.getString("width");
        durableScratch = "1".equals(args.getString("durableScratch"));
        start();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            int width = Integer.parseInt(widthArg);
            if (width < -7 || (width > 1 && width != 4)) throw new IllegalArgumentException("Expected -7 through 1, or 4");
            Context context = getTargetContext();
            if (durableScratch) context = new ContextWrapper(context) {
                @Override public File getCacheDir() { return new File(getFilesDir(), "strong-scratch"); }
            };
            File dir = new File(context.getCacheDir(), "beam-eval");
            File models = new File(context.getNoBackupFilesDir(), "speech-compact-v2");
            RecordingStore.Entry entry = new RecordingStore.Entry();
            entry.audioPath = new File(dir, "holdout.wav").getAbsolutePath();
            long start = SystemClock.elapsedRealtimeNanos();
            TranscriptionPipeline.process(context, entry, models, ignored -> {}, null,
                    path -> width <= -6 ? (ChunkRecognizer) Class.forName(width == -7
                            ? "com.voicespace.app.StrongQuantizedRecognizer" : "com.voicespace.app.ZipformerRecognizer")
                            .getDeclaredConstructor(File.class).newInstance(path) : new GigaAmRecognizer(path, width));
            long elapsed = SystemClock.elapsedRealtimeNanos() - start;
            if (!"completed".equals(entry.status) || entry.segments.isEmpty())
                throw new AssertionError("Import status=" + entry.status);
            JSONArray segments = new JSONArray();
            for (RecordingStore.Segment s : entry.segments) segments.put(new JSONObject()
                    .put("startMs", s.startMs).put("endMs", s.endMs).put("speaker", s.speaker).put("text", s.text));
            JSONObject data = new JSONObject().put("width", width).put("elapsedNs", elapsed)
                    .put("status", entry.status).put("speakerCount", entry.speakerCount).put("segments", segments);
            Files.write(new File(dir, "width-" + width + ".json").toPath(), data.toString().getBytes(StandardCharsets.UTF_8));
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            result.putString("error", Log.getStackTraceString(t));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
