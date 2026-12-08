<p align="center">
  <img src="docs/images/banner.png" alt="AlphaLink: photos from a Sony a5100 to an Android phone" width="100%">
</p>

AlphaLink gets photos off a Sony α5100 and onto an Android phone without cables, accounts or Sony's app. Tap the phone on the camera's N mark: AlphaLink opens on both, and the whole memory card appears on the phone as a contact sheet. Pick the shots you want, in JPG, RAW or both, and they land in your phone's gallery.

It is two small apps that work as a pair: one runs on the camera, one on the phone.

<p align="center">
  <img src="docs/images/screens.png" alt="Four phone screens: the card as a grid of thumbnails, six shots selected, one photo opened full screen, and a transfer sheet getting six shots" width="100%">
  <br><sub>Screens from the design mockups the app is built on.</sub>
</p>

## What it does

- **One tap does everything.** Touching the N mark starts AlphaLink on the camera and on the phone, and tells the phone which Wi-Fi to join. No pairing, no passwords to type.
- **The whole card at a glance.** Thumbnails load from the previews already inside each file, so browsing doesn't download full photos. Filter to what isn't on the phone yet, sort by date, name or size.
- **JPG, RAW or both.** Saved under `Pictures/AlphaLink`, in a folder per camera and day (or by type, or all in one folder), where Samsung Gallery and Google Photos can find them.
- **Your library, even with the camera at home.** The phone remembers every card it has seen: browse it offline, with shots still on the camera shown dimmed.
- **Shoots, filters and picks.** Shots group into shoots by time, which you can name. Mark picks and rejects, get only the picks, delete the rejects from the camera, and filter by type, pick, place or camera.
- **Where each shot was taken.** The a5100 has no GPS, so the phone adds its own location to each shot at import, and removes it from copies you share.
- **A photo editor built in.** Light, tone curve, colour, colour mix (HSL), colour grading, detail (sharpening and noise reduction), effects (dehaze too), HDR as a per-photo choice that's off until you turn it on (HDR from RAW keeps the RAW's real highlight detail; HDR glow on a JPG only brightens its lights, and says so), with intensity seen in HDR right in the editor on an HDR screen, layers, crop and straighten, with a live preview on the phone's GPU. The photo takes most of the screen: the tools sit in one row, each with a slim strip of settings and a ruler, and a drag across the photo changes the chosen setting. RAW files are edited from their full range, so highlights the JPG clipped come back. Edits never touch the original: Save copy writes a new JPG to `Pictures/AlphaLink/Edited`.
- **Tips and one-tap fixes.** The editor reads each photo and suggests the few changes that would help most. Auto edit learns from how you edit, Auto straighten levels horizons, Auto look picks a look that suits the photo.
- **Layers.** Up to eight, each with its own light (HDR glow included), colour (hue, vibrance, black & white), clarity, dehaze, sharpening, blur, noise reduction and skin smoothing, plus opacity. Find layers splits the photo for you: each person, the background, the sky, plants, water, buildings, mountains, road and ground. Or add one: subject (tap it), brush (with S Pen pressure), linear and radial gradients, people's face, skin, eyes, hair and clothes, and near or far. Tap to add takes in a part the first pick missed (a shirt, a bag) and Tap to remove takes one out; the brush paints in or out, can follow the photo's edges, and stays the same size on screen at any zoom. Layers can be renamed, duplicated, merged, hidden or inverted, and Erase what it covers removes a layer's part from the photo. Found parts come from on-device models, downloaded once, and their edges are refined against the full photo.
- **AI in the editor, all on the phone.** Lens blur from a depth map (tap to focus), fog that fills the distance, Erase (paint over a person, a wire or dust and it's filled in), crop suggestions, Match my style (Auto, then the way you edit photos like it, look and finish included), and Larger: saved twice the size, or a crop back to full size, by Qualcomm's QuickSRNet (fast) or Real-ESRGAN (cleanest). The models run gently on the processor, one at a time and at low priority, so the phone stays smooth; Settings can put them on the graphics chip. Larger works in the background: the copy is saved at once and replaced by the larger one when it's done, with a notification, and tagged "AI 2×" in the edits.
- **Looks.** 35 of AlphaLink's own and over 1,100 more in downloadable packs, each described in plain words and searchable. Make a look from any picture, or import `.cube` and HaldCLUT files.
- **Many photos at once.** Auto edit a selection or a whole shoot, paste an edit or a preset onto them, and save all the copies in one go.
- **A gallery that works like the big ones.** Pinch to change the thumbnail size, long-press and drag to select a range, a fast scroller with the month, photos that follow your finger: swipe to the next, pull down to close, up for details. The + at the top starts a collection or adds photos from the phone.
- **The phone's own RAWs too.** DNGs added from the phone (Pixel, iPhone ProRAW, Samsung, Xiaomi, OnePlus…) are developed from their sensor data with LibRaw, with the phone's lens shading applied, and edited with the full range like the camera's RAWs.
- **Several cameras.** Each one is remembered with its own name, history and folder.
- **S Pen.** Hover over a thumbnail for a bigger preview. Hold the pen button to select with a tap, or drag across the sheet to select many.
- **Updates itself.** The phone app updates from this project's releases, and sends the new camera app to the camera over Wi-Fi, where the camera's own installer puts it in.
- **Fast and exact.** Its own Wi-Fi transfer protocol recovers lost packets without starting over and checks every file bit for bit. Two files move at once, and interrupted transfers resume.
- **Check focus before you keep a shot.** Zoom up to 100×, at full resolution. RAW files are developed on the phone, so even RAW-only shots can be inspected.
- **Burst stacks.** Shots fired in a row collapse into one stack. Tap it and swipe through to pick the keeper.
- **Share straight to WhatsApp or anywhere else.** Choose JPG or RAW. If the file isn't on the phone yet, AlphaLink fetches it first.
- **Save as DNG.** Turns a Sony RAW into a DNG for Lightroom or Snapseed, with the sensor data unchanged, the camera's white balance, crop and shooting details.
- **Portraits the right way up,** automatically, plus a Rotate button that's remembered.
- **Tidy the card from the phone.** Delete shots on the camera, or have AlphaLink delete each shot once its copy on the phone is checked and saved. Deletes go through the camera's own image database where it allows that, so playback stays in step.
- **Easy on the camera's battery.** AlphaLink on the camera closes after 10 idle minutes, dims its screen while sending, and slows down when the battery runs low.
- **Every extra is a switch** in Settings, so you can turn off what you don't need.

## How it works

<p align="center">
  <img src="docs/images/how-it-works.png" alt="The camera shares its card over its own Wi-Fi. A tap on the N mark starts both apps and tells the phone the Wi-Fi name; the phone then gets previews and the files you pick." width="90%">
</p>

The tap starts the camera app, which turns on the camera's own Wi-Fi and shares the memory card. The phone app reads the Wi-Fi details from the camera's NFC tag, joins that network just for AlphaLink (your phone keeps mobile data for everything else), and talks to the camera directly. Nothing goes through the internet.

Curious about the details? [docs/how-it-works.md](docs/how-it-works.md) covers the transfer protocol, the RAW and DNG handling, and the camera's quirks.

## What you need

| | |
| --- | --- |
| **Camera** | Sony α5100 (ILCE-5100). Other Sony cameras that run PlayMemories Camera Apps may work, but haven't been tried. |
| **Phone** | Android 12 or newer, with NFC. Developed on a Galaxy S25 Ultra running Android 17. |
| **Cable** | A USB cable from the phone to the camera (USB-C to Micro-USB, or an OTG adapter), once, to install the camera app. Or a computer with Windows, macOS or Linux. |

## Install

Download both APKs from the [Releases](../../releases) page.

### On the camera

Sony closed its app store, but the camera's own installer still takes apps over USB.

**With the phone (no computer):** install the phone app first (below), then plug the camera into the phone with a USB cable and turn the camera on. Android offers to open AlphaLink; accept, then tap **Install or update AlphaLink** on the Camera on USB page (also in Settings). The camera switches its USB to app install mode and shows the installer's progress. Keep the cable in until the phone says it's done. Then do step 3 below.

**With a computer:**

1. Install [PMCA-RE RELOADED](https://github.com/masterflai/pmca-re-reloaded) on your computer.
2. Connect the camera by USB. In PMCA-RE RELOADED, open **Apps**, choose **Install app** and pick `AlphaLink-camera.apk`. On Windows the tool may ask you to install a USB driver first; follow its prompt.
3. On the camera, open **Menu → Wireless → One-touch(NFC)** and choose **AlphaLink**. From now on, touching the N mark starts AlphaLink on the camera by itself. (You can also open it from **Menu → Application → Application List**.)

### On the phone

1. **If Sony's Imaging Edge Mobile is installed, uninstall it.** The camera's NFC tag asks Android to open Sony's app by its internal name, so AlphaLink uses that same name to be the app that opens. Android can't have two apps with one name.
2. Install `AlphaLink-phone.apk`. Android will ask you to allow installs from your browser or file manager.
3. Open AlphaLink once and allow **Nearby devices**, **local network access** and **notifications**. Android needs the first two to reach the camera.

## Use it

1. With the camera on, hold the middle of the phone's back against the camera's **N mark**. AlphaLink opens on the camera and on the phone.
   The N mark only answers while no camera app is open. If AlphaLink is already running on the camera, just open AlphaLink on the phone: it connects by itself.
2. The first time, Android asks to connect to the camera's Wi-Fi. Accept.
3. That's it: the card appears on the phone.
4. Browse, then tap **Get** for everything new, or long-press to pick shots.
5. Press the camera's **Trash** button to leave AlphaLink when you're done.

The camera's screen shows its Wi-Fi name and password while AlphaLink is open.

<p align="center">
  <img src="docs/images/connect.png" alt="The phone asking to be tapped on the camera, then joining the camera's Wi-Fi" width="50%">
</p>

If NFC doesn't work, tap **Enter Wi-Fi details** on the phone and type what the camera shows.

### Settings worth knowing

| Setting | What it does |
| --- | --- |
| Format chip (JPG / RAW / RAW+JPG) | What **Get** saves for each shot |
| Get new shots when you connect | Fetches everything newer than your last import, as soon as the phone connects |
| Fast transfer | AlphaLink's own Wi-Fi protocol. Off: plain HTTP |
| Delete from the camera after saving | Removes only files the phone has checked and saved |
| Group bursts | Stacks shots fired in a row |
| Back up with Google Photos | Opens Photos' backup folder settings for `Pictures/AlphaLink` |
| Theme (Gallery) | Match the phone, dark (black and yellow) or light. The photo viewer and editor follow it; the viewer goes black when you tap away its bars |

## Good to know

- **Speed** depends on the camera's Wi-Fi, which is 2.4 GHz 802.11n with one antenna. Expect roughly 2 to 3 MB/s in practice: about 10 seconds for a RAW and 2 to 3 seconds for a JPG.
- **The camera can't shoot while AlphaLink is open on it.** Sony's camera runs one app at a time. Shoot, then open AlphaLink.
- **The phone app replaces Imaging Edge Mobile,** for the reason under [Install](#on-the-phone).
- **DNG files are about 48 MB** each for now, because they're stored uncompressed.
- **Camera updates over Wi-Fi** work from 5.5 on: the phone sends the new camera app, and the camera's own installer puts it in, the way OpenMemories App Store does. The camera shows the installer's screen while it works. Versions 5.3 and 5.4 couldn't update this way, so install 5.5 on the camera once with the computer; later versions then arrive over Wi-Fi.
- **Camera on USB:** plug the camera into the phone with the camera's USB Connection set to MTP and the library uses the cable instead of Wi-Fi: the card is read, small pictures and previews come over the cable, and **Get**, RAW editing and deleting from the camera all work as on Wi-Fi, usually faster. Wi-Fi (and Send as you shoot) stays off until you unplug. The Camera on USB page (Settings) shows the battery, free space and lens firmware, frees up the card (only files the phone has), turns the camera off, and installs or updates AlphaLink on the camera in any USB mode. The phone powers the camera through the cable.
- **Send as you shoot** (Settings > Getting shots): the phone hands the camera its own hotspot, or your home Wi-Fi, and each new shot arrives while you keep shooting. The camera only sees 2.4 GHz WPA2 networks.

## Build it yourself

The apps are built with plain command-line tools, no Gradle and no Android Studio. On Debian or Ubuntu:

```sh
sudo apt install openjdk-8-jdk-headless dalvik-exchange aapt zipalign apksigner android-sdk-platform-23
```

You also need two platform jars from [Sable/android-platforms](https://github.com/Sable/android-platforms):

- `android-10/android.jar` for the camera (it runs Android 2.3). Put it at `camera-app/tools/android-10.jar` or set `API10_JAR`.
- `android-30/android.jar` (or newer) for the phone's resources. Set `RES_JAR` to it.

Then:

```sh
./camera-app/build.sh    # camera-app/build/AlphaLink-camera.apk
./phone-app/build.sh     # phone-app/build/AlphaLink-phone.apk
./tests/run.sh           # desktop tests: no camera needed
```

The phone app is signed with a local debug key made on first build. Set `KEYSTORE`, `KS_PASS` and `KS_ALIAS` to sign with your own.

### Project layout

```
camera-app/     the camera app (Android 2.3, Java 6)
  native/       a tiny launcher written in C, used by background mode
  stubs/        compile-only stand-ins for Sony's camera APIs
phone-app/      the phone app (Android 12+)
tests/          desktop tests for the camera side and the transfer protocol
docs/           how it works, and the images in this README
```

## Thanks

AlphaLink stands on the work of others:

- [OpenMemories](https://github.com/ma1co) and [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) by ma1co, who opened Sony cameras to custom apps.
- [OpenMemories App Store](https://github.com/ma1co/OpenMemories-AppStore) by ma1co, which showed how to hand an app to the camera's own installer. Camera updates over Wi-Fi use its app package format.
- Installing on the camera over USB from the phone is Sony-PMCA-RE's method (MIT licence), ported to Android, with its local test certificate.
- [PMCA-RE RELOADED](https://github.com/masterflai/pmca-re-reloaded), the installer that works today.
- Google's MediaPipe models (subject, faces, the multiclass selfie segmenter for hair, skin and clothes) and the TensorFlow Models DeepLab EdgeTPU model trained on ADE20K (sky and scene), Apache 2.0, run with LiteRT and its GPU delegate. The scene model is downloaded from NXP's mirror on Hugging Face.
- From Qualcomm AI Hub's phone-ready exports: Depth Anything V2 small (MIT), LaMa dilated (Apache 2.0), Real-ESRGAN x4plus (BSD 3-Clause) and QuickSRNet large (BSD 3-Clause).
- Dave Coffin's dcraw, for how Sony's compressed RAW and encrypted white balance are laid out. [LibRaw](https://www.libraw.org) was used to check AlphaLink's RAW decoding bit for bit.
- [LibRaw](https://www.libraw.org) (CDDL 1.0, see `phone-app/libs/LICENSE-libraw`) develops the DNGs added from the phone; AlphaLink adds the lens shading gain maps phone DNGs carry.

## License

[MIT](LICENSE).

AlphaLink is an independent project. It is not made, endorsed or supported by Sony. Sony, α, Alpha and PlayMemories are trademarks of Sony Group Corporation. Installing apps on a camera uses community tools and is at your own risk.
