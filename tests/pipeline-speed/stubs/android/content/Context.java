package android.content;
import java.io.File;
public class Context {
    private final File cache;
    public Context(File cache) { this.cache = cache; }
    public String getString(int id) { return "string#" + id; }
    public File getCacheDir() { return cache; }
}
