package android.media;
import java.util.HashMap;
import java.util.Map;
public final class MediaFormat {
    public static final String KEY_MIME = "mime", KEY_CHANNEL_COUNT = "channel-count", KEY_SAMPLE_RATE = "sample-rate",
            KEY_PCM_ENCODING = "pcm-encoding", KEY_DURATION = "durationUs";
    private final Map<String, Object> values = new HashMap<>();
    public MediaFormat set(String key, Object value) { values.put(key, value); return this; }
    public String getString(String key) { return (String) values.get(key); }
    public int getInteger(String key) { return (Integer) values.get(key); }
    public long getLong(String key) { return (Long) values.get(key); }
    public boolean containsKey(String key) { return values.containsKey(key); }
}
