package com.instanttransfer.phone;

import android.graphics.Bitmap;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * HEIC copies: about half the size of a JPG at the same look. Made by the phone's own HEIC
 * encoder (the one its camera uses) and written with MediaMuxer, as Android's HeifWriter does.
 * Phones without that encoder don't offer it.
 */
final class Heic {
    private Heic() {}

    static final String MIME = "image/vnd.android.heic"; // MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC
    private static Boolean supported;

    static boolean supported() {
        if (supported != null) return supported;
        boolean ok = false;
        try {
            for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!i.isEncoder()) continue;
                for (String t : i.getSupportedTypes()) if (t.equalsIgnoreCase(MIME)) ok = true;
            }
        } catch (Throwable ignored) {}
        return supported = ok;
    }

    /** Writes the picture as a HEIC file. Blocks. */
    static void write(Bitmap pic, File out, int quality) throws Exception {
        int w = pic.getWidth() & ~1, h = pic.getHeight() & ~1;
        int tile = 512;
        MediaFormat f = MediaFormat.createVideoFormat(MIME, w, h);
        f.setInteger("tile-width", tile);                                   // KEY_TILE_WIDTH
        f.setInteger("tile-height", tile);                                  // KEY_TILE_HEIGHT
        f.setInteger("grid-rows", (h + tile - 1) / tile);                   // KEY_GRID_ROWS
        f.setInteger("grid-cols", (w + tile - 1) / tile);                   // KEY_GRID_COLUMNS
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ);
        f.setInteger("quality", quality);                                   // KEY_QUALITY
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 1);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0);
        MediaCodec codec = MediaCodec.createEncoderByType(MIME);
        MediaMuxer mux = null;
        try {
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            int[] px = new int[w * h];
            pic.getPixels(px, 0, pic.getWidth(), 0, 0, w, h);
            boolean fed = false, ended = false;
            int track = -1;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long until = System.currentTimeMillis() + 30000;
            while (!ended) {
                if (System.currentTimeMillis() > until) throw new Exception("The encoder took too long");
                if (!fed) {
                    int in = codec.dequeueInputBuffer(10000);
                    if (in >= 0) {
                        Image img = codec.getInputImage(in);
                        fill(img, px, w, h);
                        codec.queueInputBuffer(in, 0, w * h * 3 / 2, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        fed = true;
                    }
                }
                int o = codec.dequeueOutputBuffer(info, 10000);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    mux = new MediaMuxer(out.getPath(), 3 /* MUXER_OUTPUT_HEIF */);
                    track = mux.addTrack(codec.getOutputFormat());
                    mux.start();
                } else if (o >= 0) {
                    ByteBuffer b = codec.getOutputBuffer(o);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                    if (info.size > 0 && mux != null) {
                        b.position(info.offset);
                        b.limit(info.offset + info.size);
                        mux.writeSampleData(track, b, info);
                    }
                    codec.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) ended = true;
                }
            }
        } finally {
            try { codec.stop(); } catch (Throwable ignored) {}
            codec.release();
            if (mux != null) try { mux.stop(); mux.release(); } catch (Throwable ignored) {}
        }
        if (!out.exists() || out.length() == 0) throw new Exception("The HEIC file came out empty");
    }

    /** ARGB to the encoder's YUV 4:2:0 planes (BT.601 full range), whatever their layout. */
    private static void fill(Image img, int[] px, int w, int h) {
        Image.Plane[] p = img.getPlanes();
        ByteBuffer Y = p[0].getBuffer(), U = p[1].getBuffer(), V = p[2].getBuffer();
        int ys = p[0].getRowStride(), yp = p[0].getPixelStride();
        int us = p[1].getRowStride(), up = p[1].getPixelStride();
        int vs = p[2].getRowStride(), vp = p[2].getPixelStride();
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int c = px[y * w + x], r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                Y.put(y * ys + x * yp, (byte) Math.max(0, Math.min(255, (int) (0.299f * r + 0.587f * g + 0.114f * b))));
                if ((x & 1) == 0 && (y & 1) == 0) {
                    int cu = (int) (-0.169f * r - 0.331f * g + 0.5f * b + 128), cv = (int) (0.5f * r - 0.419f * g - 0.081f * b + 128);
                    U.put((y / 2) * us + (x / 2) * up, (byte) Math.max(0, Math.min(255, cu)));
                    V.put((y / 2) * vs + (x / 2) * vp, (byte) Math.max(0, Math.min(255, cv)));
                }
            }
    }
}
