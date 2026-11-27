package android.os;
public class StatFs {
    private final java.io.File f;
    public StatFs(String path) { f = new java.io.File(path); }
    public int getBlockSize() { return 4096; }
    public int getAvailableBlocks() { return (int) (f.getUsableSpace() / 4096); }
    public int getBlockCount() { return (int) (f.getTotalSpace() / 4096); }
}
