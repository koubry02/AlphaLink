// RAW files LibRaw reads (DNG from phones, and more), developed to linear light for the editor.
// LibRaw does the decoding, demosaicing, white balance and colour; this file adds what LibRaw
// leaves to Adobe's DNG SDK: the lens shading gain maps (DNG OpcodeList2, GainMap), which phone
// DNGs rely on, or their corners come out dark and tinted.
//
// Output: RGBA half floats, sRGB primaries, linear, 1.0 = the sensor's white, times 2^ the file's
// BaselineExposure (so a phone DNG that asks to be shown brighter has its highlights above 1).

#include <jni.h>
#include <math.h>
#include <stdint.h>
#include <string.h>
#include <vector>
#include "libraw/libraw.h"

namespace {

// LibRaw keeps where the DNG's OpcodeList2 is in its internal data: a subclass can read it.
class Raw : public LibRaw {
  public:
    int64_t opcode2() { return libraw_internal_data.unpacker_data.meta_offset; }
};

uint32_t be32(const uint8_t* p) { return (uint32_t)p[0] << 24 | (uint32_t)p[1] << 16 | (uint32_t)p[2] << 8 | p[3]; }
double be64f(const uint8_t* p) {
    uint64_t v = (uint64_t)be32(p) << 32 | be32(p + 4);
    double d;
    memcpy(&d, &v, 8);
    return d;
}
float be32f(const uint8_t* p) {
    uint32_t v = be32(p);
    float f;
    memcpy(&f, &v, 4);
    return f;
}

struct GainMap {
    uint32_t top, left, bottom, right, plane, planes, rowPitch, colPitch, pointsV, pointsH, mapPlanes;
    double spacingV, spacingH, originV, originH;
    std::vector<float> gains; // [v][h][mapPlanes]

    // the gain at (row, col) of an image h x w, for plane p (DNG SDK: relative to the image's bounds)
    float at(int row, int col, int h, int w, int p) const {
        double rv = ((row + 0.5) / h - originV) / spacingV, rh = ((col + 0.5) / w - originH) / spacingH;
        rv = rv < 0 ? 0 : rv > pointsV - 1 ? pointsV - 1 : rv;
        rh = rh < 0 ? 0 : rh > pointsH - 1 ? pointsH - 1 : rh;
        int v0 = (int)rv, h0 = (int)rh, v1 = v0 + 1 < (int)pointsV ? v0 + 1 : v0, h1 = h0 + 1 < (int)pointsH ? h0 + 1 : h0;
        float fv = (float)(rv - v0), fh = (float)(rh - h0);
        int mp = p < (int)mapPlanes ? p : mapPlanes - 1;
        auto g = [&](int v, int hh) { return gains[((size_t)v * pointsH + hh) * mapPlanes + mp]; };
        return (g(v0, h0) * (1 - fh) + g(v0, h1) * fh) * (1 - fv) + (g(v1, h0) * (1 - fh) + g(v1, h1) * fh) * fv;
    }
};

// The GainMap opcodes (ID 9) of an opcode list; others are skipped (optional ones) or ignored.
std::vector<GainMap> gainMaps(const uint8_t* file, size_t size, int64_t at) {
    std::vector<GainMap> out;
    if (at <= 0 || (size_t)at + 4 > size) return out;
    const uint8_t* p = file + at;
    const uint8_t* end = file + size;
    uint32_t n = be32(p);
    p += 4;
    for (uint32_t i = 0; i < n && n < 1000; i++) {
        if (p + 16 > end) break;
        uint32_t id = be32(p), bytes = be32(p + 12);
        const uint8_t* q = p + 16;
        p = q + bytes;
        if (p > end) break;
        if (id != 9 || bytes < 76) continue;
        GainMap g;
        g.top = be32(q); g.left = be32(q + 4); g.bottom = be32(q + 8); g.right = be32(q + 12);
        g.plane = be32(q + 16); g.planes = be32(q + 20); g.rowPitch = be32(q + 24); g.colPitch = be32(q + 28);
        g.pointsV = be32(q + 32); g.pointsH = be32(q + 36);
        g.spacingV = be64f(q + 40); g.spacingH = be64f(q + 48); g.originV = be64f(q + 56); g.originH = be64f(q + 64);
        g.mapPlanes = be32(q + 72);
        size_t cnt = (size_t)g.pointsV * g.pointsH * g.mapPlanes;
        if (g.pointsV == 0 || g.pointsH == 0 || g.mapPlanes == 0 || g.rowPitch == 0 || g.colPitch == 0 || 76 + cnt * 4 > bytes) continue;
        if (g.spacingV <= 0 || g.spacingH <= 0) continue;
        g.gains.resize(cnt);
        for (size_t k = 0; k < cnt; k++) g.gains[k] = be32f(q + 76 + k * 4);
        out.push_back(g);
    }
    return out;
}

uint16_t half(float f) {
    if (!(f > 0)) return 0;
    if (f >= 65504.f) return 0x7BFF;
    uint32_t x;
    memcpy(&x, &f, 4);
    int e = (int)((x >> 23) & 0xFF) - 127 + 15;
    uint32_t m = x & 0x7FFFFF;
    if (e <= 0) { // subnormal
        if (e < -10) return 0;
        m |= 0x800000;
        return (uint16_t)((m >> (14 - e)) + ((m >> (13 - e)) & 1));
    }
    uint16_t h = (uint16_t)(e << 10 | m >> 13);
    if (m & 0x1000) h++; // round to nearest
    return h;
}

// The part of the developed picture to keep (x, y, w, h): the file's DefaultCrop, which leaves out the
// sensor's edge pixels the demosaic can't fill well, else everything.
void cropOf(Raw& r, int out[4]) {
    libraw_image_sizes_t& z = r.imgdata.sizes;
    int w = z.width, h = z.height;
    out[0] = 0; out[1] = 0; out[2] = w; out[3] = h;
    const libraw_raw_inset_crop_t& c = z.raw_inset_crops[0];
    int x = (int)c.cleft - z.left_margin, y = (int)c.ctop - z.top_margin;
    if (c.cleft != 0xffff && c.ctop != 0xffff && c.cwidth > 0 && c.cheight > 0 && x >= 0 && y >= 0 && x + c.cwidth <= w && y + c.cheight <= h) {
        out[0] = x; out[1] = y; out[2] = c.cwidth; out[3] = c.cheight;
    }
}

void setup(Raw& r, bool halfSize) {
    libraw_output_params_t& o = r.imgdata.params;
    o.output_bps = 16;
    o.gamm[0] = 1; o.gamm[1] = 1;   // linear
    o.no_auto_bright = 1;
    o.bright = 1;
    o.use_camera_wb = 1;
    o.use_camera_matrix = 1;
    o.output_color = 1;             // sRGB primaries
    o.user_flip = 0;                // as stored: the app turns it by the file's orientation
    o.highlight = 0;                // clip what the sensor clipped: white, not pink
    o.adjust_maximum_thr = 0;       // the white level as the file gives it
    o.half_size = halfSize ? 1 : 0; // very large files: half size, from whole 2x2 cells
}

} // namespace

extern "C" {

// {width, height, half} of the developed picture, or null when LibRaw can't read the file.
JNIEXPORT jintArray JNICALL Java_com_instanttransfer_phone_NativeRaw_info(JNIEnv* env, jclass, jobject file, jint maxPixels) {
    void* buf = env->GetDirectBufferAddress(file);
    jlong size = env->GetDirectBufferCapacity(file);
    if (!buf || size <= 0) return nullptr;
    Raw* r = new Raw();
    jintArray out = nullptr;
    if (r->open_buffer(buf, (size_t)size) == LIBRAW_SUCCESS) {
        int w = r->imgdata.sizes.width, h = r->imgdata.sizes.height;
        bool half = (long long)w * h > maxPixels;
        int crop[4];
        cropOf(*r, crop);
        int s = half ? 1 : 0;
        jint v[3] = { crop[2] >> s, crop[3] >> s, s };
        out = env->NewIntArray(3);
        env->SetIntArrayRegion(out, 0, 3, v);
    }
    r->recycle();
    delete r;
    return out;
}

// Develops into out (width x height RGBA half floats, as info gives them: the default crop kept). Returns {baseline
// exposure, gain maps applied} or null, with the reason in why[0].
JNIEXPORT jfloatArray JNICALL Java_com_instanttransfer_phone_NativeRaw_develop(JNIEnv* env, jclass, jobject file, jobject out, jboolean halfSize, jobjectArray why) {
    uint8_t* buf = (uint8_t*)env->GetDirectBufferAddress(file);
    jlong size = env->GetDirectBufferCapacity(file);
    uint16_t* dst = (uint16_t*)env->GetDirectBufferAddress(out);
    jlong cap = env->GetDirectBufferCapacity(out);
    if (!buf || !dst) return nullptr;
    Raw* r = new Raw();
    setup(*r, halfSize);
    r->set_dataerror_handler(nullptr, nullptr);
    int err = r->open_buffer(buf, (size_t)size);
    if (err == LIBRAW_SUCCESS) err = r->unpack();
    jfloatArray res = nullptr;
    if (err == LIBRAW_SUCCESS) {
        libraw_data_t& d = r->imgdata;
        // lens shading: each gain map scales its pixels, in values over black
        std::vector<GainMap> maps = r->imgdata.idata.dng_version ? gainMaps(buf, (size_t)size, r->opcode2()) : std::vector<GainMap>();
        int applied = 0;
        int H = d.sizes.height, W = d.sizes.width, top = d.sizes.top_margin, left = d.sizes.left_margin, rw = d.sizes.raw_width;
        unsigned* cb = d.color.cblack;
        unsigned maxv = d.color.maximum;
        // as Adobe's DNG SDK does: lift by the gain, then clip at the sensor's white
        if (!maps.empty() && d.rawdata.raw_image)
            for (const GainMap& g : maps) {
                if (g.plane != 0) continue; // a mosaic has one plane
                for (uint32_t row = g.top; row < g.bottom && (int)row < H; row += g.rowPitch)
                    for (uint32_t col = g.left; col < g.right && (int)col < W; col += g.colPitch) {
                        ushort& v = d.rawdata.raw_image[(size_t)(row + top) * rw + col + left];
                        if (v >= maxv) continue;
                        float b = d.color.black + cb[r->COLOR(row, col)];
                        if (cb[4] && cb[5]) b += cb[6 + (row % cb[4]) * cb[5] + col % cb[5]];
                        if (v <= b) continue;
                        float nv = b + (v - b) * g.at(row, col, H, W, 0);
                        v = (ushort)(nv > maxv ? maxv : nv + 0.5f);
                    }
                applied++;
            }
        // LibRaw marks a missing BaselineExposure with -999
        float exposure = d.color.dng_levels.baseline_exposure;
        if (!(exposure > -10 && exposure < 10)) exposure = 0;
        int crop[4];
        cropOf(*r, crop); // in the full picture's pixels, before developing changes the sizes
        int w0 = d.sizes.width; // half size shrinks a mosaic while it's developed, not a LinearRaw: then it's done here
        err = r->dcraw_process();
        if (err == LIBRAW_SUCCESS) {
            int iw = d.sizes.iwidth, ih = d.sizes.iheight;
            int shrunk = iw < w0 ? 1 : 0, m = halfSize && !shrunk ? 2 : 1;
            for (int i = 0; i < 4; i++) crop[i] >>= shrunk;
            int cw = crop[2], ch = crop[3];
            if (crop[0] + cw > iw) cw = iw - crop[0];
            if (crop[1] + ch > ih) ch = ih - crop[1];
            cw /= m; ch /= m;
            if ((jlong)cw * ch * 8 > cap || cw <= 0 || ch <= 0) err = LIBRAW_UNSPECIFIED_ERROR;
            else {
                float k = powf(2.f, exposure) / 65535.f / (m * m);
                size_t o = 0;
                for (int y = 0; y < ch; y++)
                    for (int x = 0; x < cw; x++, o += 4) {
                        float s0 = 0, s1 = 0, s2 = 0;
                        for (int dy = 0; dy < m; dy++)
                            for (int dx = 0; dx < m; dx++) {
                                const ushort* px = d.image[(size_t)(y * m + dy + crop[1]) * iw + x * m + dx + crop[0]];
                                s0 += px[0]; s1 += px[1]; s2 += px[2];
                            }
                        dst[o] = half(s0 * k);
                        dst[o + 1] = half(s1 * k);
                        dst[o + 2] = half(s2 * k);
                        dst[o + 3] = 0x3C00;
                    }
                jfloat v[2] = { exposure, (float)applied };
                res = env->NewFloatArray(2);
                env->SetFloatArrayRegion(res, 0, 2, v);
            }
        }
    }
    if (!res && why && env->GetArrayLength(why) > 0)
        env->SetObjectArrayElement(why, 0, env->NewStringUTF(err == LIBRAW_SUCCESS ? "too large" : LibRaw::strerror(err)));
    r->recycle();
    delete r;
    return res;
}

}
