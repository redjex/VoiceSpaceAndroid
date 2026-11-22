package android.media;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
/** Desktop stand-in: serves a PCM16 WAV as packets of 1152 frames. Mime "audio/raw" when -Dfake.raw=true, otherwise "audio/fake". */
public final class MediaExtractor {
    private RandomAccessFile file;
    private MediaFormat format;
    private long dataEnd, frames, served;
    private int frameBytes, rate;
    private byte[] packet;
    public void setDataSource(String path) throws IOException {
        file = new RandomAccessFile(path, "r");
        byte[] head = new byte[12]; file.readFully(head);
        if (head[0] != 'R' || head[8] != 'W') throw new IOException("Not a WAV file");
        int channels = 0;
        while (true) {
            byte[] chunk = new byte[8]; file.readFully(chunk);
            long size = (chunk[4] & 255L) | (chunk[5] & 255L) << 8 | (chunk[6] & 255L) << 16 | (chunk[7] & 255L) << 24;
            String id = new String(chunk, 0, 4, java.nio.charset.StandardCharsets.US_ASCII);
            if (id.equals("fmt ")) {
                byte[] f = new byte[(int) size]; file.readFully(f);
                channels = f[2] & 255; rate = (f[4] & 255) | (f[5] & 255) << 8 | (f[6] & 255) << 16;
                if (f[0] != 1 || f[14] != 16) throw new IOException("Expected PCM16 WAV");
            } else if (id.equals("data")) {
                size = Math.min(size, file.length() - file.getFilePointer()); dataEnd = file.getFilePointer() + size;
                frameBytes = channels * 2; frames = size / frameBytes; break;
            } else file.seek(file.getFilePointer() + size + (size & 1));
        }
        packet = new byte[1152 * frameBytes];
        format = new MediaFormat().set(MediaFormat.KEY_MIME, Boolean.getBoolean("fake.raw") ? "audio/raw" : "audio/fake")
                .set(MediaFormat.KEY_CHANNEL_COUNT, channels).set(MediaFormat.KEY_SAMPLE_RATE, rate);
        if (!Boolean.getBoolean("fake.noduration")) format.set(MediaFormat.KEY_DURATION, frames * 1000000L / rate);
    }
    public int getTrackCount() { return 1; }
    public MediaFormat getTrackFormat(int track) { return format; }
    public void selectTrack(int track) { }
    public int readSampleData(ByteBuffer buffer, int offset) {
        try {
            int count = (int) Math.min(packet.length, dataEnd - file.getFilePointer());
            count -= count % frameBytes;
            if (count <= 0) return -1;
            long position = file.getFilePointer();
            file.readFully(packet, 0, count); file.seek(position);
            buffer.clear(); buffer.position(offset); buffer.put(packet, 0, count); buffer.position(offset);
            return count;
        } catch (IOException error) { throw new IllegalStateException(error); }
    }
    public long getSampleTime() { return served * 1000000L / rate; }
    public boolean advance() {
        try {
            long step = Math.min(packet.length, dataEnd - file.getFilePointer());
            file.seek(file.getFilePointer() + step); served += step / frameBytes;
            return file.getFilePointer() < dataEnd;
        } catch (IOException error) { throw new IllegalStateException(error); }
    }
    public void release() { try { if (file != null) file.close(); } catch (IOException ignored) { } }
}
