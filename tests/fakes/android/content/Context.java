package android.content;
/** Desktop stand-in: the tests run the server without a context (ctx stays null). */
public abstract class Context {
    public static final int MODE_WORLD_READABLE = 1;
    public abstract java.io.File getFilesDir();
    public abstract java.io.FileOutputStream openFileOutput(String name, int mode) throws java.io.FileNotFoundException;
    public abstract ContentResolver getContentResolver();
    public abstract android.content.pm.PackageManager getPackageManager();
    public abstract String getPackageName();
    public abstract int checkCallingOrSelfPermission(String permission);
    public SharedPreferences getSharedPreferences(String name, int mode) { throw new UnsupportedOperationException(); }
    public android.content.res.AssetManager getAssets() { return new android.content.res.AssetManager(); }
}
