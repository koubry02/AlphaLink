import com.instanttransfer.EmbeddedJpeg;
import java.io.File;
public class EmbedTest {
  public static void main(String[] a) throws Exception {
    for (String f : a) {
      long t = System.nanoTime();
      java.util.List<EmbeddedJpeg.Range> r = EmbeddedJpeg.find(new File(f));
      long t1 = System.nanoTime();
      EmbeddedJpeg.find(new File(f));
      long t2 = System.nanoTime();
      StringBuilder sb = new StringBuilder();
      for (EmbeddedJpeg.Range x : r) sb.append(" [@").append(x.offset).append(" ").append(x.length).append("B]");
      System.out.printf("%s:%s  first %.1f ms, cached %.3f ms%n", new File(f).getName(), sb, (t1-t)/1e6, (t2-t1)/1e6);
    }
  }
}
