# AlphaLink to-do

Status: `[x]` done · `[~]` in progress · `[ ]` planned. Batches ship as GitHub releases.

## Rules for every feature
- Everything happens inside AlphaLink; no other app needed.
- Features that can't apply are removed, not worked around.
- Extras are switches in Settings, with sensible defaults.
- Battery: the camera is always battery-aware (closes when idle, dims while sending, low-battery mode). The phone has a **Battery saver** setting (off by default) that keeps heavy work for when it's charging.
- Offline and on the phone: nothing is uploaded anywhere. Location is removed from shared copies by default.
- Originals are never changed.
- Few taps, plain words, the same black-and-yellow look.
- Public-ready: no personal details in the repo; open-source credits shown in the app.

## Batch 1 (4.0, released)
- [x] Camera: delete through Sony's image database (AvindexStore), with plain file delete as the fallback (to confirm on the camera)
- [x] Camera: low battery mode, screen dims while sending, closes itself when idle
- [x] Camera: id, clock and app version in `/api/info`
- [x] Camera: install an update sent over Wi-Fi (when the camera allows it; to confirm on the camera)
- [x] Phone: update itself and the camera app from GitHub releases
- [x] Phone: offline library
- [x] Phone: several cameras, nicknames, Disconnect and Forget
- [x] Phone: shoots (groups by time gap, titles you can edit)
- [x] Phone: filters
- [x] Phone: pick / reject
- [x] Phone: folder layout setting
- [x] Phone: location (live while connected, track mode, open in Maps, removed when sharing)
- [x] Phone: S Pen (hover preview, button-tap select, button-drag select)
- [x] Phone: Battery saver setting

## 4.1 (released)
- [x] Menus as pages in AlphaLink's look; questions as bottom cards
- [x] Settings grouped into topic pages; About page with credits

## Batch 2 (editor)
- [ ] Switch the license to AGPL-3.0
- [ ] Editor engine: RapidRAW (Rust) over JNI, engine only, AlphaLink's own interface
- [ ] Editor 1: basics (exposure, contrast, highlights, shadows, whites, blacks, white balance, vibrance, saturation, crop, straighten), presets
- [ ] Editor 2: tone curve, HSL, colour grading, sharpening, noise reduction, vignette, grain
- [ ] Editor 3: subject and sky masks, brush and gradient masks (S Pen pressure), AI denoise
- [ ] Editor 4: copy/paste edits, apply to a whole shoot, before/after
- [ ] LUT library: 1000+ LUTs with categories, descriptions, tags and search; packs downloaded once, then offline
- [ ] Auto LUT (on the phone, offline)
- [ ] Auto edit
- [ ] Auto straighten (moved here from batch 1: it belongs with the editor's straighten slider)

## Batch 3 (AI)
- [ ] AI culling: blur, closed eyes, best of a burst, search by words
- [ ] Stickers for WhatsApp

## Later
- [ ] Install the camera app from the phone over a USB OTG cable

## Parked
- Background mode (camera on home Wi-Fi while shooting)
- cRAW repacking (13–17% smaller RAW transfers; only helps when Wi-Fi is the bottleneck)
- Remote shooting with live view
