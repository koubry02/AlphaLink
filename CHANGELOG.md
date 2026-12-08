# Changelog

Camera and phone versions move together. Install both from the same release.

## 5.69

- Save closes the editor and shows the photo's edits, the new copy among them. Tapping Save again on an edit that's already saved no longer makes a second, identical copy.
- While AI makes a copy larger, its tile in Edits is dimmed and shows how far it is; the library's tag follows along too.
- Opening a copy that's still being made larger shows how far it is, with Wait for it and Stop. Stop keeps the copy at the size it was saved. Leaving while you wait asks whether to finish in the background or stop.
- Saving with Larger when the editor waits for it: tap the progress, or go back, to finish in the background or stop and save at the photo's own size.
- Stopping one copy no longer stops the others waiting to be made larger.

## 5.68

- Sharper thumbnails for shots on the phone. Once a shot is on the phone, the grid makes its thumbnail from the phone's copy at the size of a cell, instead of the camera's small 160 px thumbnail. The same goes for pictures added from the phone. Thumbnails get sharper again when you pinch to bigger cells.
- These thumbnails are kept (up to 150 MB, in space Android can clear), so each is made only once and scrolling stays quick.

## 5.67

- **Phone DNGs are now edited as real RAWs.** A DNG added from the phone (Pixel, iPhone ProRAW, Samsung Expert RAW, Xiaomi, OnePlus and others) is developed from its sensor data with [LibRaw](https://www.libraw.org), the standard open RAW library: full highlight range, the phone's white balance and colour, and its own exposure. "HDR from RAW" works on them like on the camera's RAWs.
- The lens shading phones store in their DNGs is applied, as Lightroom does, so corners are no longer dark and tinted. The file's default crop is used too.
- Very large DNGs (50 MP and up) are developed at a quarter of the pixels so the phone has the memory. A DNG LibRaw can't read is still editable from the phone's own rendering, and the editor says so.
- Honest labels: a picture added from the phone shows its real kind everywhere (DNG, HEIC, PNG…) in the library, the viewer, the editor badge and when sharing. Before, everything from the phone said JPG. The "RAW only" filter includes phone DNGs.
- The editor names the format a copy is saved in: with "Save edits as HEIC" on, it says HEIC, and says that HDR copies are saved as JPG (the format that carries HDR).
- Deleting pictures that came from the phone explains that the files themselves are deleted.
- The app is about 1 MB larger (the RAW library for 64- and 32-bit phones).

## 5.66

- HDR is now a choice for each edit, off until you turn it on, like Lightroom's HDR switch. Turning it on for one photo no longer turns it on for every edit after. Undo takes it back like any other change.
- The switch says where the light comes from. From a RAW it's "HDR from RAW", which keeps the RAW's real highlight detail. From a JPG it's "HDR glow", which brightens the photo's lights and adds no detail.
- A RAW with bright skies or lights gets a hint in Light and a tip suggesting HDR from RAW. JPGs get no such nudge.
- Settings: "Save edits as HDR photos" is now "Start new edits with HDR on", off by default. Edits saved earlier keep the HDR setting they were saved with.
- Copying an edit to other photos keeps each edit's own HDR choice.

## 5.65

- Find layers, layer masks, sky, depth and faces now work on photos kept sideways (phone photos turned by their Exif, or ones you rotated): the models see the photo upright. Before, they looked at it on its side, so a person was found as half a body plus whatever was next to them.
- Find layers also uses the subject model, for clean edges around each person.
- Layers found before this update on a turned photo: delete them and tap Find layers again.

## 5.64

- The HDR part of Light now shows the photo in HDR on HDR screens (Android 14+), exactly as it will be saved, so HDR intensity and reach visibly change the glow. Before, the editor only showed the normal picture and the glow appeared in the saved copy.
- Glow areas switches back to the orange overlay of what will glow; screens without HDR keep the orange overlay.
- When the screen can't go as bright as the intensity asks right now, a hint says how far it can.
- The editor's bottom panel fits each tool again: it no longer stays at the tallest tool's height, so the photo gets the room back.
- Edits: HDR copies now show in HDR in the Edits page and when you open one, tiles included. If the screen has no room for HDR right now (low brightness, power saving), the copy says so. Originals stay as the camera made them.

## 5.63

- **The editor is redesigned around the photo.** The photo now gets most of the screen, as in Google Photos, Snapseed and Lightroom: the title bar with Cancel and Apply is gone, the row of tools always shows (tap a tool to switch, tap it again to put its controls away), and each tool's controls take a couple of slim rows.
- **New ruler slider:** the ticks slide under a fixed mark, so a drag nudges the value from where it is instead of jumping to your finger. Double-tap it for zero.
- **Tabs for a tool's parts:** Light has Basic, Curve and HDR; Colour has Basic, Mix and Grading; Effects has Basic, Depth and Larger. Settings sit on one strip that slides sideways, with a dot on the ones you've changed.
- **The tone curve is drawn over the photo**, large, instead of in a small box below it. Colour Mix picks colours from a row of dots.
- **Hints show over the photo** for a moment instead of filling the panel. Tap one to hide it.
- **Layers:** the layers sit on one row with Show and the layer menu at its end. Light, Colour, Effects and Area tabs; Area holds Paint in, Paint out, Tap in, Tap out, Opacity, Brush size and Follow edges.
- **Find layers is more accurate:** each person is traced by the subject model, tiny people at the edge are skipped, and indoor photos no longer get buildings or sky.
- **Zoom out to 50%**, to see and paint right up to the edges with room around the photo. Double-tap the photo to go back.

## 5.62

- **Masks are now Layers, up to eight.** Each has its own light (whites, blacks and HDR glow too), colour (hue, vibrance, black & white), clarity, dehaze, sharpening, blur, noise reduction and skin smoothing, plus opacity.
- **Find layers** splits the photo for you: each person, the background, the sky, plants, water, buildings, mountains, road and ground, each a layer to change on its own.
- **Tap to add and Tap to remove:** tap a shirt the first pick missed to take it in, or tap a part to take it out. Paint in and Paint out work on every layer, and the brush can follow the photo's edges.
- **Tap a layer again** (or ⋯) to rename, duplicate, merge into another, hide, invert, clear its strokes, delete it, or **erase what it covers** from the photo with AI.
- **Sharper layer edges:** found parts are refined against the full photo, not their small map.
- **Fixed: the layer and Erase brushes when zoomed.** The brush stays the same size on screen at any zoom, a pinch no longer leaves a stray mark, the Erase stroke follows the photo as you zoom, and a ring shows the brush under your finger.
- **HDR in Light:** HDR intensity (how much brighter the lights get) and HDR reach (how far into the midtones), with what will glow shown over the photo.
- **Dehaze** in Effects.

## 5.61

- **Swiping in the viewer shows the next photo sharp straight away.** Photos already on the phone were never loaded ahead (only ones on the camera were), so each swipe started on the small thumbnail for a moment. Now the photos either side load ahead, already turned upright, whichever the source.
- **The next photo sits beside this one while you drag**, as in the big gallery apps, instead of black, and it slides into place without a jump.
- The viewer's file line says "camera offline" so it fits.

## 5.60

- **Viewer swiping is smooth and sharp:** the photo moves in whole pixels, so it no longer goes soft while you drag slowly. A photo that's still loading shows its thumbnail smoothed instead of blocky. The next photo slides in once it's on screen, without a hitch, and a slow drag that pauses first still moves it. Touching during a slide finishes it at once.

## 5.59

From a review of every screen and interaction, in dark and light:
- **Viewer:** the photo follows your finger. Drag sideways to the next one (let go early and it springs back; the last one resists), pull down to close, up for details.
- **Library:** one **+** at the top for a new collection or photos from this phone. The collections row only shows when you have some, and the shown collection has an options button (no need to long-press). A first, empty library shows no filters.
- **Asks first:** removing a collection, clearing the edits of several shots and deleting an imported look.
- **Editor:** tapping Save twice no longer saves two copies. Colour Mix names each colour beside a dot, readable on any background. Wrapped setting chips fill the last line too. The Looks carousel says "No look" over the plain photo.
- **Camera Wi-Fi:** the password is hidden, with Show to check it against the camera. The keyboard's key goes from the name to the password, then connects.
- **Downloads:** AI results (depth and erased parts) can be cleared.
- **Battery saver** describes what it really does. The viewer's file line is shorter and fits.

## 5.58

From a review of the whole app:
- **Getting shots:** stopping and tapping Get again straight away can no longer have two transfers write the same file (which could save a damaged copy). A file saved just as you tap Stop counts as on the phone.
- **A file name used again** (the camera's numbering started over, or a new card) is a new shot: it's no longer taken as already on the phone, so Get fetches it and Free the card or Delete after saving never erase it uncopied. Delete after saving also checks the other file of the shot is still in the gallery.
- **Deleting over Wi-Fi** only goes to the camera the shot is from; another camera with the same file name is never touched.
- **Send as you shoot** files shots under the camera that sent them when you have more than one.
- **RAWs of two cameras** (or two shots with the same name) no longer get mixed up in the viewer, editor or Save as DNG.
- **The camera can rest:** with AlphaLink out of sight and nothing moving, the phone stops checking on it, so it closes and powers off on its own as set.
- **Record location and Send as you shoot** keep their own notifications.
- **Adding the same phone picture again** doesn't make a second copy in the library.
- **Free the card** works out what's on the phone without freezing the screen.
- **Larger** reads the copy in bands instead of whole: about a third less memory, and its tiles are reused.
- **Battery saver** keeps the editor's AI on one thread and off the graphics chip on the battery; Larger then waits for the charger.

## 5.57

Fixes from a code review of the AI work:
- **No crash switching RAW and JPG while a mask is being found:** results for the copy no longer shown are dropped, and a map of the wrong size is never used.
- **The download question for a big model can be closed:** Not now (or Back) stops it from coming back while you stay in that photo; Effects, Depth has a chip to ask again. A question already showing never counts as a yes for another download.
- **Erase no longer paints when you pinch:** a touch that became a pinch adds nothing, even after one finger lifts.
- **Larger in the background is steadier:** a copy queued while the last one stops is not left behind; it starts again when AlphaLink opens or comes back; Android 15's daily limit for this kind of work stops it cleanly instead of crashing; Battery saver no longer keeps it running while it waits for the charger. An HDR copy stays HDR when it's made larger. Saving many at once with Larger makes them larger in the background too.
- **The graphics chip lock-out** after a crash is checked once per start, per model, so a theme change or the background job can't lock out the wrong model.
- **Models take turns:** the editor's models and making copies larger don't run side by side.
- **Match my style** takes the colour grading hue from the strongest of your similar edits.
- **Less memory and storage:** erased patches kept in memory are limited; kept depth maps and patches are trimmed.
- An erase started while saving can't blur part of the saved copy.

## 5.56

- **AI no longer takes the phone over:** the models run on the processor with two threads at background priority, one job at a time, and let go of their memory when you leave the editor or the phone runs short. The graphics chip is a Settings switch (Editing, AI on the graphics chip), off by default; a model that was running on it when AlphaLink or the phone went down stays off it from then on.
- **Saving full size draws in bands,** so lens blur or smoothing over 24 MP no longer stalls the graphics chip for seconds at a time.
- **Larger in the background:** with Larger on, the copy is saved straight away and made larger afterwards, with a notification showing how far it is and a Stop button; the larger copy then takes the place of the one saved. "Wait for it" in Larger (or Settings) saves the old way. Battery saver waits for the charger. Real-ESRGAN rests the graphics chip between tiles.
- **Tagged in the edits:** a copy made larger shows "AI 2×" on its picture in the edits and next to the edit mark in the library; while it works, how far it is.

## 5.55

- **The editor's panels never scroll:** every tool fits under the photo. Settings show as chips that wrap onto a second line, with one slider for the chosen one, so swiping can't move a slider by mistake. Masks group their settings (Light, Colour, Detail, Shape); looks pick their group from a list.
- **Tool bar fixed:** names sit centred under their icons; Erase joins the tools.
- **More masks, found for you:** people, plants, water, buildings, mountains, road and ground (from the sky model, no extra download), and face, skin, eyes, hair and clothes (a 16 MB model). Skin starts smoothed and Eyes start brighter and whiter, both adjustable. Any mask can smooth skin. Near or far selects by distance.
- **Lens blur and fog (Effects, Depth):** a depth model (95 MB, asked before downloading) works out what's near and far. Lens blur keeps what's at the focus sharp and blurs the rest like a wide-open lens, with round highlights; tap the photo to focus. Fog fills the distance with haze.
- **Erase:** paint over a person, a wire or a spot of dust and it's filled in from around it (LaMa, 170 MB, asked first). Nothing changes in the original; Undo brings it back.
- **Match my style (Auto):** Auto, then the way you usually change photos like this one, now with the look, vignette, grain, grading and colour mix you give them. Settings > Editing can forget what it learned.
- **Crop suggestions:** Suggest a crop frames the photo around people, faces and what's near or stands out, on a third; tap again for the next of three.
- **Larger (Effects):** save twice the size, or a crop back to the whole photo's size, with detail drawn in by AI: Snapdragon (Qualcomm's QuickSRNet, 2 MB, quick, keeps texture) or Real-ESRGAN (62 MB, cleanest). Up to about 48 MP.
- The big models run on the phone's GPU when it can, else on the CPU. Saving many at once uses the masks, lens blur, fog and erasing too, with the models already on the phone.

## 5.54

- **New look for the viewer and the editor, in both themes:** they follow Settings > Gallery > Theme now. Controls float over the photo as frosted buttons and capsules, the editor's tools sit in a rounded deck under the photo, and sliders are thicker, with the value riding above the knob while you drag. In the viewer, tap the photo to hide the bars and see it on black.
- **Editor tools don't jump under your finger:** the settings panel keeps its height and its scroll position while you tap through it (masks especially), so a tap lands where you aimed.
- **No more black bars on camera thumbnails:** the bars the camera adds above and below its small previews are cut off in the library, the viewer's strip and everywhere else.
- **The library's top bar gets out of the way:** it slides away as you scroll down and comes back with the first move up. Once you're well down, an arrow in it takes you back to the top. The drag handle at the right edge is easier to see.
- **Search closes properly:** the search box has its own X, and Back closes it instead of leaving the app.
- In the light theme, shots on a camera that isn't connected are greyed rather than faded to white.

## 5.53

- **HDR photos glow more:** the gain map now lifts the brightest parts of each photo (skies, clouds, lights, white walls) by up to two stops, whatever the exposure. Before, a photo edited from a RAW only got a boost in highlights it had rolled off, which most photos don't have, so it looked the same as a normal JPG. Mid-tones and faces stay as edited.
- **Saving tells the truth about HDR:** after saving, the copy is read back to check the phone found its gain map. If it didn't, it's kept as a normal JPG and the message says so, instead of claiming an HDR photo.

## 5.52

- **Sky mask takes in clouds:** a small sky model (4 MB, downloaded the first time you add a Sky mask) finds the sky and its clouds, storm clouds included. It's combined with the old colour-based guess, so sunsets still count. Without internet the guess is used alone, as before.
- **Mask edges follow the photo:** Subject and Sky masks are snapped to the edges in the picture, so they hug hair, rocks and horizons instead of spilling over.
- **Touch up any mask with the brush:** on a Subject, Sky, gradient or oval mask, Brush: add paints in what it missed and Brush: remove paints out what it took by mistake (S Pen pressure works). Undo brush clears the touch-ups. Picking a new subject starts them afresh.
- Downloads lists the sky model, to update or delete it.

## 5.51

- **Light theme:** Settings > Gallery > Theme: match the phone (the default), dark or light. The library, sheets and settings follow it. The photo viewer and the editor stay dark in both, so photos look the same.
- **Settings pages keep the phone's status bar** (time, battery) instead of going full screen.
- Switching the theme keeps the camera connected and brings you back to the same settings page.

## 5.50

Fixes from a review of the phone app's screens:

- **Back works in the library on Android 16:** back clears a selection or puts away the progress panel, instead of leaving AlphaLink.
- **"Can't reach the camera" is no longer a dead end:** Back to the library and Work offline are on it. Try again shows the joining screen, so the tap shows. It also suggests the USB cable.
- **The selection bar fits narrow phones and big fonts:** Get, Pick, Edit, Share, Delete and More; Check and Move are under More.
- **Swiping to the next photo from the right edge works:** the edge only picks or rejects when you swipe straight up or down.
- **No toast for every failed file:** the progress panel counts them, and the end of the batch says what went wrong.
- **Shorter messages** where Android cut them off after two lines.
- **Turning off a collection can be undone** from the note that says so.
- **Bottom sheets can be dragged down** to put them away, as their handle suggests.
- **Settings:** Cameras is now Connection, so it no longer opens a page with Cameras inside; texts mention USB where it applies.
- **Filters:** "New" has one name everywhere; Reset clears the sheet in place.
- **Stop in the progress panel asks for a second tap**, so a stray tap doesn't drop the whole batch.
- **TalkBack:** photos in the grid are read out (date, file, pick, on phone or new), switches say on or off, and chosen options say selected. Filter chips are a little taller.

## 5.49

Fixes from a review of the rest of the app:

- **Shots from one camera are never fetched from another:** a queued file waits for the camera it came from. A different camera with the same file name can't fill in for it, and a file whose size doesn't match is refused.
- **Delete after saving waits until the copy is checked:** the size is checked, and a JPG must open, before anything is deleted from the card. Direction and location are written one after the other, so they no longer overwrite each other.
- **Stop always stops:** a file waiting for the camera no longer sits in the list after you tap Stop.
- **Connecting again after the camera drops** no longer gets stuck on "Joining".
- **The camera's screen is right about sending:** it shows a file as sent only when the phone confirmed it, and "Sending ... %" goes away when a send breaks off.
- **The library list is saved safely** when two things change it at once.
- **Stop camera in Send as you shoot** now says the mode is ending, and the end message says you stopped it.
- **A failed save leaves nothing behind** in the gallery.
- **Get says how many shots it queued**, and says "Already getting them" if you tap it twice.
- **Fast transfer setting** explained in plain words.

## 5.48

Fixes from a review of the USB code:

- **Stopping Get over USB really stops:** the file being copied isn't saved half-wanted into the gallery (it was saved but not marked, so the next Get copied it again).
- **One failed copy no longer upsets the cable:** if a copy breaks off (phone full, a timeout), AlphaLink clears what the camera was still sending before the next request, instead of reading leftovers as answers.
- **Progress over USB stays right** while small pictures load at the same time (it could freeze or jump to the wrong file).
- **A second camera isn't mistaken for the first:** a camera is recognised by its serial number; on first sight, by files with the same name and the same size. Sony cameras all name files DSC00001 and so on, so names alone could file a new camera's shots under an old one and hide them as "already on the phone".
- **Previews over USB match Wi-Fi:** shots without a big embedded preview show the full JPG instead of a blurry thumbnail, and RAW+JPG shots fall back to the RAW's preview.
- **Deleting after saving, over USB,** now reads the card again, so deleted shots don't linger as "on the camera".
- **Cable actions don't wait for small pictures:** delete, battery, clock, install and turn off work right away after plugging in.
- **Camera battery over USB** is read on the camera's own scale (some report steps like 0 to 4, not percent), so a full battery isn't taken as nearly empty.
- **Sony game controllers and headsets** no longer make Android offer AlphaLink, and aren't taken for a camera.
- Fixed a possible crash on the Camera on USB page while the card was read again.

## 5.47

- **The camera's clock over USB:** with the camera on the cable, AlphaLink checks its clock like it does over Wi-Fi. If it's more than two minutes off, it offers to set it to the phone's time (where the camera allows it over the cable; otherwise it says where to set it on the camera). The Camera on USB page shows the clock too.
- **Camera battery over USB:** read when plugged in and every minute after, shown in the camera pill, and used like on Wi-Fi: one file at a time under 20%, nothing new under 10% until you say go on.
- **Tapping the camera pill while on the cable** opens the Camera on USB page instead of the Wi-Fi camera sheet.
- **Speed shown:** Get's sheet always shows the speed and whether it's over USB or Wi-Fi, and the "saved" message at the end gives the average, e.g. "12 shots saved · 14.2 MB/s over USB".

## 5.46

- **Get works over the USB cable:** with the camera plugged in (USB Connection: MTP), the library treats the cable like a connection. Get, picking shots and tapping Get, sharing, previews, full-size checks, RAW editing and deleting from the camera all go over the cable. Progress shows in the usual sheet. "Get new shots when you connect" catches up over the cable too.
- **No Wi-Fi while the camera is on the cable:** AlphaLink lets go of the camera's Wi-Fi, doesn't try to join it, and turns Send as you shoot off. Unplug and it's back to Wi-Fi as usual. The camera pill says "USB" with the camera's battery.
- Plugging in a camera in MTP mode no longer opens a page: its shots just appear in the library. A camera in Mass Storage or app install mode still opens the Camera on USB page.
- New shots read over the cable get the same times as the ones the camera app reported over Wi-Fi.

## 5.45

- **Camera on USB:** plug the camera into the phone with a USB cable (USB-C to Micro-USB, or an OTG adapter) and AlphaLink opens its Camera on USB page (also in Settings). No Wi-Fi involved.
  - **Pictures:** with the camera's USB Connection set to MTP, the card is read straight away: every shot shows up in the library with its small picture, and "Get new shots" copies what the phone doesn't have yet, as JPG, RAW or both like Get does, into Pictures/AlphaLink.
  - **Install or update AlphaLink on the camera, no computer needed:** the camera app now comes inside the phone app. The phone switches the camera's USB to app install mode and hands the app to the camera's own installer, the way Sony-PMCA-RE does. Works in MTP and Mass Storage mode, so it also does the very first install.
  - **Camera details:** firmware, battery, free space on the card, lens firmware.
  - **Free up the card:** deletes from the card only the files this phone has.
  - **Turn the camera off** from the phone.

## 5.44

- **Fixed: 5.42 and 5.43 shipped with the wrong version number in the phone app**, so it kept offering an update. Same fixes as 5.42: the faces and eyes model downloads and unpacks properly.

## 5.43

- **Fixed: 5.42 shipped the 5.41 phone app by mistake.** This is the real fix for the faces and eyes model (see 5.42).

## 5.42

- **Fixed: the faces and eyes model never finished downloading** ("The download was incomplete"). Its file has a few bytes in front of the packed models, which Android's unpacker refuses; AlphaLink now unpacks it itself. Closed-eye checks work from now on: tap Download in Settings > Downloads, or just check shots again.

## 5.41

- **Similar shots stack by themselves, like Google Photos:** besides bursts, shots taken seconds apart that look alike (several tries at the same picture) now become one stack. The stack shows its top pick: the one you choose, else your pick, else the best-scored. A stack mark with the count sits in the corner. Open it to swipe through; More > "Make this the top pick" or "Keep this one only" (the rest are rejected, nothing deleted). Settings > Gallery > "Stack bursts and similar shots".
- **The library takes less room:** a slim bar at the top stays; the title, quick views and collections scroll away with the photos. The Get bar at the bottom is smaller and slides away while you scroll down, back when you scroll up.
- **Grid like Google Photos:** tighter gaps, "Today" and "Yesterday" on the shoot headings, and selection shows a circle on every photo, filled with a tick on the selected ones, which shrink with rounded corners.
- **Fixed: tapping a photo on the right edge sometimes scrolled instead.** The fast-scroll handle now only appears while scrolling and only answers on the handle itself, with the month shown while you drag.
- **Settings > Downloads:** the AI models (faces and eyes, subject) with their size: download, update or delete each, and check for updates. Look packs, and the space kept to be quick (RAW copies, RAW previews, shared and update files) with a button to clear each.

## 5.40

- **The camera app no longer goes down on an error.** Any error inside AlphaLink on the camera is now caught: the screen says "AlphaLink hit a problem and kept going" (Trash still exits), the transfer servers keep answering, and the Send as you shoot part on the camera keeps running or stops cleanly. If an error hits before the screen is up, AlphaLink closes quietly instead of leaving Android's "has stopped" box, which can't be closed on the camera.
- **Switching the camera off is never held up by AlphaLink:** saying bye to the phone now takes under a second, all phones at once.
- **See what went wrong:** errors the camera caught are kept in a small log. The camera's details page on the phone shows the last one; tap it to read or copy the log.
- **Fixed: the face model didn't download while connected to the camera.** The download went through the camera's Wi-Fi, which has no internet. It now uses mobile data or a Wi-Fi with internet, like updates do, and says so when there's none. Shots checked before the model arrived get their eyes checked later by themselves.

## 5.39

- **Delete from this phone:** Delete now asks where: from this phone (the JPG and RAW AlphaLink saved, your phone's own pictures included), from the camera, or both. Edited copies stay. Android asks once to confirm files AlphaLink didn't save itself. Works without the camera.
- **Take out of AlphaLink:** shots that are no longer on the camera's card and were never saved can be taken out of the library; the files, if any, are left alone. Delete no longer says to connect when there's nothing on the camera.
- **Work offline:** the camera menu has "Work offline" (or "Disconnect and work offline"), and the joining screen has "Work offline: stop trying to connect". AlphaLink then stops looking for the camera until you tap Connect, so you can view and edit in peace. The camera pill shows "offline".
- **The library refreshes by itself:** when the camera's card changes (shots taken, deleted or the card swapped), the phone lists it again without a tap.
- **N mark:** the camera's N mark doesn't answer while AlphaLink (or any camera app) is open on the camera; that's the camera's firmware. Tap it with AlphaLink closed, or, if it's already open on the camera, just open AlphaLink on the phone: it connects by itself. The camera and phone now say so.

## 5.38

- **Camera clock:** if AlphaLink on the camera is older than 5.37, setting the clock now says to update the camera app first and offers to do it, instead of an error. The camera finds its clock setting more reliably.

## 5.37

- **Setting the camera's clock uses the camera's own setting:** the camera's firmware does let apps set the clock, through a call that takes the time and the time zone together; AlphaLink only looked for one that takes the time alone. It now sets both from the phone: time, time zone and summer time.

## 5.36

- **Setting the camera's clock, second way:** the camera's firmware has no clock setting for apps, so AlphaLink now sets the camera's system clock and hardware clock itself, through the same system route it uses to install updates. If the camera's own clock (the one written into photos) doesn't follow at once, switch the camera off and on and connect again. When it doesn't work, the message shows what the camera did, for a screenshot.

## 5.35

- **Fixed: checking for blur and closed eyes skipped RAW-only shots.** It now looks at whatever is on the phone: the JPG, the RAW's own preview, or, if that can't be read, the developed RAW. The RAW's preview is also read more reliably, so RAW-only shots show sharp in the library and the viewer, and stickers work from them too.
- **Every shot gets checked and scored by itself:** shots on the phone are checked in the background (offline, on the phone), newest first, and get a score out of 100 from sharpness and eyes, judged within their shoot and burst. Settings > Editing > "Check new shots for blur and closed eyes" (on). With Battery saver it waits until the phone charges.
- **Find them:** "Blurry" and "Eyes closed" tags on the library squares; filters Blurry, Eyes closed, Best (score 75+) and Not checked yet; sort Best first. The viewer's details show the score and check the shot again on a tap.
- **Default file for RAW + JPG shots:** Settings > Editing > Default file: ask each time, the RAW or the JPG. Anything the default file can't do (not on the phone, camera off) falls back to the other one.

## 5.34

- **Send as you shoot ends when the camera is switched off:** the camera tells the phone as it shuts down, and if it can't, the phone goes back to normal after a minute without hearing from it (it counts down in its notice). Before the camera is first found, it still waits up to 3 minutes for it to join.
- **Notifications you can see:** Send as you shoot now shows in the notification shade (not only under Silent), with no sound. Each new shot updates one notice with the picture and the count, and a notice says when Send as you shoot ended and why. If notifications are off for AlphaLink, switching Send as you shoot on asks for them.
- **Edit which file? only when both are at hand:** with only the JPG on the phone and the camera off, the editor opens the JPG without asking (and the reverse for the RAW). A RAW already on the phone opens from the phone, without the camera.
- **Grids in the editor:** the grid button by the compare button shows thirds, golden ratio, a square grid, diagonals, centre lines or the golden spiral (choose it again to turn it). On screen only, never in the saved copy; remembered for next time.
- The editor's HDR switch is a compact "HDR", yellow when on.

## 5.33

- **Camera clock from the phone:** when the camera's clock is wrong (for example after the battery was out), AlphaLink asks once on connecting whether to set it to the phone's time, and the camera menu (tap the camera pill) shows "Set the camera's clock". It uses the camera's own clock, the one written into photos. If the camera's firmware doesn't let apps set it, AlphaLink says so and where to set it on the camera.
- **Pictures from this phone:** "+ Phone photos" in the library adds pictures from the phone (its camera, downloads and so on) to edit, share and keep with your shots. The files stay where they are and are never changed. Filter: From this phone. Delete only takes them out of AlphaLink.
- **HDR in one tap:** the editor has an HDR switch next to Save (Android 14 and later). It's remembered for the next edits. HDR works best on a RAW, which has real highlight detail.
- **HDR shown and tagged:** saved HDR edits show in HDR in AlphaLink, are tagged "HDR" in the library and on the Edits page, and the viewer shows an "HDR edit" button (or "Edited") on shots with a saved edit.
- **RAW-only shots look sharp:** shots with only the RAW on the phone show the RAW's own full-screen preview in the library and the viewer, without the camera, instead of the small thumbnail.

## 5.32

- **Fixed: Send as you shoot never received anything.** The phone's receiving part was declared under the wrong name, so Android never started it: no notification, and the camera found nothing listening. It now starts.
- **Look at your edits without the editor:** in a photo's Edits page, tap a saved copy to see it full screen (zoom, swipe between edits) with Edit, Share, Gallery and Delete. In the viewer, More > "See the edited copies" opens the same.
- **Share edited copies:** Share on a photo with a saved edit offers the edited copy first, then the original. Sharing several shots asks whether to send the edited copies where there are any.

## 5.31

- **Send as you shoot checks the phone's local network permission** before starting, and asks for it: without it the camera can't reach the phone.
- **The phone's receiving part restarts itself** if it isn't running while Send as you shoot is on, and its status says whether it's listening for the camera.

## 5.30

- **Why the phone didn't answer, in words:** the camera's screen now says whether it couldn't reach the phone at all, or reached it with nothing listening. The phone's status shows its hotspot address and network, and any problem listening for the camera.

## 5.29

- **The camera retries a stalled join:** if joining the phone's network stops at the password exchange (shown as GROUP_HANDSHAKE or FOUR_WAY_HANDSHAKE), it starts the join over after 8 s, up to three times.

## 5.28

- **Send as you shoot is started by hand, each time:** switch it on in the camera menu (tap the camera pill) while connected. It no longer starts by itself when the phone connects, and once it ends the switch is off again. Settings keeps only how it works (network, RAW).

## 5.27

- **Fixed: Send as you shoot joined the wrong network.** With other networks saved on the camera (Menu > Wireless > Access Point Settings), the camera could join one of those instead of the phone's. It now joins only the phone's network, and switches back if it lands elsewhere.

## 5.26

- **Back to normal by itself after Send as you shoot:**
  - Open AlphaLink on the camera: the camera tells the phone, the phone closes its hotspot and connects the usual way.
  - Switch the camera off (or restart the phone): after 3 minutes without the camera, the phone ends Send as you shoot, and the next time you open AlphaLink it connects normally.
  - Switch the camera on: it forgets the phone's hotspot address and network, so its own Wi-Fi features work as usual.

## 5.25

- **Send as you shoot switch in the camera menu** (tap the camera pill). Switched on while connected, it starts right away; otherwise it starts at the next connection.
- **Centred labels** under the icons in the camera menu and the selection bar.

## 5.24

- **Fixed: the camera hanging on the phone's hotspot** ("not responding", blank screen, power switch ignored). The camera waited for the hotspot to give it an address, and while it waited the camera's whole Wi-Fi hung. Now the phone gives the camera a fixed address on its hotspot, so it never has to ask, and the phone knows where to find it straight away.
- **The camera app no longer freezes when the camera's Wi-Fi does:** every Wi-Fi call happens out of the way of the screen and keys. If the Wi-Fi stops answering, the camera says so and Trash still exits.
- **Clearer keys on the camera:** the screen only lists Trash, the one key that does something.
- After Send as you shoot, the camera goes back to asking networks for an address by itself, so Sony's own Wi-Fi features keep working.

## 5.23

- **Send as you shoot starts right away** when you switch it on while connected, and the camera menu (tap the pill) has Start Send as you shoot. Before, it only started at the next connection.
- **The camera stops waiting sooner:** it counts as on the phone's hotspot as soon as it has an address, asks again if the hotspot hasn't given one after 12 s, and waits up to 60 s. The screen says when it's joined and only waiting for an address.

## 5.22

- **Wi-Fi off on the phone:** Connect now says so and opens Android's Wi-Fi switch, instead of trying forever. The phone's Wi-Fi has to be on to reach the camera; which home network it's on doesn't matter.

## 5.21

- **Fixed: the camera app could freeze on a blank screen** (even the power switch did nothing) when opened while Send as you shoot was still running. Ending Send as you shoot now happens out of the way, takes at most a few seconds, and the screen says "Ending Send as you shoot" meanwhile.
- **The camera finds the phone more surely:** it now knows the phone's address from the network it joined and says hello to it directly, instead of only calling out to everyone. Phone hotspots often drop those calls.
- **The camera's screen says whether the phone answered** before it goes back to shooting: "Phone found", or where it looked and that the phone didn't answer (then it waits 10 s so you can read it).
- **The phone's status says where it searched** when it can't find the camera.

## 5.20

- **Fixed: the camera said Ready but the phone couldn't join.** The camera's own Wi-Fi is one of its saved networks, and Send as you shoot switched it off when the camera joined the phone's hotspot. The camera app now switches it back on each time it starts, and Send as you shoot no longer touches it.
- **Opening the camera app after Send as you shoot** no longer loses the camera's Wi-Fi to the background part shutting down late.
- **A tap on the N mark now says so** on the phone, with the camera's network name, so you know the tag was read.

If the camera is stuck on an older version and the phone can't join it: install this camera app once with the computer (PMCA-RE RELOADED, as at first install), or on the camera use Menu > Wireless > Reset Network Set., then tap the N mark again.

## 5.19

- **Send as you shoot shows what it's doing:** the camera pill says "Send as you shoot, waiting" until the camera joins, then "sending as you shoot" with how many files came in. Tap the pill for the full status (which network, how long nothing was heard, why the camera dropped). New shots appear in the library as you take them.
- **Turn off Send as you shoot** from the camera pill or the big button. It also stops the camera's AlphaLink.
- **The phone finds the camera more surely:** when the camera's signal doesn't get through, the phone asks every address on its hotspot or Wi-Fi.
- **Back to a normal connection works again:** the phone closes its hotspot first, and the camera no longer keeps chasing the old hotspot after Send as you shoot.
- **Connecting keeps trying for 45 seconds** after a tap on the N mark or a Connect tap, so a camera that needs a few seconds to open its Wi-Fi is still caught. The pill stays orange while it tries and says how long it will keep at it and what went wrong on the last try.

## 5.18

- **Lens correction in RAW edits:** the camera writes its own correction data for the lens into every RAW. AlphaLink now uses it: bent lines straighten (the kit 16–50 at 16 mm especially), dark corners even out, and colour fringes go. On by default; Settings > Editing.
- **Subject mask:** in Masks, choose Subject and tap a person, animal or thing. It's found for you, then change just it, or Invert to change everything else.
- **Check for blur and closed eyes:** select shots and tap Check, or use a shoot's page. Blurry frames and shut eyes are found; show them, reject them, or Keep the best of each burst (the sharpest frame with eyes open is picked, the rest rejected).
- **WhatsApp stickers:** select 3 to 30 shots, Edit, Make WhatsApp stickers. The subject of each is cut out with a white edge and the pack goes straight into WhatsApp.
- **HDR photos from RAW:** with Save edits as HDR photos on, edits of RAW files now use the RAW's real highlight detail for the HDR glow.
- **Smaller files:** Settings > Editing > Save edits as HEIC, about half the size of a JPG, on phones with a HEIC encoder.
- The subject and face models (about 6 and 4 MB) download once, the first time you use them. After that everything runs on the phone, offline.

## 5.17

- **Share at the right size:** sharing JPGs asks where to: WhatsApp (4096 px, what it keeps in HD), Instagram (1440 px wide), Facebook (2048 px), Telegram (2560 px) or other apps at full size. The copy is made from the original, turned the right way, so it looks sharper and sends faster than letting the app shrink 24 MP. Switch it off in Settings > Gallery.
- **HDR photos:** Settings > Editing > Save edits as HDR photos (Android 14 and later). Saved edits get a gain map, so bright skies and lights glow on HDR screens and in Instagram posts. Other viewers see the normal JPG.
- **Shoot to collection:** on a shoot's page, Make it a collection moves the whole shoot into its own folder.
- **Rename moves the folder:** renaming a collection now moves its files to the new folder name.

## 5.16

- **Send as you shoot:** turn it on in Settings > Getting shots. The next time the phone connects, it makes its own small hotspot and gives its name and password to the camera, so there's nothing to type. The camera joins it, AlphaLink keeps running in the background, and the camera goes back to shooting. Each new shot comes to the phone by itself, into the collection that's on.
- **Or your home Wi-Fi:** choose Home Wi-Fi as the network and enter its password once. The camera only sees 2.4 GHz networks.
- **Ending it:** connect to the camera again, or tap Turn off in the notification. The camera also stops after 10 minutes with nothing new.
- First version: if a step doesn't work, the camera screen shows where it stopped.

## 5.15

- **Collections:** tap **+ Collection** above the library, give it a name ("Forest visit"), and every shot you take from then on goes into its own folder, Pictures/AlphaLink/Forest visit. Shots still on the camera belong too, and land in that folder when you get them. One collection is on at a time: starting a new one turns the old one off. The strip at the top shows where shots are going; tap it to stop.
- **Turns itself off:** a collection stops after 6 hours with no new shots. Change it in Settings > Getting shots > Collections.
- **Browse and manage:** tap a collection to see only its shots. Hold it to turn it on or off, rename, share, or remove it (files stay).
- **Move:** select shots and tap **Move** to put them in another collection, a new one, or back to the usual folders. Files already on the phone move with them.
- **Deleted on the camera, kept on the phone:** shots you got before and then deleted from the card stay in the library, with a small phone mark.
- **On phone filter:** show only the shots already on this phone, next to Not on phone.

## 5.14

- **Stop really stops:** stopping on the phone now also stops the camera in the middle of the file it's sending, over fast transfer and plain HTTP alike.
- **Connects by itself:** after the Wi-Fi drops, when you come back to the app, and on an NFC tap, AlphaLink connects without a tap on Connect. If the camera isn't around it keeps looking, slowly, while the app is open. A join that gets no answer gives up after 30 seconds and tries again, instead of staying on "connecting".
- **Several edits per photo:** each edit is kept on its own and saves its own copy. In the editor, the edits button at the top switches between them, starts a new one from the original, or copies the one you're on.
- **The library shows the originals,** with a small pencil on shots that have edits. Edit in the viewer opens that photo's own gallery of edits: saved copies, edits not saved yet, and New edit. Long-press an edit to delete it.
- **Looks, Samsung style:** a carousel with the look's name above it. Drag left or right and the look in the middle is on the photo. Tap it to set its strength.
- **Haptics:** a light tap on buttons, chips, sheet rows and settings rows, and ticks as sliders and photo drags move through their range and as looks pass the middle.

## 5.13

- **Leaving the editor asks again:** Back inside a tool used to undo that tool's changes, so there was nothing left to ask about. Back now closes the tool and keeps its changes (the tool's ✕ still undoes them). Leaving then asks: Save a copy, Discard changes, or Keep editing. It also asks for an earlier edit that was never saved as a copy.

## 5.12

- **Bursts:** the thumbnails of every shot in a burst are now fetched and kept on the phone, not only the first one. Opening a burst shows all its shots at once, and they stay there after the camera disconnects. They load after what's on screen, so the library stays quick.

## 5.11

- **Editor, Back:** Back (button or gesture) now closes the open tool, like its Cancel, instead of leaving the editor. A second Back leaves.
- **Leaving with changes** asks first: Save a copy, Discard changes, or Keep editing. Nothing is asked when nothing changed since you opened the photo or last saved.

## 5.10

- **Library:** the main button at the bottom ("Connect and get N new") is a full-height button again. It had shrunk to one line of text.

## 5.9

- **Zoom in the editor:** pinch to zoom up to 800%, move two fingers to look around. With no tool open, double-tap zooms in on that spot and double-tap again zooms out; one finger moves around while zoomed. Zoom is only for looking: it isn't saved and doesn't crop. Masks are painted where you see them at any zoom.

## 5.8

- **Editor, closer to the design:** the drag picker no longer stays on screen when you change tools. Panels are only as tall as what's in them. Curve, Mix and Grading chips look like the setting chips next to them. Looks has one row of groups, with Presets as one of them. Masks offers Brush, Gradient, Radial and Sky straight away.
- **Looks grid** fits three columns on the screen.
- **Capture screens** now includes the photo itself in editor screenshots.

## 5.7

- **Settings:** one list of topics, each with its value: Getting shots, Editing, Gallery, Cameras, Location, Battery, Updates, Backup. Transfer tuning switches are folded under Advanced.
- **Masks with the S Pen:** once the pen has painted, a finger or palm no longer paints by accident.

## 5.6

- **Looks:** previews on your photo in groups (For this photo, Favourites, Recent, Film, B&W, Cinematic, Warm, Moody). Tap a look to try it, tap it again for its strength. Long-press for Favourites. Browse all is a grid, with the downloadable packs right under it. With the S Pen, hovering a look shows it on the photo.
- **S Pen:** sliders move in finer steps with the pen, and hovering shows each setting's value.
- **Settings:** a new Editing topic.
- **Library is home.** The camera sits in a pill at the top, with its own sheet. Quick chips (All, New, Picks, Edited), a filter and sort sheet, and a bar for what you selected: Get, Pick, Edit, Share, Delete.
- **Viewer:** five icon actions, swipe along the right edge to pick or reject and move on, swipe up for the details.
- **Editor, redesigned.** Seven tools along the bottom: Auto, Looks, Light, Colour, Effects, Crop, Masks. A dot marks the tools you've used. Each tool shows its settings as chips with their values over one slider, with Cancel and Apply. Curve sits in Light, Mix and Grading in Colour, Presets in Looks.
- **Change it on the photo:** drag up or down to pick a setting, left or right to change it, double-tap to put it back, hold to see the original. With the S Pen a drag moves in finer steps, and holding its side button shows the original.
- **Save, Undo and Redo** at the top. Tips wait in a chip on the photo.
- **RAW or JPG:** for a shot that has both, the editor asks which to edit, with "Don't ask again". The badge at the top switches later and keeps your changes. Settings has a new Editing topic for it.
- **Auto edit, rebuilt.** It now checks each step on the photo as the editor will show it, so the sliders stop working against each other. Exposure is set last, so the other sliders can't undo it. Nothing new is pushed to white, including a sky that clips in one colour. Night shots, snow and sunsets keep their mood.
- **White balance in Auto** only goes by parts of the photo that should be grey. A forest or a sunset is no longer tinted. A blue cast in shade is taken out, and a warm room keeps some warmth.
- **RAW:** Auto knows the editor shows a RAW brighter and with more contrast. It brings back highlights that look clipped but are still in the file.
- **Tips:** they read the photo as it looks with your edit and offer Auto's values. They used to offer fixed amounts. The colour cast is named the right way round, so it no longer says "blue" when the photo is orange.
- **Learning:** Auto learns only from light and colour you change yourself, not from a crop or a look. Earlier learning is reset once.

## 5.5

- **Camera updates over Wi-Fi, fixed.** The camera app now wraps the new version in Sony's app package format and opens it with the camera's own installer, the way OpenMemories App Store installs apps. No special rights are needed. The installer shows its screen on the camera while it works.
- **The phone says how it went:** "AlphaLink on the camera is now 5.x", or why the camera didn't update (not enough space, battery too low, too hot, or the package couldn't be read).
- **Correction:** the 5.3 and 5.4 notes said Wi-Fi camera updates were confirmed working. They weren't. The install ran without the settings Android's package manager needs to start, so it never went in, and the test only checked that the command could run. Install 5.5 on the camera once with the computer; updates after that go over Wi-Fi.
- The old route (installing with system rights through the message bus) stays as a fallback, now with the right settings and a log the phone can read.
- Credits: OpenMemories App Store, in Settings → About and the README.

## 5.4

- **Camera:** the Wi-Fi update path (run installs through the message bus) is confirmed working on the a5100 and is now the default. Removed the on-screen update-access self-test that was only there to prove it.
- **Phone:** carries the screen-capture tool for design review (Settings, About).

## 5.3

- **Camera updates over Wi-Fi** can run with the camera's own privileges through its internal message bus, so no open telnet is needed.
- **Phone:** capture the app's own screens to images (Settings, About), for design review.

## 5.1

- **Tone curve** for all channels or red, green and blue, with the photo's histogram behind it.
- **Colour mix (HSL)** for eight colours, and **colour grading** of shadows, midtones and highlights.
- **Detail:** noise reduction for brightness and for colour, next to sharpening.
- **Masks:** brush (S Pen pressure sets the strength), linear gradient, radial and sky, up to four per photo, each with exposure, contrast, highlights, shadows, temperature, tint, saturation and clarity.
- **RAW in full range:** a RAW is developed linearly from the sensor data (camera white balance and colour matrix), so highlights the JPG clipped can be recovered. Shots with both files can switch between JPG and RAW.
- **Make a look from a picture:** any image becomes a look with its tones and colours.
- **Look packs:** over 1,100 looks from the G'MIC project's collection, downloaded per pack on request, kept compressed, described and searchable offline.
- **Many photos at once:** Edit in the selection bar and on a shoot's page: Auto edit each, paste the copied edit, apply a preset, save copies of all edited shots (rendered off-screen one by one), clear edits.
- **Auto edit learns your style** from the photos you edit (on the phone).
- The editor previews from a screen-sized copy and renders the full size only when saving, so it opens faster and uses less memory.

## 5.0

- **Editor:** light (exposure, contrast, highlights, shadows, whites, blacks), colour (temperature, tint, vibrance, saturation), effects (clarity, sharpening, vignette, grain), crop with aspect ratios, straighten, rotate and mirror. Runs on the phone's GPU with a live preview; saving renders at full size.
- **Tips for each photo:** what stands out (clipped highlights, dark shadows, a colour cast, flat light, a tilted horizon) and the change that fixes it, one tap each, or all at once.
- **Auto edit, Auto straighten, Auto look.** Results are ordinary slider values you can keep adjusting.
- **Non-destructive:** the edit is kept as numbers for the shot and comes back next time. Undo, Revert, hold to compare. Save copy writes a new JPG to Pictures/AlphaLink/Edited with the original's date, camera and place.
- **Looks:** 35 of AlphaLink's own, in 12 categories, each with a measured description and what it suits; search by words; the ones that suit the photo come first; strength slider. Import `.cube` and HaldCLUT files.
- **Presets:** six built in, save your own, copy and paste edits between photos.
- **Start screen:** AlphaLink opens on the tap screen and connects quietly in the background; Library in its header goes to the gallery.
- **New camera setup:** the first time a camera connects, name it and choose format, folders, auto-get, delete-after and location on one page.
- **Gallery:** pinch to change columns, long-press and drag to select a range, fast scroller with month labels, Pick and Select all in the selection bar, swipe down to close a photo, an Edited filter. The viewer's actions moved to the bottom.
- Titles say the camera's name without "Your".

## 4.1

- **Every menu is a page now,** in AlphaLink's look: More, Cameras, each camera, Filter, Sort, a shoot, camera Wi-Fi. Questions (delete, forget, updates) come up as cards from the bottom instead of system dialogs.
- **Settings are grouped into topics** (Getting shots, Gallery, Location, Cameras and connection, Battery, Updates, Google Photos, Feedback, About), each on its own page, with the current choice shown on the list.
- Format, folders, sort and columns are picked from pages that explain each option.
- A camera's page shows its model, app version, Wi-Fi, shot count and clock difference, and you rename it right there.
- About page with the open-source work AlphaLink builds on.

## 4.0

- **Library:** the gallery works without the camera, from what the phone remembers of each card.
- **Several cameras,** each with a name you choose, its own history and folder. Disconnect or forget a camera from the phone.
- **Shoots:** shots group by time gap, under headings you can name. Tap a heading to select the shoot.
- **Filters** by type, pick, rotation, burst, place and camera.
- **Pick and reject** in the viewer; get only the picks, delete the rejects from the camera.
- **Location:** each shot gets the phone's position from when it was taken, written into the JPG. Open it in Maps. Shared copies leave it out. "Record location" covers shots taken without the app open.
- **Folders:** by camera and day (new default), by type as before, or one folder.
- **S Pen:** hover preview, select with the pen button, drag to select many.
- **Updates** from GitHub releases, for the phone app and, over Wi-Fi, the camera app (when the camera allows installs).
- **Camera:** deletes go through its image database first; closes itself after 10 idle minutes (3 under 20%), dims while sending; reports its id, clock and version.
- **Low camera battery:** under 20% one file at a time and nothing loaded ahead; under 10% the transfer pauses after the current file.
- **Battery saver** setting on the phone.

## 3.2

- Portraits show upright everywhere, from the orientation the camera records.
- **Rotate** in the viewer, remembered per shot. It also updates the saved JPG's orientation tag and DNG exports.

## 3.1

- **Share** any shot, choosing JPG or RAW. Files that aren't on the phone yet are fetched first.
- **Save as DNG** from the viewer.
- **Burst stacks** in the gallery.
- Card space and camera battery (when reported) in the connection line.
- RAW view uses the camera's real white balance.

## 3.0

- Delete shots on the camera from the phone, and an option to delete each file once it's safely saved.
- Background transfer, built but switched off for now.

## 2.x

- Fast transfer protocol over UDP with loss recovery and a checksum, two files at once.
- Thumbnails and previews load several times faster: big reads on the camera, and the JPG's own 1920×1080 preview.
- The viewer: zoom to 100×, full-resolution JPEG, RAW developed on the phone, prefetching.
- RAW view fixed for 16:9 shots and the kit lens's distortion correction.
- Sorting, settings for every extra, Google Photos backup shortcut.

## 1.x

- First versions: NFC tap to connect, the contact-sheet gallery, JPG and RAW import.
