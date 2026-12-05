package com.instanttransfer.phone;

import java.util.Random;

/**
 * Auto edit on made-up scenes with known answers: a dim warm room, an underexposed street, a
 * sunset, snow, a night city, a good landscape, blue shade, a forest. Auto is measured on the
 * photo as the editor would show it (ToneSim): it should brighten what is too dark without
 * blowing anything out, keep night, snow and sunsets as they are, and take out a real cast.
 * With -Dpng=<dir> it also writes each scene before and after, side by side.
 */
public class AutoEditTest {
    static final int W = 240, H = 160;

    interface Paint { float[] at(float x, float y); } // sRGB 0..1

    static int[] scene(Paint f, long seed) {
        Random rnd = new Random(seed);
        int[] px = new int[W * H];
        for (int j = 0; j < H; j++)
            for (int i = 0; i < W; i++) {
                float[] c = f.at(i / (float) W, j / (float) H);
                float n = (float) rnd.nextGaussian() * 0.012f;
                int r = q(c[0] + n), g = q(c[1] + n), b = q(c[2] + n);
                px[j * W + i] = 0xFF000000 | r << 16 | g << 8 | b;
            }
        return px;
    }

    static int q(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }

    static float[] rgb(float r, float g, float b) { return new float[] { r, g, b }; }

    static float[] scale(float[] c, float k) { return rgb(c[0] * k, c[1] * k, c[2] * k); }

    static boolean in(float x, float y, float x0, float y0, float x1, float y1) { return x >= x0 && x < x1 && y >= y0 && y < y1; }

    static final String[] NAMES = { "dim warm room", "underexposed street", "sunset", "snow", "night city", "good landscape", "blue shade", "forest" };

    static Paint paint(int k) {
        switch (k) {
            case 0: return new Paint() { public float[] at(float x, float y) { // tungsten room, a lamp, a grey card
                if (in(x, y, 0.75f, 0.1f, 0.82f, 0.2f)) return rgb(1, 1, 0.95f);
                if (in(x, y, 0.1f, 0.6f, 0.25f, 0.8f)) return rgb(0.30f, 0.24f, 0.16f); // grey card under tungsten
                if (in(x, y, 0.4f, 0.3f, 0.6f, 0.9f)) return rgb(0.33f, 0.22f, 0.17f); // a person
                return scale(rgb(0.26f, 0.2f, 0.13f), 1.1f - 0.6f * Math.abs(x - 0.5f));
            } };
            case 1: return new Paint() { public float[] at(float x, float y) {
                if (y < 0.35f) return rgb(0.35f, 0.45f, 0.6f); // sky
                if (in(x, y, 0.1f, 0.4f, 0.4f, 0.9f)) return rgb(0.2f, 0.2f, 0.2f); // grey wall
                return rgb(0.15f, 0.14f, 0.12f);
            } };
            case 2: return new Paint() { public float[] at(float x, float y) {
                if (y > 0.7f) return rgb(0.04f, 0.03f, 0.03f); // silhouette
                float t = y / 0.7f;
                if (Math.hypot(x - 0.5f, y - 0.62f) < 0.06f) return rgb(1, 0.95f, 0.8f); // sun
                return rgb(0.95f - 0.1f * t, 0.55f - 0.25f * t, 0.25f - 0.1f * t);
            } };
            case 3: return new Paint() { public float[] at(float x, float y) {
                if (in(x, y, 0.2f, 0.3f, 0.25f, 0.8f) || in(x, y, 0.7f, 0.25f, 0.74f, 0.8f)) return rgb(0.12f, 0.12f, 0.1f); // trees
                return y < 0.3f ? rgb(0.8f, 0.86f, 0.95f) : rgb(0.88f, 0.89f, 0.92f);
            } };
            case 4: return new Paint() { public float[] at(float x, float y) {
                if ((int) (x * 40) % 7 == 0 && (int) (y * 30) % 5 == 0) return rgb(1, 0.9f, 0.7f); // lights
                if (y > 0.5f) return rgb(0.06f, 0.05f, 0.05f);
                return rgb(0.03f, 0.03f, 0.05f);
            } };
            case 5: return new Paint() { public float[] at(float x, float y) {
                if (y < 0.4f) return rgb(0.55f, 0.7f, 0.88f);
                if (in(x, y, 0.6f, 0.45f, 0.75f, 0.6f)) return rgb(0.5f, 0.5f, 0.5f); // grey rock
                return rgb(0.3f + 0.1f * x, 0.42f, 0.22f);
            } };
            case 6: return new Paint() { public float[] at(float x, float y) { // a neutral scene in blue shade
                if (in(x, y, 0.3f, 0.3f, 0.5f, 0.7f)) return rgb(0.42f, 0.48f, 0.58f); // grey card
                return y < 0.5f ? rgb(0.55f, 0.6f, 0.7f) : rgb(0.3f, 0.34f, 0.42f);
            } };
            default: return new Paint() { public float[] at(float x, float y) {
                if (y < 0.15f) return rgb(0.7f, 0.8f, 0.85f);
                return rgb(0.18f + 0.1f * y, 0.38f + 0.1f * x, 0.12f);
            } };
        }
    }

    /** Mean sRGB colour of the rendered pixels in a box. */
    static float[] mean(int[] out, float x0, float y0, float x1, float y1) {
        double r = 0, g = 0, b = 0; int c = 0;
        for (int j = (int) (y0 * H); j < (int) (y1 * H); j++)
            for (int i = (int) (x0 * W); i < (int) (x1 * W); i++) {
                int q = out[j * W + i];
                r += (q >> 16 & 0xFF) / 255.0; g += (q >> 8 & 0xFF) / 255.0; b += (q & 0xFF) / 255.0; c++;
            }
        return rgb((float) (r / c), (float) (g / c), (float) (b / c));
    }

    static int fails = 0;

    static void check(boolean ok, String what) {
        if (!ok) { fails++; System.out.println("  FAIL " + what); }
    }

    public static void main(String[] args) throws Exception {
        String png = System.getProperty("png");
        for (int k = 0; k < NAMES.length; k++) {
            int[] px = scene(paint(k), k);
            ToneSim t = new ToneSim(px, false, 1);
            t.out = new int[px.length];
            t.render(new EditParams());
            float med0 = t.pct(0.5f);
            int[] before = t.out.clone();

            EditParams p = new EditParams();
            AutoEdit.apply(p, px, false);
            t.render(p);
            float med = t.pct(0.5f), blown = t.blownByEdit();
            System.out.printf("%-20s median %.2f -> %.2f  blown by edit %.1f%%  ev %+.2f hi %+.2f sh %+.2f wh %+.2f bl %+.2f temp %+.2f tint %+.2f%n",
                    NAMES[k], med0, med, blown * 100, p.exposure, p.highlights, p.shadows, p.whites, p.blacks, p.temp, p.tint);
            int[] after = t.out.clone();

            check(blown <= 0.01f, "blows out " + blown);
            // the same photo edited as a RAW: Auto knows the RAW starts brighter and contrastier
            ToneSim tr = new ToneSim(px, true, 1);
            EditParams pr = new EditParams();
            AutoEdit.apply(pr, px, true);
            tr.render(pr);
            System.out.printf("%-20s   raw: median %.2f blown %.1f%% ev %+.2f hi %+.2f sh %+.2f%n", "", tr.pct(0.5f), tr.blownByEdit() * 100, pr.exposure, pr.highlights, pr.shadows);
            check(tr.blownByEdit() <= 0.01f, "RAW blows out");
            check(Math.abs(tr.pct(0.5f) - med) < 0.08f, "RAW and JPG auto disagree " + tr.pct(0.5f) + " vs " + med);
            switch (k) {
                case 0: { // dim tungsten room: brighter, a bit less orange, still warm
                    check(med > med0 + 0.05f && med < 0.55f, "dim room brightness " + med);
                    float[] c0 = mean(before, 0.12f, 0.62f, 0.23f, 0.78f), c1 = mean(after, 0.12f, 0.62f, 0.23f, 0.78f);
                    check(c1[2] / c1[0] > c0[2] / c0[0] + 0.03f, "room still as orange");
                    check(c1[0] - c1[2] > 0.03f, "room turned cold");
                    break;
                }
                case 1: check(med > 0.3f && med < 0.6f, "street brightness " + med); break;
                case 2: {
                    float[] s1 = mean(after, 0.05f, 0.1f, 0.4f, 0.4f);
                    check(s1[0] - s1[2] > 0.45f, "sunset lost its warmth");
                    check(mean(after, 0, 0.8f, 1, 1)[0] < 0.2f, "silhouette lifted");
                    break;
                }
                case 3: check(med > 0.75f, "snow went grey " + med); break;
                case 4: check(med < 0.25f, "night turned to day " + med); break;
                case 5: check(Math.abs(med - med0) < 0.12f, "good photo changed a lot " + med0 + " -> " + med); break;
                case 6: {
                    float[] c0 = mean(before, 0.32f, 0.32f, 0.48f, 0.68f), c1 = mean(after, 0.32f, 0.32f, 0.48f, 0.68f);
                    check(Math.abs(c1[2] - c1[0]) < Math.abs(c0[2] - c0[0]) * 0.75f, "blue cast stays");
                    break;
                }
                default: {
                    float[] f0 = mean(before, 0, 0.3f, 1, 1), f1 = mean(after, 0, 0.3f, 1, 1);
                    check(f1[1] - f1[0] > (f0[1] - f0[0]) * 0.7f, "forest lost its green");
                }
            }
            if (png != null) {
                java.awt.image.BufferedImage im = new java.awt.image.BufferedImage(W * 2 + 4, H, java.awt.image.BufferedImage.TYPE_INT_RGB);
                im.setRGB(0, 0, W, H, before, 0, W);
                im.setRGB(W + 4, 0, W, H, after, 0, W);
                javax.imageio.ImageIO.write(im, "png", new java.io.File(png, k + "-" + NAMES[k].replace(' ', '-') + ".png"));
            }
        }
        System.out.println(fails == 0 ? "auto edit ok" : fails + " auto edit checks failed");
        if (fails > 0) System.exit(1);
    }
}
