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
            "in vec2 aPos; in vec2 aUv; out vec2 vUv; uniform vec2 uScale; uniform vec2 uOffset; uniform float uFlipY;\n" +
            "void main(){ vUv = aUv; gl_Position = vec4(aPos.x * uScale.x + uOffset.x, (aPos.y * uScale.y + uOffset.y) * uFlipY, 0.0, 1.0); }\n";

    private static final String FS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "precision mediump sampler3D;\n" +
            "in vec2 vUv; out vec4 o;\n" +
            "uniform sampler2D uSrc, uBlur, uCurve, uMask;\n" +
            "uniform sampler3D uLut;\n" +
            "uniform vec2 uSrcSize, uCrop, uCenter; uniform mat2 uM;\n" +
            "uniform float uExposure, uContrast, uHigh, uShadow, uWhites, uBlacks, uTemp, uTint, uVib, uSat;\n" +
            "uniform float uClarity, uSharpen, uVignette, uGrain, uLutMix, uPixel, uAspect;\n" +
            "uniform float uLinear, uNrLum, uNrCol, uCurveOn, uHslOn, uBalance, uGain, uDehaze;\n" +
            "uniform vec3 uHsl[8];\n" +
            "uniform vec3 uGradeS, uGradeM, uGradeH;\n" +
            "uniform int uMasks, uShowMask;\n" +
            "uniform sampler2D uMask2;\n" +
            "uniform vec4 uMA[8], uMB[8], uMC[8], uMD[8], uME[8];\n" +
            "uniform vec2 uMaskSize; uniform float uMaskLod, uShowHdr, uHdrLo, uHdrHi, uHdrCode;\n" +
            "float W[8];\n" +
            "uniform sampler2D uDepth;\n" +
            "uniform float uLens, uFocus, uFog, uTexScale;\n" +
            "uniform vec3 uFogColor;\n" +
            "const float CENTERS[8] = float[8](0.0, 30.0, 60.0, 120.0, 180.0, 240.0, 270.0, 300.0);\n" +
            "const float WIDTHS[8] = float[8](30.0, 30.0, 45.0, 60.0, 60.0, 45.0, 30.0, 45.0);\n" +
            "vec3 toLin(vec3 c){ return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c)); }\n" +
            "vec3 toSrgb(vec3 c){ c = max(c, 0.0); return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c)); }\n" +
            "float luma(vec3 c){ return dot(c, vec3(0.2126, 0.7152, 0.0722)); }\n" +
            "vec3 fetch(vec2 uv){ vec3 c = textureLod(uSrc, uv, 0.0).rgb; return uLinear > 0.5 ? c : toLin(c); }\n" +
            "vec3 fetchLod(vec2 uv, float lod){ vec3 c = textureLod(uSrc, uv, lod).rgb; return uLinear > 0.5 ? c : toLin(c); }\n" +
            "float coc(vec2 uv, float R){ return clamp(abs(texture(uDepth, uv).r - uFocus) * 2.2, 0.0, 1.0) * R; }\n" +
            "vec3 blurAt(vec2 uv){ vec3 c = texture(uBlur, uv).rgb; return uLinear > 0.5 ? c : toLin(c); }\n" +
            "// how much each layer applies here; where one is part-way (an edge) its edge follows the photo's\n" +
            "// own, from the full-size pixels: each mask texel nearby counts as much as its colour matches this one\n" +
            "void weights(vec2 uv){\n" +
            "  vec4 a = texture(uMask, uv), b = uMasks > 4 ? texture(uMask2, uv) : vec4(0.0);\n" +
            "  float e = dot(step(0.004, a) * step(a, vec4(0.996)), vec4(1.0)) + dot(step(0.004, b) * step(b, vec4(0.996)), vec4(1.0));\n" +
            "  if (e > 0.0) {\n" +
            "    vec2 t = uv * uMaskSize, c0 = floor(t);\n" +
            "    vec3 me = sqrt(max(fetch(uv), 0.0));\n" +
            "    vec4 sa = vec4(0.0), sb = vec4(0.0); float ws = 0.0;\n" +
            "    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {\n" +
            "      vec2 q = (c0 + vec2(float(i), float(j)) + 0.5) / uMaskSize;\n" +
            "      vec3 dc = sqrt(max(fetchLod(q, uMaskLod), 0.0)) - me;\n" +
            "      vec2 dp = q * uMaskSize - t;\n" +
            "      float w = exp(-dot(dc, dc) / 0.004 - dot(dp, dp) / 1.5) + 1e-5;\n" +
            "      sa += texture(uMask, q) * w; ws += w;\n" +
            "      if (uMasks > 4) sb += texture(uMask2, q) * w;\n" +
            "    }\n" +
            "    a = sa / ws; b = sb / ws;\n" +
            "  }\n" +
            "  W[0] = a.r; W[1] = a.g; W[2] = a.b; W[3] = a.a; W[4] = b.r; W[5] = b.g; W[6] = b.b; W[7] = b.a;\n" +
            "}\n" +
            "vec3 rgb2hsv(vec3 c){\n" +
            "  vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);\n" +
            "  vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));\n" +
            "  vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));\n" +
            "  float d = q.x - min(q.w, q.y); float e = 1.0e-10;\n" +
            "  return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);\n" +
            "}\n" +
            "vec3 hsv2rgb(vec3 c){\n" +
            "  vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);\n" +
            "  vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);\n" +
            "  return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);\n" +
            "}\n" +
            "void main(){\n" +
            "  vec2 op = (vUv - 0.5) * uCrop;\n" +
            "  vec2 sp = uM * op + uCenter;\n" +
            "  vec2 uv = sp / uSrcSize;\n" +
            "  if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) { o = vec4(0.0, 0.0, 0.0, 1.0); return; }\n" +
            "  vec3 l = fetch(uv);\n" +
            "  vec2 d = uPixel / uSrcSize;\n" +
            "  // the layers: what each changes, summed by how much it applies here\n" +
            "  for (int i = 0; i < 8; i++) W[i] = 0.0;\n" +
            "  if (uMasks > 0) weights(uv);\n" +
            "  float lNr = 0.0, lBlur = 0.0, lSharp = 0.0, lDz = 0.0, lHue = 0.0, lMono = 0.0, lHdr = 0.0, lWh = 0.0, lBl = 0.0, lVib = 0.0, sm = 0.0;\n" +
            "  for (int i = 0; i < 8; i++) {\n" +
            "    if (i >= uMasks) break;\n" +
            "    float w = W[i];\n" +
            "    if (w <= 0.0) continue;\n" +
            "    lNr += uME[i].x * w; lHdr += uME[i].y * w; lMono += uME[i].z * w;\n" +
            "    lHue += uMD[i].x * w; lDz += uMD[i].y * w; lSharp += uMD[i].z * w; lBlur += uMD[i].w * w;\n" +
            "    sm += uMC[i].x * w; lWh += uMC[i].y * w; lBl += uMC[i].z * w; lVib += uMC[i].w * w;\n" +
            "  }\n" +
            "  float nrl = clamp(uNrLum + lNr, 0.0, 1.0);\n" +
            "  // noise reduction: brightness by an edge-keeping average, colour over a wider area\n" +
            "  if (nrl > 0.0) {\n" +
            "    float y0 = pow(luma(l) + 1e-6, 1.0 / 2.2);\n" +
            "    float sig = 0.015 + nrl * 0.1;\n" +
            "    vec3 sum = l; float ws = 1.0;\n" +
            "    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {\n" +
            "      if (i == 0 && j == 0) continue;\n" +
            "      vec3 s = fetch(uv + vec2(float(i), float(j)) * d * 1.5);\n" +
            "      float dy = pow(luma(s) + 1e-6, 1.0 / 2.2) - y0;\n" +
            "      float w = exp(-dy * dy / (2.0 * sig * sig));\n" +
            "      sum += s * w; ws += w;\n" +
            "    }\n" +
            "    l = mix(l, sum / ws, nrl);\n" +
            "  }\n" +
            "  if (uNrCol > 0.0) {\n" +
            "    vec3 cs = vec3(0.0);\n" +
            "    for (int j = -2; j <= 2; j++) for (int i = -2; i <= 2; i++) {\n" +
            "      vec3 s = fetch(uv + vec2(float(i), float(j)) * d * 3.0);\n" +
            "      cs += s / max(luma(s), 1e-4);\n" +
            "    }\n" +
            "    l = mix(l, luma(l) * cs / 25.0, uNrCol);\n" +
            "  }\n" +
            "  // lens blur from the depth map: each pixel gathers the light of its circle of confusion,\n" +
            "  // only from samples whose own circle reaches it (a sharp subject doesn't smear onto the blur)\n" +
            "  float soft = 0.0;\n" +
            "  if (uLens > 0.0) {\n" +
            "    float R = uLens * 0.022 * max(uSrcSize.x, uSrcSize.y);\n" +
            "    float rc = coc(uv, R);\n" +
            "    if (rc * uTexScale > 0.6) {\n" +
            "      float lod = max(0.0, log2(rc * uTexScale / 6.0));\n" +
            "      vec3 sum = l; float ws = 1.0;\n" +
            "      float a0 = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) * 6.2831853;\n" +
            "      for (int i = 1; i < 48; i++) {\n" +
            "        float rr = sqrt(float(i) / 47.0) * rc, an = a0 + float(i) * 2.3999632;\n" +
            "        vec2 su = uv + vec2(cos(an), sin(an)) * rr / uSrcSize;\n" +
            "        float w = clamp((coc(su, R) - rr) / max(rr * 0.25, 1.0) + 1.0, 0.0, 1.0);\n" +
            "        vec3 s = fetchLod(su, lod);\n" +
            "        w *= 1.0 + 3.0 * smoothstep(0.5, 1.0, luma(s));\n" +
            "        sum += s * w; ws += w;\n" +
            "      }\n" +
            "      l = sum / ws;\n" +
            "      soft = clamp(rc * uTexScale / 2.0, 0.0, 1.0);\n" +
            "    }\n" +
            "  }\n" +
            "  if (uFog > 0.0) {\n" +
            "    float far = 1.0 - texture(uDepth, uv).r;\n" +
            "    l = mix(l, uFogColor, uFog * 0.9 * pow(far, 1.4));\n" +
            "  }\n" +
            "  // a layer's blur: a soft average over a circle, from the smaller copies\n" +
            "  if (lBlur > 0.0) {\n" +
            "    float br = clamp(lBlur, 0.0, 1.0) * 0.015 * max(uSrcSize.x, uSrcSize.y);\n" +
            "    float lod = max(0.0, log2(br * uTexScale / 3.0));\n" +
            "    vec3 sum = vec3(0.0);\n" +
            "    for (int i = 0; i < 12; i++) {\n" +
            "      float rr = sqrt((float(i) + 0.5) / 12.0) * br, an = float(i) * 2.3999632;\n" +
            "      sum += fetchLod(uv + vec2(cos(an), sin(an)) * rr / uSrcSize, lod);\n" +
            "    }\n" +
            "    float k = clamp(lBlur * 4.0, 0.0, 1.0);\n" +
            "    l = mix(l, sum / 12.0, k);\n" +
            "    soft = max(soft, k);\n" +
            "  }\n" +
            "  // skin smoothing where a layer asks for it: an edge-keeping average over a small circle\n" +
            "  if (sm > 0.0) {\n" +
            "    float r = 0.0025 * max(uSrcSize.x, uSrcSize.y);\n" +
            "    float lod = max(0.0, log2(r * uTexScale / 4.0));\n" +
            "    float y0 = pow(luma(l) + 1e-6, 1.0 / 2.2);\n" +
            "    vec3 sum = l; float ws = 1.0;\n" +
            "    for (int i = 0; i < 24; i++) {\n" +
            "      float rr = sqrt((float(i) + 0.5) / 24.0) * r, an = float(i) * 2.3999632;\n" +
            "      vec3 s = fetchLod(uv + vec2(cos(an), sin(an)) * rr / uSrcSize, lod);\n" +
            "      float dy = pow(luma(s) + 1e-6, 1.0 / 2.2) - y0;\n" +
            "      float w = exp(-dy * dy / 0.005);\n" +
            "      sum += s * w; ws += w;\n" +
            "    }\n" +
            "    l = mix(l, sum / ws, clamp(sm, 0.0, 1.0) * 0.9);\n" +
            "  }\n" +
            "  float sharp = max(uSharpen + lSharp, -0.66) * (1.0 - soft) * (1.0 - clamp(sm, 0.0, 1.0));\n" +
            "  if (sharp != 0.0) {\n" +
            "    vec3 b = (fetch(uv + vec2(d.x, 0.0)) + fetch(uv - vec2(d.x, 0.0)) + fetch(uv + vec2(0.0, d.y)) + fetch(uv - vec2(0.0, d.y))) * 0.25;\n" +
            "    l = max(l + (l - b) * sharp * 1.5, 0.0);\n" +
            "  }\n" +
            "  vec3 wb = vec3(exp(0.35 * uTemp), exp(-0.25 * uTint), exp(-0.35 * uTemp));\n" +
            "  l *= wb / luma(wb);\n" +
            "  l *= exp2(uExposure);\n" +
            "  // dehaze: the haze (the local darkest channel) taken off and the rest stretched back; below 0 adds haze\n" +
            "  float dz = uDehaze + lDz;\n" +
            "  if (dz != 0.0) {\n" +
            "    vec3 bl = blurAt(uv) * exp2(uExposure);\n" +
            "    float A = max(0.6, luma(bl) * 1.4);\n" +
            "    if (dz > 0.0) {\n" +
            "      float t = 1.0 - clamp(dz, 0.0, 1.0) * 0.85 * clamp(min(bl.r, min(bl.g, bl.b)) / A, 0.0, 1.0);\n" +
            "      l = max((l - A * (1.0 - t)) / max(t, 0.25), 0.0);\n" +
            "    } else l = mix(l, vec3(A * 0.85), -dz * 0.5);\n" +
            "  }\n" +
            "  // local adjustments from the layers\n" +
            "  float mC = 0.0, mS = 0.0, mSh = 0.0, mHi = 0.0, mCl = 0.0, shown = 0.0;\n" +
            "  if (uMasks > 0) {\n" +
            "    for (int i = 0; i < 8; i++) {\n" +
            "      if (i >= uMasks) break;\n" +
            "      float w = W[i];\n" +
            "      if (i == uShowMask) shown = w;\n" +
            "      if (w <= 0.0) continue;\n" +
            "      vec4 A = uMA[i], B = uMB[i];\n" +
            "      vec3 g2 = vec3(exp(0.35 * A.z), exp(-0.25 * A.w), exp(-0.35 * A.z));\n" +
            "      g2 /= luma(g2);\n" +
            "      l *= mix(vec3(1.0), g2 * exp2(A.x), w);\n" +
            "      mC += A.y * w; mS += B.x * w; mCl += B.y * w; mHi += B.z * w; mSh += B.w * w;\n" +
            "    }\n" +
            "  }\n" +
            "  float L = luma(l);\n" +
            "  float y = pow(max(L, 0.0), 1.0 / 2.2);\n" +
            "  float wsd = 1.0 - smoothstep(0.0, 0.55, y), whi = smoothstep(0.45, 1.0, y);\n" +
            "  y += (uShadow + mSh) * 0.3 * wsd * (1.0 - 0.5 * wsd);\n" +
            "  y += (uHigh + mHi) * 0.3 * whi;\n" +
            "  float b0 = -(uBlacks + lBl) * 0.12, w0 = 1.0 - (uWhites + lWh) * 0.18;\n" +
            "  y = (y - b0) / max(0.05, w0 - b0);\n" +
            "  float cl = uClarity + mCl;\n" +
            "  if (cl != 0.0) {\n" +
            "    float yb = pow(max(luma(blurAt(uv)) * exp2(uExposure), 0.0), 1.0 / 2.2);\n" +
            "    y += (y - yb) * cl * 0.9 * clamp(y * (1.0 - y) * 4.0, 0.0, 1.0);\n" +
            "  }\n" +
            "  // a soft shoulder keeps detail in the brightest parts (the RAW's extra range)\n" +
            "  float k = uLinear > 0.5 ? 0.78 : 1.0;\n" +
            "  float yPre = y;\n" +
            "  if (y > k) y = k + (y - k) / (1.0 + (y - k) / max(1.0 - k, 0.02));\n" +
            "  y = clamp(y, 0.0, 1.0);\n" +
            "  // HDR photo from a RAW: how much brighter than the edit the light really was, up to 2 stops\n" +
            "  if (uGain > 0.5) {\n" +
            "    float hdr = pow(clamp(yPre, 0.0, 1.9), 2.2), sdr = pow(max(y, 1e-4), 2.2);\n" +
            "    float gg = clamp(log2(max(hdr / sdr, 1.0)) / 2.0, 0.0, 1.0);\n" +
            "    o = vec4(gg, 0.5 + 0.5 * clamp(lHdr, -1.0, 1.0), uHdrCode, 1.0); // red: the RAW's light; green: the layers' glow; blue: the settings\n" +
            "    return;\n" +
            "  }\n" +
            "  float cc = uContrast + mC + (uLinear > 0.5 ? 0.2 : 0.0);\n" +
            "  if (cc > 0.0) y = mix(y, y * y * (3.0 - 2.0 * y), min(cc, 1.0));\n" +
            "  else y = 0.5 + (y - 0.5) * (1.0 + 0.6 * cc);\n" +
            "  float Ln = pow(max(y, 0.0), 2.2);\n" +
            "  l *= min(Ln / max(L, 1e-5), 16.0);\n" +
            "  float g = luma(l);\n" +
            "  float mx = max(l.r, max(l.g, l.b)), mn = min(l.r, min(l.g, l.b));\n" +
            "  float s0 = mx > 0.0 ? (mx - mn) / mx : 0.0;\n" +
            "  float sat = (1.0 + uSat) * (1.0 + mS) * (1.0 + (uVib + lVib) * (1.0 - s0) * 0.9) * (1.0 + max(dz, 0.0) * 0.25);\n" +
            "  l = g + (l - g) * sat;\n" +
            "  vec3 c = clamp(toSrgb(l), 0.0, 1.0);\n" +
            "  if (uHslOn > 0.5 || lHue != 0.0) {\n" +
            "    vec3 h = rgb2hsv(c);\n" +
            "    float hue = h.x * 360.0, shift = 0.0, sm = 0.0, lm = 0.0;\n" +
            "    for (int i = 0; i < 8; i++) {\n" +
            "      float dh = mod(hue - CENTERS[i] + 540.0, 360.0) - 180.0;\n" +
            "      float w = max(0.0, 1.0 - abs(dh) / WIDTHS[i]);\n" +
            "      shift += w * uHsl[i].x * 30.0; sm += w * uHsl[i].y; lm += w * uHsl[i].z;\n" +
            "    }\n" +
            "    float s1 = h.y;\n" +
            "    h.x = fract((hue + shift + lHue * 60.0) / 360.0);\n" +
            "    h.y = clamp(h.y * (1.0 + sm), 0.0, 1.0);\n" +
            "    c = hsv2rgb(h);\n" +
            "    c = clamp(c * (1.0 + lm * 0.5 * s1), 0.0, 1.0);\n" +
            "  }\n" +
            "  {\n" +
            "    float y2 = luma(c), bal = uBalance * 0.3;\n" +
            "    float ws2 = 1.0 - smoothstep(0.0, 0.5 + bal, y2), wh2 = smoothstep(0.5 + bal, 1.0, y2);\n" +
            "    float wm2 = clamp(1.0 - ws2 - wh2, 0.0, 1.0);\n" +
            "    vec3 off = ws2 * uGradeS + wm2 * uGradeM + wh2 * uGradeH;\n" +
            "    c = clamp(c + off - luma(off), 0.0, 1.0);\n" +
            "  }\n" +
            "  if (uCurveOn > 0.5) {\n" +
            "    vec3 t = c * (255.0 / 256.0) + 0.5 / 256.0;\n" +
            "    c = vec3(texture(uCurve, vec2(t.r, 0.5)).r, texture(uCurve, vec2(t.g, 0.5)).g, texture(uCurve, vec2(t.b, 0.5)).b);\n" +
            "  }\n" +
            "  if (uLutMix > 0.0) {\n" +
            "    float n = 33.0;\n" +
            "    vec3 lc = texture(uLut, c * ((n - 1.0) / n) + 0.5 / n).rgb;\n" +
            "    c = mix(c, lc, uLutMix);\n" +
            "  }\n" +
            "  if (lMono > 0.0) c = mix(c, vec3(dot(c, vec3(0.2126, 0.7152, 0.0722))), clamp(lMono, 0.0, 1.0));\n" +
            "  if (uVignette != 0.0) {\n" +
            "    vec2 q = (vUv - 0.5) * vec2(uAspect, 1.0);\n" +
            "    float r = length(q) / length(vec2(uAspect, 1.0) * 0.5);\n" +
            "    c *= 1.0 + uVignette * smoothstep(0.35, 1.05, r);\n" +
            "  }\n" +
            "  if (uGrain > 0.0) {\n" +
            "    float nz = fract(sin(dot(floor(gl_FragCoord.xy), vec2(12.9898, 78.233))) * 43758.5453) - 0.5;\n" +
            "    c += nz * uGrain * 0.12 * (1.0 - abs(c - 0.5));\n" +
            "  }\n" +
            "  c = clamp(c, 0.0, 1.0);\n" +
            "  if (uShowMask >= 0) c = mix(c, vec3(1.0, 0.25, 0.2), shown * 0.55);\n" +
            "  if (uShowHdr > 0.5) { // where the HDR photo will glow, warm over the picture\n" +
            "    float yv = 0.75 * luma(c) + 0.25 * max(c.r, max(c.g, c.b));\n" +
            "    float t = smoothstep(uHdrLo, uHdrHi, yv);\n" +
            "    t = clamp(t * t * (3.0 - 2.0 * t) + lHdr, 0.0, 1.0);\n" +
            "    c = mix(c, vec3(1.0, 0.55, 0.05), t * 0.6);\n" +
            "  }\n" +
            "  o = vec4(c, 1.0);\n" +
            "}\n" +
            "\n";

    interface Ready { void onReady(); void onFailed(String why); }

    private int prog, srcTex, blurTex, lutTex, curveTex, maskTex, maskTex2, depthTex, vbo;
    private int srcW, srcH; // full-size source dimensions (geometry is computed on these)
    private Bitmap preview, blur;
    private volatile EditParams params = new EditParams();
    private volatile boolean original;
    private volatile boolean linear;
    private byte[] lutData, lutUploaded;
    private volatile byte[] curveData, maskData;
    private byte[] curveUploaded, maskUploaded;
    private volatile int maskW, maskH, showMask = -1;
    private volatile byte[] depthData;
    private byte[] depthUploaded;
    private volatile int depthW, depthH;
    private volatile float[] fogColour = { 0.75f, 0.78f, 0.82f };
    private volatile Bitmap newPreview;
    private boolean exporting; // export() is drawing from the full-size texture (GL thread only)
    private int viewW, viewH;
    private Ready ready;
    private boolean uploaded;

    /**
     * The photo: a screen-sized copy for editing, a tiny blurred one for clarity, and the full
     * size it will be saved at. linear: the pixels are linear light with values above 1 (RAW).
     */
    void setSource(Bitmap previewCopy, Bitmap blurCopy, int fullW, int fullH, boolean linearLight, Ready r) {
        preview = previewCopy;
        blur = blurCopy;
        srcW = fullW;
        srcH = fullH;
        linear = linearLight;
        ready = r;
        uploaded = false;
    }

    void setParams(EditParams p) { params = p; }
    void setOriginal(boolean on) { original = on; }
    void setLut(byte[] rgba) { lutData = rgba; }
    /** 256 entries of RGBA: the tone curve per channel, or null for none. */
    void setCurve(byte[] rgba) { curveData = rgba; }
    /** Layers as two RGBA images over the source, one after the other (one layer per channel; see MaskPainter), or null. */
    void setMask(byte[] rgba, int w, int h, int show) { maskData = rgba; maskW = w; maskH = h; showMask = show; maskDirty = true; }
    /** Shows where the HDR photo will glow (lo, hi: the brightness it starts and is full at). */
    void showHdr(boolean on, float lo, float hi) { showHdr = on; hdrLo = lo; hdrHi = hi; }
    private volatile boolean showHdr;
    private volatile float hdrLo = 0.6f, hdrHi = 0.92f;
    private volatile boolean maskDirty;
    /** How near each part of the photo is, one byte a pixel over the source (255 nearest), or null; with the fog's colour (linear). */
    void setDepth(byte[] d, int w, int h, float[] fog) { depthData = d; depthW = w; depthH = h; if (fog != null) fogColour = fog; }
    boolean hasDepth() { return depthData != null; }
    /** A changed screen copy (erased parts filled in), uploaded with the next frame. */
    void replacePreview(Bitmap b) { newPreview = b; }
    int sourceWidth() { return srcW; }
    int sourceHeight() { return srcH; }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig cfg) {
        if (!initGl()) return;
        if (preview != null) uploadSource();
    }

    /** Compiles the shader and makes the buffers. False (and the reason reported) on failure. */
    boolean initGl() {
        try {
            prog = program(VS, FS);
        } catch (RuntimeException e) {
            prog = 0;
            if (ready != null) ready.onFailed(e.getMessage());
            return false;
        }
        int[] t = new int[8];
        GLES30.glGenTextures(7, t, 0);
        srcTex = t[0]; blurTex = t[1]; lutTex = t[2]; curveTex = t[3]; maskTex = t[4]; depthTex = t[5]; maskTex2 = t[6];
        GLES30.glGenBuffers(1, t, 7);
        vbo = t[7];
        // x, y, u, v: the top of the photo (v = 0) at the top of the screen
        float[] quad = { -1, -1, 0, 1, 1, -1, 1, 1, -1, 1, 0, 0, 1, 1, 1, 0 };
        FloatBuffer fb = ByteBuffer.allocateDirect(quad.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(quad).position(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.length * 4, fb, GLES30.GL_STATIC_DRAW);
        lutUploaded = curveUploaded = maskUploaded = depthUploaded = null;
        uploaded = false;
        return true;
    }

    /** The photo arrived after the surface was made: upload it now (GL thread). */
    void onSurfaceCreatedLate() {
        if (preview != null && !uploaded && prog != 0) uploadSource();
    }

    private static void params2d(int filter) {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    }

    private void uploadSource() {
        try {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, preview, 0);
            params2d(GLES30.GL_LINEAR);
            mipmaps();
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, blurTex);
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, blur, 0);
            params2d(GLES30.GL_LINEAR);
            uploaded = true;
            if (ready != null) ready.onReady();
        } catch (Throwable t) {
            if (ready != null) ready.onFailed(String.valueOf(t.getMessage()));
        }
    }

    /** Smaller copies of the bound texture, for lens blur and smoothing; without them those read the full one. */
    private static void mipmaps() {
        while (GLES30.glGetError() != GLES30.GL_NO_ERROR) {}
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        if (GLES30.glGetError() == GLES30.GL_NO_ERROR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR);
    }

    private void uploadExtras() {
        Bitmap np = newPreview;
        if (np != null && uploaded && !exporting) { // not while saving: srcTex is the full-size picture then
            newPreview = null;
            preview = np;
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, preview, 0);
            params2d(GLES30.GL_LINEAR);
            mipmaps();
        }
        byte[] dd = depthData;
        if (dd != null && dd != depthUploaded) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTex);
            ByteBuffer bb = ByteBuffer.allocateDirect(dd.length).order(ByteOrder.nativeOrder());
            bb.put(dd).position(0);
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, depthW, depthH, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, bb);
            params2d(GLES30.GL_LINEAR);
            depthUploaded = dd;
        }
        byte[] lut = lutData;
        if (lut != null && lut != lutUploaded) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex);
            ByteBuffer bb = ByteBuffer.allocateDirect(lut.length).order(ByteOrder.nativeOrder());
            bb.put(lut).position(0);
            GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, Looks.N, Looks.N, Looks.N, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE);
            lutUploaded = lut;
        }
        byte[] cv = curveData;
        if (cv != null && cv != curveUploaded) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, curveTex);
            ByteBuffer bb = ByteBuffer.allocateDirect(cv.length).order(ByteOrder.nativeOrder());
            bb.put(cv).position(0);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, 256, 1, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
            params2d(GLES30.GL_LINEAR);
            curveUploaded = cv;
        }
        byte[] mk = maskData;
        if (mk != null && (mk != maskUploaded || maskDirty)) {
            maskDirty = false;
            int plane = maskW * maskH * 4;
            ByteBuffer bb = ByteBuffer.allocateDirect(mk.length).order(ByteOrder.nativeOrder());
            bb.put(mk).position(0);
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTex);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, maskW, maskH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
            params2d(GLES30.GL_LINEAR);
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTex2); // layers 5 to 8 (zeros when there are fewer)
            if (mk.length >= plane * 2) bb.position(plane); else { bb = ByteBuffer.allocateDirect(plane).order(ByteOrder.nativeOrder()); }
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, maskW, maskH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
            params2d(GLES30.GL_LINEAR);
            maskUploaded = mk;
        }
    }

    // looking closer on screen only: how much, and where (in -1..1 screen units); never saved
    private volatile float viewZoom = 1, viewX, viewY;
    private float offX, offY;

    void setView(float zoom, float x, float y) { viewZoom = zoom; viewX = x; viewY = y; }

    @Override
    public void onSurfaceChanged(GL10 unused, int w, int h) {
        viewW = w;
        viewH = h;
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glViewport(0, 0, viewW, viewH);
        int bg = canvas;
        GLES30.glClearColor((bg >> 16 & 255) / 255f, (bg >> 8 & 255) / 255f, (bg & 255) / 255f, 1);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        if (srcW == 0 || !uploaded || prog == 0) return;
        EditParams p = params;
        float[] g = p.geometry(srcW, srcH);
        float aspect = g[0] / g[1], viewAspect = viewW / (float) Math.max(1, viewH);
        float sx = aspect > viewAspect ? 1 : aspect / viewAspect, sy = aspect > viewAspect ? viewAspect / aspect : 1;
        // texels of the screen copy per screen pixel (for sharpening and noise reduction)
        float z = viewZoom;
        float pixel = Math.max(1f, (g[0] * preview.getWidth() / (float) srcW) / (viewW * sx * z));
        offX = viewX;
        offY = viewY;
        draw(original ? neutral(p) : p, g, sx * z, sy * z, 1, pixel, preview.getWidth(), preview.getHeight(), original ? -1 : showMask);
        offX = offY = 0;
        // where the photo landed, in view pixels, for the composition grid drawn over it
        float l = (1 + viewX - sx * z) / 2 * viewW, r = (1 + viewX + sx * z) / 2 * viewW;
        float t = (1 - viewY - sy * z) / 2 * viewH, b = (1 - viewY + sy * z) / 2 * viewH;
        float[] was = shown;
        if (was == null || was[0] != l || was[1] != t || was[2] != r || was[3] != b) {
            shown = new float[] { l, t, r, b };
            Runnable c = onShown;
            if (c != null) c.run();
        }
    }

    /** The photo's rectangle on screen (left, top, right, bottom in view pixels), or null before the first frame. */
    volatile float[] shown;
    /** Called (on the GL thread) when that rectangle changes. */
    volatile Runnable onShown;

    /** The same crop and turn, nothing else: what "hold to compare" shows. */
    private static EditParams neutral(EditParams p) {
        EditParams n = new EditParams();
        n.angle = p.angle; n.quarter = p.quarter; n.flip = p.flip; n.zoom = p.zoom; n.panX = p.panX; n.panY = p.panY; n.aspect = p.aspect;
        return n;
    }

    private void draw(EditParams p, float[] g, float sx, float sy, float flipY, float pixel, int texW, int texH, int show) {
        uploadExtras();
        GLES30.glUseProgram(prog);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        int aPos = GLES30.glGetAttribLocation(prog, "aPos"), aUv = GLES30.glGetAttribLocation(prog, "aUv");
        GLES30.glEnableVertexAttribArray(aPos);
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 16, 0);
        GLES30.glEnableVertexAttribArray(aUv);
        GLES30.glVertexAttribPointer(aUv, 2, GLES30.GL_FLOAT, false, 16, 8);
        bind(0, GLES30.GL_TEXTURE_2D, srcTex, "uSrc");
        bind(1, GLES30.GL_TEXTURE_3D, lutTex, "uLut");
        bind(2, GLES30.GL_TEXTURE_2D, blurTex, "uBlur");
        bind(3, GLES30.GL_TEXTURE_2D, curveTex, "uCurve");
        bind(4, GLES30.GL_TEXTURE_2D, maskTex, "uMask");
        bind(5, GLES30.GL_TEXTURE_2D, depthTex, "uDepth");
        bind(6, GLES30.GL_TEXTURE_2D, maskTex2, "uMask2");
        boolean depth = depthData != null;
        GLES30.glUniform1f(u("uLens"), depth ? p.lensBlur : 0);
        GLES30.glUniform1f(u("uFocus"), p.focus);
        GLES30.glUniform1f(u("uFog"), depth ? p.fog : 0);
        float[] fc = fogColour;
        GLES30.glUniform3f(u("uFogColor"), fc[0], fc[1], fc[2]);
        GLES30.glUniform1f(u("uTexScale"), texW / (float) srcW);
        GLES30.glUniform2f(u("uScale"), sx, sy);
        GLES30.glUniform2f(u("uOffset"), offX, offY);
        GLES30.glUniform1f(u("uFlipY"), flipY);
        // geometry works in full-size pixels; the texture is sampled in 0..1, whatever its size
        GLES30.glUniform2f(u("uSrcSize"), srcW, srcH);
        GLES30.glUniform2f(u("uCrop"), g[0], g[1]);
        GLES30.glUniform2f(u("uCenter"), g[6], g[7]);
        GLES30.glUniformMatrix2fv(u("uM"), 1, false, new float[] { g[2], g[4], g[3], g[5] }, 0);
        GLES30.glUniform1f(u("uExposure"), p.exposure + (linear ? 0.5f : 0f));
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
        GLES30.glUniform1f(u("uDehaze"), p.dehaze);
        GLES30.glUniform1f(u("uShowHdr"), showHdr && !gainPass && flipY > 0 ? 1 : 0);
        GLES30.glUniform1f(u("uHdrLo"), hdrLo);
        GLES30.glUniform1f(u("uHdrHi"), hdrHi);
        GLES30.glUniform1f(u("uHdrCode"), UltraHdr.code(p.hdrStops, p.hdrReach));
        GLES30.glUniform1f(u("uLutMix"), p.look != null && lutData != null ? p.lookMix : 0);
        // sharpening and noise reduction step in texels of the texture being sampled
        GLES30.glUniform1f(u("uPixel"), pixel * srcW / (float) texW);
        GLES30.glUniform1f(u("uAspect"), g[0] / g[1]);
        GLES30.glUniform1f(u("uLinear"), linear ? 1 : 0);
        GLES30.glUniform1f(u("uGain"), gainPass ? 1 : 0);
        GLES30.glUniform1f(u("uNrLum"), p.nrLum);
        GLES30.glUniform1f(u("uNrCol"), p.nrColor);
        GLES30.glUniform1f(u("uCurveOn"), p.hasCurve() && curveData != null ? 1 : 0);
        GLES30.glUniform1f(u("uHslOn"), EditParams.allZero(p.hsl) ? 0 : 1);
        float[] h = new float[24];
        System.arraycopy(p.hsl, 0, h, 0, 24);
        GLES30.glUniform3fv(u("uHsl"), 8, h, 0);
        GLES30.glUniform1f(u("uBalance"), p.balance);
        float[] gs = grade(p.grade[0], p.grade[1]), gm = grade(p.grade[2], p.grade[3]), gh = grade(p.grade[4], p.grade[5]);
        GLES30.glUniform3f(u("uGradeS"), gs[0], gs[1], gs[2]);
        GLES30.glUniform3f(u("uGradeM"), gm[0], gm[1], gm[2]);
        GLES30.glUniform3f(u("uGradeH"), gh[0], gh[1], gh[2]);
        int n = maskData == null ? 0 : Math.min(EditParams.MAX_LAYERS, p.masks.size());
        GLES30.glUniform1i(u("uMasks"), n);
        GLES30.glUniform1i(u("uShowMask"), show);
        GLES30.glUniform2f(u("uMaskSize"), Math.max(1, maskW), Math.max(1, maskH));
        // the level of the photo's smaller copies whose pixels are about the mask's size
        GLES30.glUniform1f(u("uMaskLod"), Math.max(0f, (float) (Math.log(texW / (float) Math.max(1, maskW)) / Math.log(2))));
        float[] ma = new float[32], mb = new float[32], mc = new float[32], md = new float[32], me = new float[32];
        for (int i = 0; i < n; i++) {
            EditParams.Mask m = p.masks.get(i);
            ma[i * 4] = m.exposure; ma[i * 4 + 1] = m.contrast; ma[i * 4 + 2] = m.temp; ma[i * 4 + 3] = m.tint;
            mb[i * 4] = m.saturation; mb[i * 4 + 1] = m.clarity; mb[i * 4 + 2] = m.highlights; mb[i * 4 + 3] = m.shadows;
            mc[i * 4] = m.smooth; mc[i * 4 + 1] = m.whites; mc[i * 4 + 2] = m.blacks; mc[i * 4 + 3] = m.vibrance;
            md[i * 4] = m.hue; md[i * 4 + 1] = m.dehaze; md[i * 4 + 2] = m.sharpen; md[i * 4 + 3] = m.blur;
            me[i * 4] = m.noise; me[i * 4 + 1] = m.hdr; me[i * 4 + 2] = m.mono;
        }
        GLES30.glUniform4fv(u("uMA"), 8, ma, 0);
        GLES30.glUniform4fv(u("uMB"), 8, mb, 0);
        GLES30.glUniform4fv(u("uMC"), 8, mc, 0);
        GLES30.glUniform4fv(u("uMD"), 8, md, 0);
        GLES30.glUniform4fv(u("uME"), 8, me, 0);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** A colour-grading wheel as an RGB push: hue in degrees, amount 0..1. */
    static float[] grade(float hue, float amount) {
        if (amount <= 0) return new float[3];
        double h = Math.toRadians(hue);
        // a colour of that hue around grey, then scaled
        float r = (float) Math.cos(h), g = (float) Math.cos(h - 2 * Math.PI / 3), b = (float) Math.cos(h + 2 * Math.PI / 3);
        float k = amount * 0.12f;
        return new float[] { r * k, g * k, b * k };
    }

    private void bind(int unit, int target, int tex, String name) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit);
        GLES30.glBindTexture(target, tex);
        GLES30.glUniform1i(u(name), unit);
    }

    private int u(String n) { return GLES30.glGetUniformLocation(prog, n); }

    /**
     * Renders the edit at full size from the full-size photo into an off-screen buffer and reads
     * it back. GL thread. Null if the GPU can't hold it.
     */
    private boolean gainPass;
    /** Around the photo on screen: the editor's canvas colour. */
    volatile int canvas = 0xFF000000;

    /** Make an HDR gain map with the next export (RAW edits). */
    volatile boolean hdr;
    private Bitmap lastGain;

    /** The HDR gain map made by the last export from a RAW (quarter size), once. */
    Bitmap takeGain() { Bitmap g = lastGain; lastGain = null; return g; }

    Bitmap export(Object full, EditParams p) {
        lastGain = null;
        float[] g = p.geometry(srcW, srcH);
        int w = Math.round(g[0]), h = Math.round(g[1]);
        int[] max = new int[1];
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, max, 0);
        if (w > max[0] || h > max[0]) {
            float k = max[0] / (float) Math.max(w, h);
            w = (int) (w * k);
            h = (int) (h * k);
        }
        int[] fbo = new int[1], tex = new int[2];
        GLES30.glGenFramebuffers(1, fbo, 0);
        GLES30.glGenTextures(2, tex, 0);
        int keep = srcTex;
        Bitmap out = null;
        exporting = true;
        try {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[1]);
            int fw, fh;
            if (full instanceof Bitmap) {
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, (Bitmap) full, 0);
                fw = ((Bitmap) full).getWidth();
                fh = ((Bitmap) full).getHeight();
            } else { // a RAW in full range: half floats straight to the GPU
                RawDeveloper.LinearImage li = (RawDeveloper.LinearImage) full;
                li.full.position(0);
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, li.width, li.height, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, li.full);
                fw = li.width;
                fh = li.height;
            }
            params2d(GLES30.GL_LINEAR);
            if (p.lensBlur > 0 || smoothing(p) || !p.masks.isEmpty()) mipmaps(); // layers' edges and blur read the smaller copies
            srcTex = tex[1];
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0]);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0]);
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[0], 0);
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) return null;
            GLES30.glViewport(0, 0, w, h);
            // flipped: the first row read back is the top of the photo
            drawInStrips(p, g, w, h, fw, fh);
            ByteBuffer bb = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
            bb.position(0);
            out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            out.copyPixelsFromBuffer(bb);
            if (hdr) { // the gain map, from the same edit: the RAW's own light, and the layers' glow
                int gw = Math.max(1, w / 4), gh = Math.max(1, h / 4);
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0]);
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, gw, gh, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
                GLES30.glViewport(0, 0, gw, gh);
                gainPass = true;
                try { draw(p, g, 1, 1, -1, Math.max(1f, g[0] / gw), fw, fh, -1); } finally { gainPass = false; }
                ByteBuffer gb = ByteBuffer.allocateDirect(gw * gh * 4).order(ByteOrder.nativeOrder());
                GLES30.glReadPixels(0, 0, gw, gh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, gb);
                gb.position(0);
                lastGain = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888);
                lastGain.copyPixelsFromBuffer(gb);
            }
        } finally {
            exporting = false;
            srcTex = keep;
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
            GLES30.glDeleteFramebuffers(1, fbo, 0);
            GLES30.glDeleteTextures(2, tex, 0);
        }
        return out;
    }

    /**
     * The edit at screen size, and its HDR gain map (red: the RAW's light, green: the layers'
     * glow, as export makes it), from the screen copy already on the GPU: for showing the HDR
     * photo in the editor as it will be saved. GL thread only; null before the photo is up.
     */
    Bitmap[] previewHdr(EditParams p, int maxSide) {
        if (srcW == 0 || !uploaded || prog == 0 || preview == null) return null;
        float[] g = p.geometry(srcW, srcH);
        float k = Math.min(1f, maxSide / Math.max(g[0], g[1]));
        int w = Math.max(1, Math.round(g[0] * k)), h = Math.max(1, Math.round(g[1] * k));
        int gw = Math.max(1, w / 4), gh = Math.max(1, h / 4);
        int[] fbo = new int[1], tex = new int[1];
        GLES30.glGenFramebuffers(1, fbo, 0);
        GLES30.glGenTextures(1, tex, 0);
        try {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0]);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0]);
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[0], 0);
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) return null;
            GLES30.glViewport(0, 0, w, h);
            float pixel = Math.max(1f, (g[0] * preview.getWidth() / (float) srcW) / w);
            draw(p, g, 1, 1, -1, pixel, preview.getWidth(), preview.getHeight(), -1);
            ByteBuffer bb = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bb);
            bb.position(0);
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            out.copyPixelsFromBuffer(bb);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, gw, gh, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
            GLES30.glViewport(0, 0, gw, gh);
            gainPass = true;
            try { draw(p, g, 1, 1, -1, Math.max(1f, pixel * 4), preview.getWidth(), preview.getHeight(), -1); } finally { gainPass = false; }
            ByteBuffer gb = ByteBuffer.allocateDirect(gw * gh * 4).order(ByteOrder.nativeOrder());
            GLES30.glReadPixels(0, 0, gw, gh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, gb);
            gb.position(0);
            Bitmap gain = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888);
            gain.copyPixelsFromBuffer(gb);
            return new Bitmap[] { out, gain };
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
            GLES30.glDeleteFramebuffers(1, fbo, 0);
            GLES30.glDeleteTextures(1, tex, 0);
            GLES30.glViewport(0, 0, viewW, viewH);
        }
    }

    /**
     * A full-size draw in bands of rows, each finished before the next: one draw over 24 MP with
     * lens blur can keep the graphics chip busy for seconds, which stutters the whole phone and
     * on some phones gets the graphics reset. Between bands the screen gets drawn.
     */
    private void drawInStrips(EditParams p, float[] g, int w, int h, int fw, int fh) {
        int heavy = p.lensBlur > 0 || smoothing(p) ? 4 : 1;
        int rows = Math.max(16, 4000000 / heavy / Math.max(1, w));
        if (rows >= h) { draw(p, g, 1, 1, -1, Math.max(1f, g[0] / w), fw, fh, -1); return; }
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST);
        try {
            for (int y = 0; y < h; y += rows) {
                GLES30.glScissor(0, y, w, Math.min(rows, h - y));
                draw(p, g, 1, 1, -1, Math.max(1f, g[0] / w), fw, fh, -1);
                GLES30.glFinish();
                Thread.yield();
            }
        } finally {
            GLES30.glDisable(GLES30.GL_SCISSOR_TEST);
        }
    }

    private static boolean smoothing(EditParams p) {
        for (EditParams.Mask m : p.masks) if (m.smooth > 0 || m.blur > 0) return true;
        return false;
    }

    /** For off-screen use (saving many at once): the copies to draw from, without a view. */
    void useOffscreen(Bitmap blurCopy, int fullW, int fullH, boolean linearLight) {
        blur = blurCopy;
        srcW = fullW;
        srcH = fullH;
        linear = linearLight;
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, blurTex);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, blur, 0);
        params2d(GLES30.GL_LINEAR);
        uploaded = true;
    }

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
