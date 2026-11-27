import com.instanttransfer.*;
import com.instanttransfer.phone.FastReceiver;
import java.io.*;
import java.net.InetAddress;

public class ParallelTest {
  public static void main(String[] a) throws Exception {
    CardScanner sc = new CardScanner(); sc.scan();
    FastSender fs = new FastSender(sc, null); fs.start();
    final double cap = Double.parseDouble(System.getProperty("cap", "0")), loss = Double.parseDouble(System.getProperty("loss", "0"));
    final String card = System.getProperty("card") + "/DCIM/100MSDCF/";
    final String[] names = {"DSC00001.ARW", "DSC00001.JPG", "DSC00002.JPG"};
    final boolean[] ok = new boolean[names.length]; final long[] ms = new long[names.length];
    Thread[] t = new Thread[2];
    final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
    long t0 = System.currentTimeMillis();
    for (int w = 0; w < 2; w++) {
      t[w] = new Thread() { public void run() {
        int i;
        while ((i = next.getAndIncrement()) < names.length) {
          try {
            FastReceiver r = new FastReceiver(InetAddress.getByName("127.0.0.1"), FastReceiver.PORT);
            r.simulateLoss = loss; r.simulateCapacity = cap;
            File out = new File("/tmp/par_" + names[i]); out.delete();
            long s = System.currentTimeMillis();
            boolean good = r.fetch("100MSDCF/" + names[i], out, null);
            ms[i] = System.currentTimeMillis() - s;
            ok[i] = good && java.util.Arrays.equals(java.nio.file.Files.readAllBytes(out.toPath()), java.nio.file.Files.readAllBytes(new File(card + names[i]).toPath()));
            if (!good) System.out.println(names[i] + ": " + r.lastError);
          } catch (Exception e) { e.printStackTrace(); }
        }
      }};
      t[w].start();
    }
    for (Thread x : t) x.join();
    long total = System.currentTimeMillis() - t0, bytes = 0;
    for (int i = 0; i < names.length; i++) { bytes += new File(card + names[i]).length(); System.out.printf("  %s bit-exact=%s %d ms%n", names[i], ok[i], ms[i]); }
    System.out.printf("all %.1f MB in %d ms, %.2f MB/s%n", bytes / 1048576.0, total, bytes / 1048576.0 / (total / 1000.0));
    fs.stop();
  }
}
