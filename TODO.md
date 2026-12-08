# AlphaLink to-do

Status: `[x]` done · `[~]` in progress · `[ ]` planned. Batches ship as GitHub releases.

## Rules for every feature
- Everything happens inside AlphaLink; no other app needed.
- Features that can't apply are removed, not worked around.
- Extras are switches in Settings, with sensible defaults.
- Battery: the camera is always battery-aware (closes when idle, dims while sending, low-battery mode). The phone has a **Battery saver** setting (off by default) that keeps heavy work for when it's charging.
- Offline and on the phone: nothing is uploaded anywhere. Location is removed from shared copies by default.
- Originals are never changed.
- Few taps, plain words, the same black-and-yellow look (or the light theme, Settings > Gallery > Theme).
- Public-ready: no personal details in the repo; open-source credits shown in the app.
- Quick wins first: small changes with a big effect ship before big projects.

## Batch 1 (4.0, released)
- [x] Camera: delete through Sony's image database (AvindexStore), with plain file delete as the fallback (to confirm on the camera)
- [x] Camera: low battery mode, screen dims while sending, closes itself when idle
- [x] Camera: id, clock and app version in `/api/info`
- [x] Camera: install an update sent over Wi-Fi (through the camera's own installer from 5.5; to confirm on the camera)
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

## 5.0 (released)
- [x] Opens on the tap screen; Library in its header; no "Your" before the camera name
- [x] First connection of a camera: name and the usual settings on one page
- [x] Gallery: pinch for columns, long-press drag selection, fast scroller, swipe down to close, selection actions
- [x] Editor engine of our own (GPU shaders, MIT kept); RapidRAW dropped because its Rust engine can't be built here
- [x] Editor basics: light, colour, crop, straighten, rotate, mirror; presets; copy/paste edits
- [x] Effects: clarity, sharpening, vignette, grain
- [x] Tips per photo; Auto edit; Auto straighten; Auto look (on the phone, offline)
- [x] Looks: 35 own looks with measured descriptions, categories, search; import .cube and HaldCLUT
- [x] Undo, Revert, hold to compare; Save copy to Pictures/AlphaLink/Edited

## 5.1 (released): the rest of the editor batch
- [x] Tone curve, HSL, colour grading, noise reduction
- [x] Masks: brush with S Pen pressure, linear, radial, sky
- [x] RAW edited from its full range (linear, camera matrix)
- [x] Apply an edit or preset to a selection or a whole shoot; save copies of many at once
- [x] Look packs to download: 26 packs, 1,100+ looks, offline after download
- [x] Make a look from a picture
- [x] Auto edit that learns from your edits

## Editor, later
- [x] Subject masks (tap to select)
- [ ] AI denoise (needs a trained model; the classic noise reduction is in)
- [x] Lens distortion correction for RAW edits
- [x] Zoom in the editor to check sharpening and noise at 100%

## Batch 3 (AI)
- [x] AI culling: blur, closed eyes, best of a burst (search by words still to do)
- [x] Stickers for WhatsApp

## 5.5
- [x] Camera updates over Wi-Fi through the camera's own installer (.spk), root route kept as a fallback; the phone says whether the camera updated
- [ ] Confirm on the camera: install 5.5 with the computer, then a Wi-Fi update to a 5.5.1 test build

## 5.6: redesign
- [x] Library is home: camera pill and camera sheet, quick chips (All, New, Picks, Edited), filter and sort sheet, selection bar (Get, Pick, Edit, Share, Delete), first-run card; More is gone
- [x] Viewer: icon bar, edge swipe to pick or reject, details sheet
- [x] Editor: seven tools, drag on the photo, Save, undo and redo, RAW or JPG asked at the door (Settings, Editing)
- [x] Looks: previews on your photo, tap again for strength, favourites, grid browser
- [x] S Pen: hover previews, side-button actions, mask brush
- [x] Settings: topics with their values, Advanced folded away
- [x] Capture screens (Settings, About) walks the app by itself: library, selecting, sheets, viewer, editor, pages

## Quick wins
- [x] Share sized for the app it goes to: WhatsApp, Instagram and Facebook resize and recompress, so send them the size they keep instead of 24 MP
- [x] Save copy as Ultra HDR JPEG (a JPG with a gain map: Android 14+ shows it brighter on HDR screens, every other viewer sees a normal JPG)

## Photo formats
- [x] Research the formats Android and iOS now read and write (Ultra HDR / ISO gain-map JPEG, HEIC/HEIF, AVIF, JPEG XL), and what Instagram, WhatsApp and Facebook accept and keep (HDR kept or flattened, size limits, recompression)
- [x] Offer the ones that help as Save copy and Share options, with plain names ("HDR photo", "Smaller file")

## HDR from RAW
- [x] Auto true HDR from a single RAW: use the RAW's extra highlight range to build an HDR photo (gain map) instead of only pulling highlights down
- [x] Look at learned RAW-to-HDR reconstruction, e.g. RawHDR (github.com/yunhao-zou/RawHDR); check its licence and whether a model can run on the phone offline

## 5.15–5.16
- [x] Collections: real folders, filled by the time each shot was taken, auto-off, Move
- [x] Shots deleted on the camera stay in the library
- [x] Send as you shoot: the phone's own hotspot or home Wi-Fi
- [ ] Confirm Send as you shoot on the camera (Wi-Fi after leaving the app, power save, reading a shot while it's written)
- [x] Collections: make one from a shoot with one tap; rename the folder too

## Next big ones (see docs/research.md)
- [x] Lens correction from the ARW's own Sony tables (distortion, colour fringing, vignetting)
- [x] True HDR from RAW: second render without highlight roll-off as the gain map
- [x] Smaller file: HEIC copies through HeifWriter
- [x] Tap-to-select subject mask (MediaPipe Interactive Segmenter)
- [x] Blur and closed-eyes marks, Keep the best in bursts
- [ ] Clean up noise (NAFNet): needs a much smaller model first; the SIDD one takes minutes per 24 MP shot on a phone
- [x] WhatsApp sticker pack from selected shots
- [ ] Search by words (open-weight CLIP): needs an open model small enough to download (Apple's MobileCLIP licence is research-only)
- [x] Layers: up to 8, found for you (each person, background, sky, scene parts), each with its own light, colour, HDR glow and effects; opacity, hide, rename, duplicate, merge, erase what it covers
- [x] Tap to add or take away parts of a layer (subject, person's parts, scene, like colour); brush that follows edges; brush the same size on screen at any zoom
- [x] HDR intensity and reach in Light, with what glows shown over the photo
- [x] Show the HDR photo itself in the editor on HDR screens (Light, HDR), as it will be saved
- [x] HDR chosen per edit, off by default; named for its source (HDR from RAW, HDR glow from a JPG); RAW hint
- [x] Models see a sideways-kept photo upright (layers, sky, depth, faces)
- [x] HDR copies in HDR on the Edits page (tiles too) and in the edit view; originals stay as they are
- [x] Photo-first editor: tool bar always there, no title bar, tabs + sliding chip strip + ruler, hints over the photo, curve drawn on the photo, zoom out to 50%
- [x] Phone DNGs developed as RAWs with LibRaw (gain maps, default crop, half size for 50 MP); real file kinds in labels; HEIC named when saved as HEIC
- [ ] Sony ARW through LibRaw too (better demosaic than the built-in bilinear); DNG WarpRectilinear (OpcodeList3) for phone lens distortion
- [ ] Layers: blend modes and pasted pictures (true compositing), healing/clone brush, perspective (upright) correction

## Next
- [ ] Install the camera app from the phone over a USB OTG cable (first-time setup without a computer; port of the Sony-PMCA-RE USB install)
- [ ] Visual first-setup guide: illustrated steps for the first install and first connection, in the README
- [ ] Design review: go through the captured screens and refine layout, spacing, wording and the look across the app

## Parked
- cRAW repacking (13–17% smaller RAW transfers; only helps when Wi-Fi is the bottleneck)
- Remote shooting with live view
