package android.media;
import java.nio.ByteBuffer;
/** Desktop stand-in with zero codec cost: output buffers are the queued input bytes in a direct buffer. */
public final class MediaCodec {
    public static final int BUFFER_FLAG_END_OF_STREAM = 4, INFO_OUTPUT_FORMAT_CHANGED = -2, INFO_TRY_AGAIN_LATER = -1;
    public static final class BufferInfo { public int offset, size, flags; public long presentationTimeUs; }
    private final ByteBuffer buffer = ByteBuffer.allocateDirect(1 << 16);
    private MediaFormat format;
    private boolean announced, filled, ended;
    private int size;
    private long time;
    public static MediaCodec createDecoderByType(String mime) { return new MediaCodec(); }
    public void configure(MediaFormat format, Object surface, Object crypto, int flags) { this.format = format; }
    public void start() { }
    public int dequeueInputBuffer(long timeoutUs) { return filled ? -1 : 0; }
    public ByteBuffer getInputBuffer(int index) { buffer.clear(); return buffer; }
    public void queueInputBuffer(int index, int offset, int size, long timeUs, int flags) {
        this.size = size; time = timeUs; filled = true; ended = (flags & BUFFER_FLAG_END_OF_STREAM) != 0;
    }
    public int dequeueOutputBuffer(BufferInfo info, long timeoutUs) {
        if (!announced) { announced = true; return INFO_OUTPUT_FORMAT_CHANGED; }
        if (!filled) return INFO_TRY_AGAIN_LATER;
        info.offset = 0; info.size = size; info.presentationTimeUs = time; info.flags = ended ? BUFFER_FLAG_END_OF_STREAM : 0;
        return 0;
    }
    public MediaFormat getOutputFormat() { return format; }
    public ByteBuffer getOutputBuffer(int index) { buffer.clear(); return buffer; }
    public void releaseOutputBuffer(int index, boolean render) { filled = false; }
    public void stop() { }
    public void release() { }
}
