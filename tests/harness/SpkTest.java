import java.io.File;

/** Writes an .spk with the camera's Spk class: java SpkTest IN.apk OUT.spk (spk_check.py reads it back). */
public class SpkTest {
    public static void main(String[] a) throws Exception {
        Class<?> c = Class.forName("com.instanttransfer.Spk");
        java.lang.reflect.Method m = c.getDeclaredMethod("write", File.class, File.class);
        m.setAccessible(true);
        m.invoke(null, new File(a[0]), new File(a[1]));
    }
}
