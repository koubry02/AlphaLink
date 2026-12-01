package com.instanttransfer.phone;

import android.graphics.Bitmap;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * The editor's engine: the whole photo lives on the GPU once, and every slider move is one pass
 * of a shader over the screen-sized view. Saving runs the same shader at full size into an
 * off-screen buffer. Colour work happens in linear light; looks are 3D tables applied after.
 */
final class EditEngine implements GLSurfaceView.Renderer {
    private static final String VS =
            "#version 300 es\n" +
            "in vec2 aPos; in vec2 aUv; out vec2 vUv; uniform vec2 uScale; uniform float uFlipY;\n" +
            "void main(){ vUv = aUv; gl_Position = vec4(aPos.x * uScale.x, aPos.y * uScale.y * uFlipY, 0.0, 1.0); }\n";

    private static final String FS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "precision mediump sampler3D;\n" +
            "in vec2 vUv; out vec4 o;\n" +
            "uniform sampler2D uSrc; uniform sampler3D uLut;\n" +
            "uniform vec2 uSrcSize, uCrop, uCenter; uniform mat2 uM;\n" +
            "uniform float uExposure, uContrast, uHigh, uShadow, uWhites, uBlacks, uTemp, uTint, uVib, uSat;\n" +
            "uniform float uClarity, uSharpen, uVignette, uGrain, uLutMix, uOriginal, uPixel, uLod, uAspect;\n" +
            "vec3 toLin(vec3 c){ return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c)); }\n" +
            "vec3 toSrgb(vec3 c){ c = max(c, 0.0); return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c)); }\n" +
            "float luma(vec3 c){ return dot(c, vec3(0.2126, 0.7152, 0.0722)); }\n" +
            "void main(){\n" +
            "  vec2 op = (vUv - 0.5) * uCrop;\n" +
            "  vec2 sp = uM * op + uCenter;\n" +
            "  vec2 uv = sp / uSrcSize;\n" +
            "  if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) { o = vec4(0.0, 0.0, 0.0, 1.0); return; }\n" +
            "  vec3 c = texture(uSrc, uv).rgb;\n" +
            "  if (uOriginal > 0.5) { o = vec4(c, 1.0); return; }\n" +
            "  if (uSharpen > 0.0) {\n" +
            "    vec2 d = uPixel / uSrcSize;\n" +
            "    vec3 b = (texture(uSrc, uv + vec2(d.x, 0.0)).rgb + texture(uSrc, uv - vec2(d.x, 0.0)).rgb\n" +
            "            + texture(uSrc, uv + vec2(0.0, d.y)).rgb + texture(uSrc, uv - vec2(0.0, d.y)).rgb) * 0.25;\n" +
            "    c = clamp(c + (c - b) * uSharpen * 1.5, 0.0, 1.0);\n" +
            "  }\n" +
            "  vec3 l = toLin(c);\n" +
            "  vec3 wb = vec3(exp(0.35 * uTemp), exp(-0.25 * uTint), exp(-0.35 * uTemp));\n" +
            "  l *= wb / luma(wb);\n" +
            "  l *= exp2(uExposure);\n" +
            "  float L = luma(l);\n" +
            "  float y = pow(max(L, 0.0), 1.0 / 2.2);\n" +
            "  float ws = 1.0 - smoothstep(0.0, 0.55, y), wh = smoothstep(0.45, 1.0, y);\n" +
            "  y += uShadow * 0.3 * ws * (1.0 - 0.5 * ws);\n" +
            "  y += uHigh * 0.3 * wh;\n" +
            "  float b0 = -uBlacks * 0.12, w0 = 1.0 - uWhites * 0.18;\n" +
            "  y = (y - b0) / max(0.05, w0 - b0);\n" +
            "  if (uClarity != 0.0) {\n" +
            "    float yb = pow(max(luma(toLin(textureLod(uSrc, uv, uLod).rgb)) * exp2(uExposure), 0.0), 1.0 / 2.2);\n" +
            "    y += (y - yb) * uClarity * 0.9 * clamp(y * (1.0 - y) * 4.0, 0.0, 1.0);\n" +
            "  }\n" +
            "  y = clamp(y, 0.0, 1.5);\n" +
            "  if (uContrast > 0.0) { float yc = clamp(y, 0.0, 1.0); y = mix(y, yc * yc * (3.0 - 2.0 * yc), uContrast); }\n" +
            "  else y = 0.5 + (y - 0.5) * (1.0 + 0.6 * uContrast);\n" +
            "  float Ln = pow(max(y, 0.0), 2.2);\n" +
            "  l *= min(Ln / max(L, 1e-5), 16.0);\n" +
            "  float g = luma(l);\n" +
            "  float mx = max(l.r, max(l.g, l.b)), mn = min(l.r, min(l.g, l.b));\n" +
            "  float s0 = mx > 0.0 ? (mx - mn) / mx : 0.0;\n" +
            "  float s = (1.0 + uSat) * (1.0 + uVib * (1.0 - s0) * 0.9);\n" +
            "  l = g + (l - g) * s;\n" +
            "  c = clamp(toSrgb(l), 0.0, 1.0);\n" +
            "  if (uLutMix > 0.0) {\n" +
            "    float n = 33.0;\n" +
            "    vec3 lc = texture(uLut, c * ((n - 1.0) / n) + 0.5 / n).rgb;\n" +
            "    c = mix(c, lc, uLutMix);\n" +
            "  }\n" +
            "  if (uVignette != 0.0) {\n" +
            "    vec2 q = (vUv - 0.5) * vec2(uAspect, 1.0);\n" +
            "    float r = length(q) / length(vec2(uAspect, 1.0) * 0.5);\n" +
            "    c *= 1.0 + uVignette * smoothstep(0.35, 1.05, r);\n" +
            "  }\n" +
            "  if (uGrain > 0.0) {\n" +
            "    float nz = fract(sin(dot(floor(gl_FragCoord.xy), vec2(12.9898, 78.233))) * 43758.5453) - 0.5;\n" +
            "    c += nz * uGrain * 0.12 * (1.0 - abs(c - 0.5));\n" +
            "  }\n" +
            "  o = vec4(clamp(c, 0.0, 1.0), 1.0);\n" +
            "}\n";

    interface Ready { void onReady(); void onFailed(String why); }

    private int prog, srcTex, lutTex, vbo;
    private int srcW, srcH;
    private Bitmap pending;
    private volatile EditParams params = new EditParams();
    private volatile boolean original;
    private byte[] lutData, lutUploaded;
    private int viewW, viewH;
    private Ready ready;

    void setSource(Bitmap b, Ready r) {
        pending = b;
        ready = r;
        srcW = b.getWidth();
        srcH = b.getHeight();
    }

    void setParams(EditParams p) { params = p; }
    void setOriginal(boolean on) { original = on; }
    void setLut(byte[] rgba) { lutData = rgba; }
    int sourceWidth() { return srcW; }
    int sourceHeight() { return srcH; }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig cfg) {
        try {
            prog = program(VS, FS);
        } catch (RuntimeException e) {
            prog = 0;
            if (ready != null) ready.onFailed(e.getMessage());
            return;
        }
        int[] t = new int[3];
        GLES30.glGenTextures(2, t, 0);
        srcTex = t[0];
        lutTex = t[1];
        GLES30.glGenBuffers(1, t, 2);
        vbo = t[2];
        // x, y, u, v: the top of the photo (v = 0) at the top of the screen
        float[] quad = { -1, -1, 0, 1, 1, -1, 1, 1, -1, 1, 0, 0, 1, 1, 1, 0 };
        FloatBuffer fb = ByteBuffer.allocateDirect(quad.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(quad).position(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.length * 4, fb, GLES30.GL_STATIC_DRAW);
        lutUploaded = null;
        uploaded = false;
        if (pending != null) { upload(); uploaded = true; }
    }

    private boolean uploaded;

    /** The photo arrived after the surface was made: upload it now (GL thread). */
    void onSurfaceCreatedLate() {
        if (pending != null && !uploaded && prog != 0) { upload(); uploaded = true; }
    }

    private void upload() {
        try {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, pending, 0);
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
            if (ready != null) ready.onReady();
        } catch (Throwable t) {
            if (ready != null) ready.onFailed(String.valueOf(t.getMessage()));
        }
    }

    private void uploadLut() {
        if (lutData == null || lutData == lutUploaded) return;
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        ByteBuffer bb = ByteBuffer.allocateDirect(lutData.length).order(ByteOrder.nativeOrder());
        bb.put(lutData).position(0);
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, Looks.N, Looks.N, Looks.N, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE);
        lutUploaded = lutData;
    }

    @Override
    public void onSurfaceChanged(GL10 unused, int w, int h) {
        viewW = w;
        viewH = h;
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glViewport(0, 0, viewW, viewH);
        GLES30.glClearColor(0, 0, 0, 1);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        if (srcW == 0 || !uploaded || prog == 0) return;
        EditParams p = params;
        float[] g = p.geometry(srcW, srcH);
        float aspect = g[0] / g[1], viewAspect = viewW / (float) Math.max(1, viewH);
        float sx = aspect > viewAspect ? 1 : aspect / viewAspect, sy = aspect > viewAspect ? viewAspect / aspect : 1;
        float shown = Math.max(1f, g[0] / (viewW * sx)); // source pixels per screen pixel
        draw(p, g, sx, sy, 1, shown, original);
    }

    private void draw(EditParams p, float[] g, float sx, float sy, float flipY, float pixel, boolean orig) {
        uploadLut();
        GLES30.glUseProgram(prog);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        int aPos = GLES30.glGetAttribLocation(prog, "aPos"), aUv = GLES30.glGetAttribLocation(prog, "aUv");
        GLES30.glEnableVertexAttribArray(aPos);
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 16, 0);
        GLES30.glEnableVertexAttribArray(aUv);
        GLES30.glVertexAttribPointer(aUv, 2, GLES30.GL_FLOAT, false, 16, 8);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
        GLES30.glUniform1i(u("uSrc"), 0);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
        GLES30.glUniform1i(u("uLut"), 1);
        GLES30.glUniform2f(u("uScale"), sx, sy);
        GLES30.glUniform1f(u("uFlipY"), flipY);
        GLES30.glUniform2f(u("uSrcSize"), srcW, srcH);
        GLES30.glUniform2f(u("uCrop"), g[0], g[1]);
        GLES30.glUniform2f(u("uCenter"), g[6], g[7]);
        // GLSL matrices are column-major: columns (m00, m10) and (m01, m11)
        GLES30.glUniformMatrix2fv(u("uM"), 1, false, new float[] { g[2], g[4], g[3], g[5] }, 0);
        GLES30.glUniform1f(u("uExposure"), p.exposure);
        GLES30.glUniform1f(u("uContrast"), p.contrast);
        GLES30.glUniform1f(u("uHigh"), p.highlights);
        GLES30.glUniform1f(u("uShadow"), p.shadows);
        GLES30.glUniform1f(u("uWhites"), p.whites);
        GLES30.glUniform1f(u("uBlacks"), p.blacks);
        GLES30.glUniform1f(u("uTemp"), p.temp);
        GLES30.glUniform1f(u("uTint"), p.tint);
        GLES30.glUniform1f(u("uVib"), p.vibrance);
        GLES30.glUniform1f(u("uSat"), p.saturation);
        GLES30.glUniform1f(u("uClarity"), p.clarity);
        GLES30.glUniform1f(u("uSharpen"), p.sharpen);
        GLES30.glUniform1f(u("uVignette"), p.vignette);
        GLES30.glUniform1f(u("uGrain"), p.grain);
        GLES30.glUniform1f(u("uLutMix"), p.look != null && lutData != null ? p.lookMix : 0);
        GLES30.glUniform1f(u("uOriginal"), orig ? 1 : 0);
        GLES30.glUniform1f(u("uPixel"), pixel);
        GLES30.glUniform1f(u("uLod"), (float) (Math.log(Math.max(srcW, srcH) / 90.0) / Math.log(2)));
        GLES30.glUniform1f(u("uAspect"), g[0] / g[1]);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    private int u(String n) { return GLES30.glGetUniformLocation(prog, n); }

    /**
     * Renders the edit at full size into an off-screen buffer and reads it back. Runs on the GL
     * thread. Returns null if the GPU can't hold it.
     */
    Bitmap export() {
        EditParams p = params;
        float[] g = p.geometry(srcW, srcH);
        int w = Math.round(g[0]), h = Math.round(g[1]);
        int[] max = new int[1];
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, max, 0);
        if (w > max[0] || h > max[0]) {
            float k = max[0] / (float) Math.max(w, h);
            w = (int) (w * k);
            h = (int) (h * k);
        }
        int[] fbo = new int[1], tex = new int[1];
        GLES30.glGenFramebuffers(1, fbo, 0);
        GLES30.glGenTextures(1, tex, 0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0]);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0]);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[0], 0);
        Bitmap out = null;
        try {
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) return null;
            GLES30.glViewport(0, 0, w, h);
            // flipped: the first row read back is the top of the photo
            draw(p, g, 1, 1, -1, Math.max(1f, g[0] / w), false);
            ByteBuffer bb = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
            bb.position(0);
            out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            out.copyPixelsFromBuffer(bb);
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
            GLES30.glDeleteFramebuffers(1, fbo, 0);
            GLES30.glDeleteTextures(1, tex, 0);
        }
        return out;
    }

    /** Frees the photo on the GPU side's copy in memory once it's uploaded. */
    Bitmap source() { return pending; }

    private static int program(String vs, String fs) {
        int v = shader(GLES30.GL_VERTEX_SHADER, vs), f = shader(GLES30.GL_FRAGMENT_SHADER, fs);
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, v);
        GLES30.glAttachShader(p, f);
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("Editor shader: " + GLES30.glGetProgramInfoLog(p));
        return p;
    }

    private static int shader(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("Editor shader: " + GLES30.glGetShaderInfoLog(s));
        return s;
    }
}
