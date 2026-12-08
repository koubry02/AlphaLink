package com.instanttransfer.phone;

/** The HDR gain map's ramp on made-up pictures: what glows and what stays as edited. */
public class UltraHdrTest {
    static int grey(int v) { return 0xFF000000 | v << 16 | v << 8 | v; }

    static String run(String name, int[] px, int[] scene, int[] probe) {
        int[] in = px.clone();
        UltraHdr.ramp(px, scene);
        StringBuilder s = new StringBuilder(name + ":");
        for (int i : probe) s.append(String.format(" %d->%.2f stops", in[i] & 255, (px[i] & 255) / 255f * 2));
        return s.toString();
    }

    public static void main(String[] a) {
        int n = 1000;
        // a dull overcast frame: ground at 80, walls at 130, sky at 175, a white sign at 200
        int[] p = new int[n];
        for (int i = 0; i < n; i++) p[i] = grey(i < 500 ? 80 : i < 800 ? 130 : i < 990 ? 175 : 200);
        System.out.println(run("overcast", p, null, new int[] { 0, 600, 900, 995 }));
        // a bright snow scene: most of it at 220, highlights at 250
        p = new int[n];
        for (int i = 0; i < n; i++) p[i] = grey(i < 100 ? 90 : i < 950 ? 220 : 250);
        System.out.println(run("snow", p, null, new int[] { 0, 500, 990 }));
        // a dark night frame with a lamp: the lamp glows, the rest stays
        p = new int[n];
        for (int i = 0; i < n; i++) p[i] = grey(i < 990 ? 40 : 255);
        System.out.println(run("night", p, null, new int[] { 0, 995 }));
        // a deep blue sky counts by its brightest channel
        p = new int[n];
        for (int i = 0; i < n; i++) p[i] = i < 500 ? grey(90) : 0xFF3070F0;
        System.out.println(run("blue sky", p, null, new int[] { 0, 700 }));
        // the RAW's own map wins where it's larger
        p = new int[n];
        int[] sc = new int[n];
        for (int i = 0; i < n; i++) { p[i] = grey(100); sc[i] = 0xFF000000 | (i < 500 ? 0 : 200) << 16 | 128 << 8; } // red: the RAW's light; green 128: no layer glow
        System.out.println(run("raw map", p, sc, new int[] { 0, 700 }));
        // a layer asks for more glow where it is (green above 128), less elsewhere (below)
        p = new int[n];
        sc = new int[n];
        for (int i = 0; i < n; i++) { p[i] = grey(i < 500 ? 100 : 240); sc[i] = 0xFF000000 | (i < 250 ? 255 : i < 750 ? 128 : 0) << 8; }
        System.out.println(run("layer glow", p, sc, new int[] { 0, 400, 700, 900 }));
        // more reach: the glow goes further down the brightness
        p = new int[n];
        for (int i = 0; i < n; i++) p[i] = grey(i < 500 ? 150 : 250);
        int[] q = p.clone();
        UltraHdr.ramp(q, null, 2, 1f);
        System.out.println(String.format("reach: 150 at reach 1 -> %.2f stops", (q[0] & 255) / 255f * 2));
        if ((UltraHdr.code(2, 0.5f) * 255) < 1) throw new AssertionError("settings code");
        int b = Math.round(UltraHdr.code(3, 1) * 255);
        if (UltraHdr.stopsOf(b) != 3f || UltraHdr.reachOf(b) != 1f) throw new AssertionError("settings round trip");
    }
}
