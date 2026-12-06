# AlphaLink 5.35

Install the phone app; the camera app only changes its version number.

- **Fixed: checking for blur and closed eyes skipped RAW-only shots.** It now looks at whatever is on the phone: the JPG, the RAW's own preview, or, if that can't be read, the developed RAW. The RAW's preview is also read more reliably, so RAW-only shots show sharp in the library and the viewer, and stickers work from them too.
- **Every shot gets checked and scored by itself:** shots on the phone are checked in the background (offline, on the phone), newest first, and get a score out of 100 from sharpness and eyes, judged within their shoot and burst. Settings > Editing > "Check new shots for blur and closed eyes" (on). With Battery saver it waits until the phone charges.
- **Find them:** "Blurry" and "Eyes closed" tags on the library squares; filters Blurry, Eyes closed, Best (score 75+) and Not checked yet; sort Best first. The viewer's details show the score and check the shot again on a tap.
- **Default file for RAW + JPG shots:** Settings > Editing > Default file: ask each time, the RAW or the JPG. Anything the default file can't do (not on the phone, camera off) falls back to the other one.
