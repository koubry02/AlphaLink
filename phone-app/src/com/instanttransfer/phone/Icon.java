package com.instanttransfer.phone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * Line icons drawn from SVG path data on a 24-unit grid, stroked like the design (round caps and
 * joins). A part that starts with "*" is filled instead. Only what the icons below use is read:
 * M L H V C S Q T A Z, absolute and relative.
 */
final class Icon extends Drawable {
    // ---------------------------------------------------------------- the set

    static final String BACK = "M15 5l-7 7 7 7";
    static final String CLOSE = "M6 6l12 12M18 6L6 18";
    static final String DOWN = "M6 9l6 6 6-6";
    static final String UP = "M6 15l6-6 6 6";
    static final String RIGHT = "M9 5l7 7-7 7";
    static final String CHECK = "M5 12l5 5 9-10";
    static final String PLUS = "M12 5v14M5 12h14";
    static final String SEARCH = c(11, 11, 7) + "M20 20l-4-4";
    static final String GEAR = c(12, 12, 3) + "M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z";
    static final String FILTER = "M4 6h16M7 12h10M10 18h4";
    static final String GET = "M12 4v11M7 10l5 5 5-5M5 20h14";
    static final String EDIT = "M4 7h10M18 7h2M4 17h4M12 17h8" + c(16, 7, 2) + c(10, 17, 2);
    static final String SHARE = c(18, 5, 2.5f) + c(6, 12, 2.5f) + c(18, 19, 2.5f) + "M8.3 10.8l7.4-4.4M8.3 13.2l7.4 4.4";
    static final String DELETE = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13";
    static final String STAR = "M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z";
    static final String STAR_FILLED = "*" + STAR;
    static final String REJECT = c(12, 12, 9) + "M6 6l12 12";
    static final String INFO = c(12, 12, 9) + "M12 11v6M12 7.5v.5";
    static final String MORE = "*" + c(12, 5, 1.8f) + c(12, 12, 1.8f) + c(12, 19, 1.8f);
    static final String UNDO = "M9 14L4 9l5-5M4 9h10a6 6 0 0 1 0 12h-3";
    static final String REDO = "M15 14l5-5-5-5M20 9H10a6 6 0 0 0 0 12h3";
    static final String ADJUST = "M4 8h16M4 16h16|*" + c(9, 8, 2.4f) + "|*" + c(15, 16, 2.4f);
    static final String COMPARE = "M3 6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2zM12 4v16|*M12 4h7a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-7z";
    static final String AUTO = "M5 19L15 9M14 4v3M19 9h-3M17.5 5.5l-2 2M9 5l1 2 2 1-2 1-1 2-1-2-2-1 2-1z";
    static final String LOOKS = c(12, 12, 9) + "M12 3v18M3.5 9h17M3.5 15h17";
    static final String LIGHT = "M12 4V2M12 22v-2M4 12H2M22 12h-2M5.6 5.6L4.2 4.2M19.8 19.8l-1.4-1.4M5.6 18.4l-1.4 1.4M19.8 4.2l-1.4 1.4" + c(12, 12, 5);
    static final String COLOUR = "M12 3s6 6.5 6 11a6 6 0 0 1-12 0c0-4.5 6-11 6-11z";
    static final String EFFECTS = "M12 3v4M12 17v4M3 12h4M17 12h4" + c(12, 12, 3);
    static final String CROP = "M6 2v16h16M2 6h16v16";
    static final String MASKS = c(12, 12, 9) + "|*M12 3a9 9 0 0 0 0 18z";
    static final String TIPS = "M9 18h6M10 21h4M12 3a6 6 0 0 0-3.5 10.9c.6.5 1 1.2 1 2V17h5v-1.1c0-.8.4-1.5 1-2A6 6 0 0 0 12 3z";
    static final String CAMERA = "M3 8h3l2-3h8l2 3h3v11H3z" + c(12, 13, 3.5f);
    static final String WIFI = "M2 9a15 15 0 0 1 20 0M5 12.5a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0|*" + c(12, 19, 1);
    static final String UPDATE = "M12 3v12M7 10l5 5 5-5M4 17v3h16v-3";
    static final String CAMERAS = "M3 9a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2zM8 7V5h8v2";
    static final String GRID = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z";
    static final String PIN = "M12 21s7-6.2 7-12a7 7 0 0 0-14 0c0 5.8 7 12 7 12z" + c(12, 9, 2.5f);
    static final String BATTERY = "M3 8h15v8H3zM20 11v2";
    static final String CLOCK = c(12, 12, 9) + "M12 7v5l3 2";
    static final String REFRESH = "M20 12a8 8 0 1 1-2.3-5.7M20 4v5h-5";
    static final String CLOUD = "M7 18a5 5 0 0 1 0-10 6 6 0 0 1 11 2 4 4 0 0 1 0 8z";
    static final String ROTATE = "M4 12a8 8 0 1 0 2.3-5.7M4 4v5h5";
    static final String MAP = "M9 4L3 6v14l6-2 6 2 6-2V4l-6 2zM9 4v14M15 6v14";
    static final String FILE = "M6 3h8l4 4v14H6zM14 3v4h4";
    static final String HEART = "M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z";
    static final String HEART_FILLED = "*" + HEART;
    static final String PEN = "M4 20l4-1 11-11-3-3L5 16zM14 6l3 3";
    static final String ERASE = "M8 20h12M5 15l9-9 5 5-9 9H8z";
    static final String BRUSH = "M18 3l3 3-9 9-3-3zM9 12c-3 0-4 2-4 4s-1 3-2 4c3 0 7 0 8-3";
    static final String GRADIENT = "M4 4h16v16H4zM4 9h16M4 14h16";
    static final String RADIAL = c(12, 12, 8) + c(12, 12, 4);
    static final String FLIP = "M12 3v18M8 7L3 12l5 5zM16 7l5 5-5 5z";
    static final String PHONE = "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM11 18h2";
    static final String FOLDER = "M3 6a1 1 0 0 1 1-1h5l2 2h9a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1z";
    static final String EYE = "M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z" + c(12, 12, 3);
    static final String EYE_OFF = EYE + "M4 4l16 16";
    static final String COPY = "M8 8h12v12H8zM4 16V4h12";

    /** A circle as path data. */
    static String c(float cx, float cy, float r) {
        return "M" + (cx - r) + " " + cy + "a" + r + " " + r + " 0 1 0 " + (2 * r) + " 0a" + r + " " + r + " 0 1 0 " + (-2 * r) + " 0z";
    }

    // ---------------------------------------------------------------- drawing

    private final Path stroke = new Path(), fill = new Path();
    private final Path scaledStroke = new Path(), scaledFill = new Path();
    private final Paint ps = new Paint(Paint.ANTI_ALIAS_FLAG), pf = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float width;
    private int sized = -1;

    Icon(String spec, int color) {
        this(spec, color, 1.8f);
    }

    Icon(String spec, int color, float strokeWidth) {
        width = strokeWidth;
        for (String part : spec.split("\\|")) {
            if (part.startsWith("*")) parse(part.substring(1), fill);
            else parse(part, stroke);
        }
        ps.setStyle(Paint.Style.STROKE);
        ps.setStrokeCap(Paint.Cap.ROUND);
        ps.setStrokeJoin(Paint.Join.ROUND);
        pf.setStyle(Paint.Style.FILL);
        setColor(color);
    }

    void setColor(int color) {
        ps.setColor(color);
        pf.setColor(color);
        invalidateSelf();
    }

    @Override
    public void draw(Canvas c) {
        android.graphics.Rect b = getBounds();
        int s = Math.min(b.width(), b.height());
        if (s <= 0) return;
        if (s != sized) {
            Matrix m = new Matrix();
            m.setScale(s / 24f, s / 24f);
            stroke.transform(m, scaledStroke);
            fill.transform(m, scaledFill);
            ps.setStrokeWidth(width * s / 24f);
            sized = s;
        }
        c.save();
        c.translate(b.left + (b.width() - s) / 2f, b.top + (b.height() - s) / 2f);
        c.drawPath(scaledFill, pf);
        c.drawPath(scaledStroke, ps);
        c.restore();
    }

    @Override public void setAlpha(int a) { ps.setAlpha(a); pf.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f) { ps.setColorFilter(f); pf.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    /** An icon in a square view (size in dp). */
    static View view(Context c, String spec, int color, float sizeDp) {
        View v = new View(c);
        v.setBackground(new Icon(spec, color));
        int px = Ui.dp(c, sizeDp);
        v.setMinimumWidth(px);
        v.setMinimumHeight(px);
        return v;
    }

    // ---------------------------------------------------------------- path data

    private static void parse(String d, Path p) {
        int i = 0, n = d.length();
        char cmd = 'M';
        float x = 0, y = 0, sx = 0, sy = 0, cx = 0, cy = 0; // current, subpath start, last control
        char last = ' ';
        float[] a = new float[7];
        while (i < n) {
            char ch = d.charAt(i);
            if (Character.isWhitespace(ch) || ch == ',') { i++; continue; }
            if (Character.isLetter(ch)) { cmd = ch; i++; if (cmd == 'z' || cmd == 'Z') { p.close(); x = sx; y = sy; last = cmd; continue; } }
            int k = count(cmd);
            int[] at = { i };
            for (int j = 0; j < k; j++) a[j] = (cmd == 'a' || cmd == 'A') && (j == 3 || j == 4) ? flag(d, at) : num(d, at);
            i = at[0];
            boolean rel = Character.isLowerCase(cmd);
            float ox = rel ? x : 0, oy = rel ? y : 0;
            switch (Character.toUpperCase(cmd)) {
                case 'M':
                    x = ox + a[0]; y = oy + a[1]; sx = x; sy = y; p.moveTo(x, y);
                    cmd = rel ? 'l' : 'L'; // more pairs after M are lines
                    break;
                case 'L': x = ox + a[0]; y = oy + a[1]; p.lineTo(x, y); break;
                case 'H': x = (rel ? x : 0) + a[0]; p.lineTo(x, y); break;
                case 'V': y = (rel ? y : 0) + a[0]; p.lineTo(x, y); break;
                case 'C':
                    p.cubicTo(ox + a[0], oy + a[1], ox + a[2], oy + a[3], ox + a[4], oy + a[5]);
                    cx = ox + a[2]; cy = oy + a[3]; x = ox + a[4]; y = oy + a[5];
                    break;
                case 'S': {
                    boolean prev = "CcSs".indexOf(last) >= 0;
                    float c1x = prev ? 2 * x - cx : x, c1y = prev ? 2 * y - cy : y;
                    p.cubicTo(c1x, c1y, ox + a[0], oy + a[1], ox + a[2], oy + a[3]);
                    cx = ox + a[0]; cy = oy + a[1]; x = ox + a[2]; y = oy + a[3];
                    break;
                }
                case 'Q':
                    p.quadTo(ox + a[0], oy + a[1], ox + a[2], oy + a[3]);
                    cx = ox + a[0]; cy = oy + a[1]; x = ox + a[2]; y = oy + a[3];
                    break;
                case 'T': {
                    boolean prev = "QqTt".indexOf(last) >= 0;
                    float qx = prev ? 2 * x - cx : x, qy = prev ? 2 * y - cy : y;
                    p.quadTo(qx, qy, ox + a[0], oy + a[1]);
                    cx = qx; cy = qy; x = ox + a[0]; y = oy + a[1];
                    break;
                }
                case 'A': {
                    float ex = ox + a[5], ey = oy + a[6];
                    arc(p, x, y, a[0], a[1], a[2], a[3] != 0, a[4] != 0, ex, ey);
                    x = ex; y = ey;
                    break;
                }
                default: i++;
            }
            last = cmd;
        }
    }

    private static int count(char cmd) {
        switch (Character.toUpperCase(cmd)) {
            case 'H': case 'V': return 1;
            case 'M': case 'L': case 'T': return 2;
            case 'S': case 'Q': return 4;
            case 'C': return 6;
            case 'A': return 7;
            default: return 0;
        }
    }

    private static float num(String d, int[] at) {
        int i = at[0], n = d.length();
        while (i < n && (d.charAt(i) == ',' || Character.isWhitespace(d.charAt(i)))) i++;
        int s = i;
        if (i < n && (d.charAt(i) == '-' || d.charAt(i) == '+')) i++;
        boolean dot = false, exp = false;
        while (i < n) {
            char ch = d.charAt(i);
            if (Character.isDigit(ch)) i++;
            else if (ch == '.' && !dot && !exp) { dot = true; i++; }
            else if ((ch == 'e' || ch == 'E') && !exp) { exp = true; i++; if (i < n && (d.charAt(i) == '-' || d.charAt(i) == '+')) i++; }
            else break;
        }
        at[0] = i;
        return s == i ? 0 : Float.parseFloat(d.substring(s, i));
    }

    /** Arc flags are single digits that may run into the next number ("a2 2 0 1 1-2.8 2.8"). */
    private static float flag(String d, int[] at) {
        int i = at[0], n = d.length();
        while (i < n && (d.charAt(i) == ',' || Character.isWhitespace(d.charAt(i)))) i++;
        at[0] = i + 1;
        return i < n && d.charAt(i) == '1' ? 1 : 0;
    }

    /** SVG's endpoint arc, through its centre form, as Android's arcTo. */
    private static void arc(Path p, float x1, float y1, float rx, float ry, float rotDeg, boolean large, boolean sweep, float x2, float y2) {
        if (rx == 0 || ry == 0) { p.lineTo(x2, y2); return; }
        rx = Math.abs(rx); ry = Math.abs(ry);
        double phi = Math.toRadians(rotDeg), cos = Math.cos(phi), sin = Math.sin(phi);
        double dx = (x1 - x2) / 2.0, dy = (y1 - y2) / 2.0;
        double x1p = cos * dx + sin * dy, y1p = -sin * dx + cos * dy;
        double lam = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry);
        if (lam > 1) { double s = Math.sqrt(lam); rx *= s; ry *= s; }
        double num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p;
        double den = rx * rx * y1p * y1p + ry * ry * x1p * x1p;
        double coef = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, num / den));
        double cxp = coef * rx * y1p / ry, cyp = -coef * ry * x1p / rx;
        double cx = cos * cxp - sin * cyp + (x1 + x2) / 2.0, cy = sin * cxp + cos * cyp + (y1 + y2) / 2.0;
        double t1 = Math.atan2((y1p - cyp) / ry, (x1p - cxp) / rx);
        double t2 = Math.atan2((-y1p - cyp) / ry, (-x1p - cxp) / rx);
        double dt = t2 - t1;
        if (sweep && dt < 0) dt += 2 * Math.PI;
        if (!sweep && dt > 0) dt -= 2 * Math.PI;
        if (rotDeg == 0) {
            p.arcTo(new RectF((float) (cx - rx), (float) (cy - ry), (float) (cx + rx), (float) (cy + ry)),
                    (float) Math.toDegrees(t1), (float) Math.toDegrees(dt), false);
        } else { // rotated ellipses: short line steps are enough for icons
            int steps = Math.max(4, (int) (Math.abs(dt) / 0.2));
            for (int k = 1; k <= steps; k++) {
                double t = t1 + dt * k / steps;
                double ex = rx * Math.cos(t), ey = ry * Math.sin(t);
                p.lineTo((float) (cos * ex - sin * ey + cx), (float) (sin * ex + cos * ey + cy));
            }
        }
    }
}
