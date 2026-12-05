package android.content.pm;
public abstract class PackageManager {
    public static final int PERMISSION_GRANTED = 0;
    public abstract PackageInfo getPackageArchiveInfo(String path, int flags);
    public java.util.List<ResolveInfo> queryIntentActivities(android.content.Intent i, int flags) { return java.util.Collections.emptyList(); }
    public abstract PackageInfo getPackageInfo(String name, int flags) throws Exception;
}
