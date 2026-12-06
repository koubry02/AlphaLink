package com.instanttransfer.phone;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Sharing at the size an app keeps. WhatsApp, Instagram, Facebook and Telegram shrink and
 * recompress what they get; sending them that size ourselves, from the full-quality original,
 * looks better and sends faster than letting them squeeze 24 MP.
 */
final class ShareSize {
    private ShareSize() {}

    /** Package, name, longest side (0: any), widest (0: any), what it's for. */
    static final String[][] APPS = {
            { "com.whatsapp", "WhatsApp", "4096", "0", "4096 px, what WhatsApp keeps in HD" },
            { "com.instagram.android", "Instagram", "0", "1440", "1440 px wide, Instagram's largest" },
            { "com.facebook.katana", "Facebook", "2048", "0", "2048 px, Facebook's high quality" },
            { "org.telegram.messenger", "Telegram", "2560", "0", "2560 px, Telegram's photo size" },
    };

    /** The apps above that are installed. */
    static List<String[]> installed(Context c) {
        List<String[]> out = new ArrayList<String[]>();
        for (String[] a : APPS)
            try {
                c.getPackageManager().getPackageInfo(a[0], 0);
                out.add(a);
            } catch (Exception ignored) {}
        return out;
    }

    /**
     * A copy of a JPG no bigger than the app keeps, turned upright (camera tag plus the user's
     * turn), with when and with what it was taken. Location only when keep is true. Blocks.
     */
    static File resized(Context c, Uri src, String name, int maxLong, int maxWide, int userTurn, boolean keepPlace) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        InputStream in = c.getContentResolver().openInputStream(src);
        try { BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }

        android.media.ExifInterface ex = null;
        android.os.ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(src, "r");
        try {
            ex = (android.media.ExifInterface) android.media.ExifInterface.class
                    .getConstructor(java.io.FileDescriptor.class).newInstance(fd.getFileDescriptor());
        } catch (Throwable ignored) {}
        int turn = userTurn;
        if (ex != null) {
            int or = ex.getAttributeInt("Orientation", 1);
            turn += or == 6 ? 90 : or == 3 ? 180 : or == 8 ? 270 : 0;
        }
        turn %= 360;
        boolean sideways = turn == 90 || turn == 270;
        int w = sideways ? o.outHeight : o.outWidth, h = sideways ? o.outWidth : o.outHeight;
        float scale = 1f;
        if (maxLong > 0) scale = Math.min(scale, maxLong / (float) Math.max(w, h));
        if (maxWide > 0) scale = Math.min(scale, maxWide / (float) w);
        int sample = 1;
        while (scale * sample * 2 <= 1f) sample *= 2;

        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        in = c.getContentResolver().openInputStream(src);
        Bitmap b;
        try { b = BitmapFactory.decodeStream(in, null, d); } finally { in.close(); }
        float s = scale * sample;
        Matrix m = new Matrix();
        if (s < 1f) m.postScale(s, s);
        if (turn != 0) m.postRotate(turn);
        Bitmap out = m.isIdentity() ? b : Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (out != b) b.recycle();

        File f = new File(ShareProvider.dir(c), name);
        FileOutputStream fo = new FileOutputStream(f);
        try { out.compress(Bitmap.CompressFormat.JPEG, 92, fo); } finally { fo.close(); }
        out.recycle();

        if (ex != null) try {
            android.media.ExifInterface e = new android.media.ExifInterface(f.getPath());
            List<String> tags = new ArrayList<String>(java.util.Arrays.asList("DateTime", "DateTimeOriginal", "DateTimeDigitized",
                    "Make", "Model", "FNumber", "ExposureTime", "ISOSpeedRatings", "FocalLength", "LensModel"));
            if (keepPlace) tags.addAll(java.util.Arrays.asList("GPSLatitude", "GPSLatitudeRef", "GPSLongitude", "GPSLongitudeRef"));
            for (String t : tags) {
                String v = ex.getAttribute(t);
                if (v != null) e.setAttribute(t, v);
            }
            e.saveAttributes();
        } catch (Throwable ignored) {}
        if (fd != null) fd.close();
        return f;
    }

    static Intent intent(Context c, ArrayList<Uri> uris, String pkg) {
        Intent i;
        if (uris.size() == 1) {
            i = new Intent(Intent.ACTION_SEND);
            i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        } else {
            i = new Intent(Intent.ACTION_SEND_MULTIPLE);
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        i.setType("image/jpeg");
        if (pkg != null) i.setPackage(pkg);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return i;
    }
}
