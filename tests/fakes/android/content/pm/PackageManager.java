package android.content.pm;
public abstract class PackageManager {
    public static final int PERMISSION_GRANTED = 0;
    public abstract PackageInfo getPackageArchiveInfo(String path, int flags);
    public abstract PackageInfo getPackageInfo(String name, int flags) throws Exception;
}
