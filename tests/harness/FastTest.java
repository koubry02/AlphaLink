import com.instanttransfer.*;
import com.instanttransfer.phone.FastReceiver;
import java.io.*;
import java.net.InetAddress;
import java.security.MessageDigest;

public class FastTest {
  static String sha(File f) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256"); InputStream in = new FileInputStream(f); byte[] b = new byte[1<<20]; int n;
    while ((n = in.read(b)) > 0) md.update(b, 0, n); in.close(); StringBuilder sb = new StringBuilder(); for (byte x : md.digest()) sb.append(String.format("%02x", x)); return sb.toString();
  }
  public static void main(String[] a) throws Exception {
    CardScanner sc = new CardScanner(); sc.scan();
    FastSender fs = new FastSender(sc, new FastSender.Listener() {
      public void onSending(String n, long s, long t) {}
      public void onStopped(String n) { System.out.println("  camera: stopped " + n); }
      public void onTransfer(String n, long b, long ms, boolean c) { System.out.println("  camera: sent " + n + " in " + ms + " ms"); }
    });
    fs.start();
    String card = System.getProperty("card") + "/DCIM/100MSDCF/";
    double[] losses = System.getProperty("only") != null ? new double[]{Double.parseDouble(System.getProperty("only"))} : new double[]{0, 0.02, 0.10, 0.25};
    for (String name : System.getProperty("file") != null ? new String[]{System.getProperty("file")} : new String[] {"DSC00001.ARW", "DSC00001.JPG"}) {
      for (double loss : losses) {
        FastReceiver r = new FastReceiver(InetAddress.getByName("127.0.0.1"), FastReceiver.PORT);
        r.simulateLoss = loss;
        r.simulateCapacity = Double.parseDouble(System.getProperty("cap", "0"));
        File out = new File("/tmp/alx_" + name);
        out.delete();
        long t0 = System.currentTimeMillis();
        boolean ok = r.fetch("100MSDCF/" + name, out, null);
        long ms = System.currentTimeMillis() - t0;
        boolean same = ok && sha(out).equals(sha(new File(card + name)));
        double mbs = new File(card + name).length() / 1048576.0 / (ms / 1000.0);
        System.out.printf("%s loss %4.0f%%: %s, bit-exact=%s, %d ms, %.2f MB/s%s%n", name, loss * 100, ok ? "OK" : "FAILED", same, ms, mbs, ok ? "" : " (" + r.lastError + ")");
        Thread.sleep(300);
      }
    }
    fs.stop();
  }
}
