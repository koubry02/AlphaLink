import com.instanttransfer.*;
public class ServerMain {
  public static void main(String[] a) throws Exception {
    final CardScanner sc = new CardScanner();
    PhotoServer s = new PhotoServer(sc, new PhotoServer.Listener() {
      public void onTransfer(String n, long b, long ms, boolean c) { System.out.println("TRANSFER " + n + " " + b + " " + ms + "ms deflate=" + c); }
      public void onClient(String ad) {}
      public void onStopped(String n) { System.out.println("STOPPED " + n); }
      public void onSending(String n, long s, long t) { if (s == t) System.out.println("SENDING-DONE " + n + " " + s + "/" + t); }
    });
    s.start();
    System.out.println("SCAN ok=" + sc.scan() + " shots=" + sc.getShots().size()); Thread.sleep(Long.MAX_VALUE);
  }
}
