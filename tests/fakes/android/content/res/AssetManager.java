package android.content.res;
/** Desktop stand-in: no packaged assets in the tests. */
public class AssetManager {
    public java.io.InputStream open(String name) throws java.io.IOException {
        throw new java.io.IOException("no assets in tests");
    }
}
