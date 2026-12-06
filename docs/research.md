# Research: formats, HDR, editor AI, culling

Notes for the next features. Each part ends with what AlphaLink should do. Everything runs on the phone, offline.

## 1. Photo formats and what apps keep

**Ultra HDR / ISO gain maps.** A normal JPG plus a small gain map that HDR screens use to show highlights brighter. Ultra HDR (Android 14) and Apple's format became one standard, ISO 21496-1, in 2025. Chrome, Android 15, iOS 18 and macOS 15 read it. Android 14+ writes it with `Bitmap.setGainmap` and `Bitmap.compress(JPEG)`. Every other viewer sees the normal JPG. AlphaLink 5.17 saves edits this way (Settings > Editing).

**What the apps keep:**
| App | HDR photo | Size kept |
|---|---|---|
| Instagram, Threads | Yes, in posts (not Stories) | 1080–1440 px wide |
| WhatsApp | No: shows the normal JPG, drops the gain map | Standard about 1600 px, HD about 4096 px |
| Facebook | No HDR photos in the app (reports differ) | 2048 px |
| Telegram | No | 2560 px |

**HEIC/HEIF.** About half the size of JPG. Android decodes it from 9 and encodes from 10, but only through `HeifWriter`/MediaCodec, not `Bitmap.compress`. HEIF with a gain map is only on some premium phones. Many messaging apps convert it to JPG anyway.

**AVIF.** Android decodes it from 12 and encodes it with MediaCodec from 14. AVIF with a gain map shows in Chrome, Edge and Safari. There's no `Bitmap.compress` route; the open-source `avif-coder` library (awxkee) encodes it, gain maps included.

**JPEG XL.** Patchy support and no Android decoder yet. Not worth offering.

**Do:**
- "Smaller file" as Save copy: HEIC through `HeifWriter` on Android 10+, about half the size.
- "HDR photo": Ultra HDR JPG, done.
- Share to Instagram keeps HDR, so send HDR edits as HDR there. For WhatsApp and Facebook, a normal JPG at their size (done in 5.17).
- Skip AVIF and JPEG XL for now.

## 2. True HDR from one RAW

The α5100's RAW keeps about 1–2 stops above the JPG's white point. Today the editor folds that range into an SDR picture.

**How:**
- Render the edit twice from the same RAW: the SDR picture as now, and an HDR version where highlights above white aren't compressed. That's the same pipeline with the highlight roll-off off, written to a float texture.
- The gain map is `log2(HDR / SDR)` per pixel, at quarter size, min 1×, max set by the brightest part (up to 4×, two stops).
- Write it with the same `UltraHdr` code as 5.17, which today invents the map from the SDR picture's brightness instead.
- Cost: one extra render at full size and a float read-back on the GPU. That's fine on phones that run the editor.

**Learned reconstruction** (e.g. RawHDR, github.com/yunhao-zou/RawHDR) recovers clipped highlights from neighbours. It's research code, so check the licence; it's too heavy for a first version. Real RAW headroom comes first.

**Do:** add a "From RAW" HDR path in `EditEngine` (a second pass to a float target) and feed its ratio to `UltraHdr`. Keep the SDR-based map for JPG edits.

## 3. Editor: masks, denoise, lens correction

**Subject and people masks.**
- MediaPipe Image Segmenter (selfie, hair, multiclass people) and Interactive Segmenter ("magic touch": tap on a thing to select it). These are TFLite models under Apache 2.0, run fully offline and are a few MB each.
- The Interactive Segmenter fits the masks tool: tap the subject, get a mask, then refine with the brush.
- SAM variants (MobileSAM, EfficientSAM, EdgeSAM) are more precise but still slow on phones.
- MediaPipe needs its Android library (AAR) or the TFLite runtime. The build has no Gradle, so the library goes in as a jar plus `.so` files.

**AI denoise.**
- NAFNet (MIT licence, weights too) has SIDD-trained denoise models with ONNX exports. Run them tile by tile through ONNX Runtime Mobile or TFLite on the GPU.
- Best on RAW: denoise before demosaic, or on the linear image right after. A small width (NAFNet-width32) keeps it usable.
- Heavy work: under Battery saver it waits for the phone to charge.

**Lens correction from the file itself.**
- Sony writes the camera's own correction tables into every ARW: distortion, chromatic aberration and vignetting, as 16-bit arrays in a SubIFD.
- Tag IDs differ between sources (0x7037 / 0x7035 / 0x7032 in ARW per ART and Kestrel; 0x7982 / 0x7980 / 0x797d in SR2SubIFD per ExifTool). Check them against a real α5100 file.
- No lens database needed. It works for every lens the camera knows, including the kit 16–50, which needs it badly at 16 mm.
- Apply as a radial remap in the RAW shader, plus a red/blue scale for chromatic aberration.

**Do:**
1. Lens correction from ARW tags: small, no model.
2. Tap-to-select subject mask with the MediaPipe Interactive Segmenter.
3. NAFNet denoise as a "Clean up noise" button.

## 4. AI culling and stickers

**Blur.** The variance of the Laplacian on the camera's preview JPG, compared within a burst rather than against a fixed number. Fast, no model.

**Closed eyes.** MediaPipe Face Landmarker (Apache 2.0) gives `eyeBlinkLeft` and `eyeBlinkRight` scores from 0 to 1. Above about 0.5 means closed. Mark the shot and prefer an open-eyed frame in the burst.

**Best of a burst.** A score from sharpness, eyes open, faces found and exposure, comparing frames of the same stack. Then a "Keep the best" action that picks it and rejects the rest.

**Search by words.**
- CLIP-style models embed text and pictures in one space. Apple's MobileCLIP is small and fast, but its weights are under Apple's research licence (non-commercial), so it can't go in a public app.
- OpenCLIP models with open weights work (larger), and so does SigLIP. Index thumbnails while charging, store one vector per shot, and search offline.

**Stickers for WhatsApp.**
- Third-party apps add sticker packs through a ContentProvider that WhatsApp reads (the `com.whatsapp.sticker.READ` permission). See WhatsApp's official sample, github.com/WhatsApp/stickers.
- Stickers are 512×512 WebP under 100 KB, 3–30 per pack, plus a tray icon.
- Cut-out: the same subject mask as the editor, then a white outline.

**Do:**
1. Blur and closed-eyes marks plus "Keep the best" in bursts.
2. A sticker pack from selected shots.
3. Word search with an open-weight CLIP model, last: the largest download.

## Sources
- [Ultra HDR (Wikipedia)](https://en.wikipedia.org/wiki/Ultra_HDR)
- [ISO 21496-1 gain maps](https://gregbenzphotography.com/hdr-photos/iso-21496-1-gain-maps-share-hdr-photos/)
- [HDR on Instagram](https://makehdr.com/how-to/how-to-post-hdr-on-instagram)
- [Why HDR looks flat when shared](https://mochify.app/guides/why-hdr-photos-look-flat-when-shared)
- [Android supported media formats](https://developer.android.com/media/platform/supported-formats)
- [avif-coder](https://github.com/awxkee/avif-coder)
- [WhatsApp HD photos](https://www.gsmarena.com/whatsapp_finally_lets_you_send_higher_quality_photos-news-59587.php)
- [MediaPipe Image Segmenter](https://developers.google.com/edge/mediapipe/solutions/vision/image_segmenter)
- [MediaPipe Interactive Segmenter](https://developers.google.com/edge/api/mediapipe/python/mp/tasks/vision/InteractiveSegmenter)
- [EdgeSAM paper](https://arxiv.org/pdf/2312.06660)
- [Face Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/face_landmarker/python)
- [NAFNet licence](https://github.com/megvii-research/NAFNet/blob/main/LICENSE)
- [ml-mobileclip](https://github.com/apple-aiml-research/ml-mobileclip)
- [Sony lens correction tags (ART)](https://github.com/artraweditor/ART/pull/556)
- [Sony tags (ExifTool)](https://owl.phy.queensu.ca/~phil/exiftool/TagNames/Sony.html)
- [Sony ARW distortion correction](https://stannum.io/blog/0PwljB)
- [WhatsApp stickers sample](https://github.com/WhatsApp/stickers/blob/main/Android/README.md)
