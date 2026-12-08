<p align="center">
  <img src="docs/images/banner.png" alt="AlphaLink: photos from a Sony a5100 to an Android phone" width="100%">
</p>

AlphaLink moves photos from a Sony α5100 to an Android phone over Wi-Fi. You don't need Sony's app, an account or a cable.

Tap the phone on the camera's N mark. AlphaLink opens on both, and the memory card shows up on the phone as a grid of thumbnails. Pick what you want (JPG, RAW or both) and it lands in the phone's gallery. The phone app can also edit the photos.

There are two apps: one runs on the camera, the other on the phone.

<p align="center">
  <img src="docs/images/screens.png" alt="Four phone screens: the card as a grid of thumbnails, six shots selected, one photo opened full screen, and a transfer sheet getting six shots" width="100%">
  <br><sub>Design mockups.</sub>
</p>

## AlphaLink or Imaging Edge Mobile?

Imaging Edge Mobile is Sony's own app. On the α5100 it's limited by what the camera's built-in Send to Smartphone can do.

| | AlphaLink | Imaging Edge Mobile |
| --- | --- | --- |
| RAW files | Yes, and they can be edited on the phone | No, JPG only |
| Browse the card from the phone | Yes, with filters, picks and burst stacks | Yes, thumbnails by date |
| Get only what's new | One tap | Pick by hand or by date |
| Location on photos | Added from the phone as shots arrive | No (the α5100 has no Bluetooth for it) |
| Library with the camera off | Yes | No |
| Over a USB cable | Yes | No |
| Photo editor | Yes, RAW and AI tools included | No |
| Remote shooting from the phone | No | Yes |
| Videos | No | MP4 only |
| iPhone | No, Android only | Yes |
| Installing | Needs a one-time sideload on the camera | Built in, nothing to install on the camera |

AlphaLink takes Imaging Edge Mobile's package name so the camera's NFC tag opens it, which means the two can't be installed side by side.

## What you need

- **Camera:** Sony α5100. Other Sony cameras that run PlayMemories Camera Apps might work, but none have been tried.
- **Phone:** Android 12 or newer, with NFC.
- **Once, to install the camera app:** a USB cable from the phone to the camera (USB-C to Micro-USB), or a computer.

## Install

Get both APKs from the [Releases](../../releases) page.

### Phone

1. If Sony's Imaging Edge Mobile is installed, uninstall it. The camera's NFC tag opens Sony's app by its package name, so AlphaLink uses that same name, and Android can't have two apps with one name.
2. Install `AlphaLink-phone.apk`.
3. Open AlphaLink and allow Nearby devices, local network access and notifications.

### Camera

Sony closed its app store, but the camera's installer still accepts apps over USB.

**From the phone:** plug the camera into the phone and turn the camera on. When Android offers AlphaLink, accept, then tap **Install or update AlphaLink**. Leave the cable in until the phone says it's done.

**From a computer:** install [PMCA-RE RELOADED](https://github.com/masterflai/pmca-re-reloaded), connect the camera by USB, open **Apps → Install app** and pick `AlphaLink-camera.apk`.

Then, on the camera, go to **Menu → Wireless → One-touch(NFC)** and choose **AlphaLink**. From then on, tapping the N mark starts it.

After this first install, new versions reach the camera over Wi-Fi from the phone.

## Using it

1. With the camera on, hold the middle of the phone's back against the N mark. AlphaLink opens on both.
2. The first time, Android asks to join the camera's Wi-Fi. Say yes.
3. The card appears. Tap **Get** for everything new, or long-press to pick shots.
4. Press the camera's Trash button to close AlphaLink on the camera.

If AlphaLink is already open on the camera, the N mark won't respond. Just open the app on the phone and it connects. If NFC fails, tap **Enter Wi-Fi details** and type what the camera's screen shows.

<p align="center">
  <img src="docs/images/connect.png" alt="The phone asking to be tapped on the camera, then joining the camera's Wi-Fi" width="50%">
</p>

The phone only uses the camera's Wi-Fi for AlphaLink and keeps mobile data for everything else. Nothing goes over the internet.

## Things to know before a trip

- **The camera can't shoot while AlphaLink is open on it.** Sony's system runs one app at a time. Shoot first, then transfer.
- **Speed:** about 2–3 MB/s, so roughly 10 seconds per RAW and 2–3 seconds per JPG. A USB cable is usually faster.
- **Battery:** the camera app closes itself after 10 idle minutes and slows down when the battery is low. On the phone, Settings → Battery saver holds back heavy work until you're charging.
- **Offline:** everything works without internet: transfers, editing, and the AI tools once their models are downloaded. Download the models at home (Settings → Downloads) before you leave.
- **Location:** the a5100 has no GPS, so the phone adds its own location to each shot as it arrives. Shared copies leave the location out unless you change that in Settings.
- **Space on the card:** Settings can delete each shot from the camera once the phone has checked its copy. It only deletes files you actually got.
- **Send as you shoot:** in Settings → Getting shots, the camera can join the phone's hotspot and send each shot while you keep shooting. The camera only sees 2.4 GHz WPA2 networks.

## What the phone app does

**Getting photos**
- Browses the whole card without downloading the photos, using the small previews inside each file.
- Saves to `Pictures/AlphaLink`, one folder per camera and day, where Google Photos and Samsung Gallery find them.
- Checks every file byte for byte, resumes interrupted transfers and moves two files at once.
- Works over a USB cable too, with the camera's USB set to MTP.
- Remembers every card it has seen, so you can browse your library with the camera at home.

**Sorting**
- Groups shots by shoot (a new one after a two-hour break), and you can name each shoot.
- Stacks bursts into one tile.
- Marks picks and rejects.
- Flags blurry shots and closed eyes, on the phone, offline.
- Filters by type, pick, place, camera or edit.
- Zooms to 100% to check focus, RAW-only shots included.

**Editing**

Edits never change the original. Each save is a new copy in `Pictures/AlphaLink/Edited`, as JPG or HEIC.
- The usual tools: light, curve, colour, HSL mix, colour grading, sharpening, noise reduction, dehaze, crop and straighten.
- RAW files are edited from their full range, so highlights the JPG clipped can be recovered.
- DNGs from the phone's own camera are developed the same way.
- HDR is a per-photo switch, off by default:
  - From a RAW, it keeps the real highlight detail.
  - From a JPG, it only makes the bright parts glow, and the editor says so.
- Layers (up to eight), each with its own adjustments:
  - Find layers splits the photo for you: people, sky, plants, water, buildings and so on.
  - You can also brush, use gradients, or tap the subject.
- AI tools, all running on the phone:
  - Erase people, wires or dust.
  - Lens blur from a depth map, and fog.
  - Crop suggestions.
  - Make a copy twice as large.
- Auto edit, which learns from how you edit.
- Looks: 35 built in and more than 1,100 in downloadable packs. You can also import `.cube` and HaldCLUT files.
- Edits can be pasted onto many photos and saved in one go.

**Sharing**
- Shares JPG, RAW or the edited copy.
- WhatsApp, Instagram and the like get a copy at the size they keep.
- Turns a Sony RAW into a DNG for Lightroom or Snapseed.

**Updates:** the app checks this repo's releases once a day and can pass the new camera app to the camera over Wi-Fi.

Every extra can be turned off in Settings.

[docs/how-it-works.md](docs/how-it-works.md) explains the transfer protocol, the RAW handling and the camera's quirks.

## Building

The apps are built with command-line tools, without Gradle. On Debian or Ubuntu:

```sh
sudo apt install openjdk-8-jdk-headless dalvik-exchange aapt zipalign apksigner android-sdk-platform-23
```

You also need two `android.jar` files from [Sable/android-platforms](https://github.com/Sable/android-platforms):
- API 10 for the camera, at `camera-app/tools/android-10.jar` or set with `API10_JAR`.
- API 30 or newer for the phone, set with `RES_JAR`.

```sh
./camera-app/build.sh    # camera-app/build/AlphaLink-camera.apk
./phone-app/build.sh     # phone-app/build/AlphaLink-phone.apk
./tests/run.sh           # desktop tests, no camera needed
```

The phone app is signed with a debug key made on the first build. To use your own, set `KEYSTORE`, `KS_PASS` and `KS_ALIAS`.

The RAW library for phone DNGs is prebuilt in `phone-app/libs/lib/`. To rebuild it, run `phone-app/native/build.sh`, which needs the Android NDK.

```
camera-app/   the camera app (Android 2.3)
phone-app/    the phone app (Android 12+)
tests/        desktop tests for the camera side and the transfer protocol
docs/         how it works, and the images above
```

## Thanks

- ma1co's [OpenMemories](https://github.com/ma1co), [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) and [OpenMemories App Store](https://github.com/ma1co/OpenMemories-AppStore): they opened Sony cameras to custom apps. The phone's USB installer is a port of Sony-PMCA-RE's method (MIT).
- [PMCA-RE RELOADED](https://github.com/masterflai/pmca-re-reloaded), the computer installer that works today.
- [LibRaw](https://www.libraw.org) (CDDL 1.0, see `phone-app/libs/LICENSE-libraw`) develops phone DNGs. Dave Coffin's dcraw documented Sony's RAW format.
- Models:
  - Google MediaPipe (subject, faces, hair, skin and clothes, Apache 2.0)
  - DeepLab trained on ADE20K (sky and scene, Apache 2.0)
  - Depth Anything V2 small (MIT)
  - LaMa (Apache 2.0)
  - Real-ESRGAN and QuickSRNet (BSD 3-Clause)
  - They run with LiteRT.

## Made with AI

Much of AlphaLink's code was written with Claude, Anthropic's AI assistant. The idea, the design decisions and the testing on the camera and phone are mine.

## License

[MIT](LICENSE).

AlphaLink is an independent project, not made or endorsed by Sony. Sony, α, Alpha and PlayMemories are trademarks of Sony Group Corporation. Installing apps on the camera uses community tools and is at your own risk.
