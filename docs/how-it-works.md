# How AlphaLink works

This page is for the curious: what each app does, why it's built the way it is, and the small protocols that connect them. You don't need any of it to use AlphaLink.

## The two apps

| | Camera app | Phone app |
| --- | --- | --- |
| Runs on | Sony α5100, Android 2.3 inside the camera | Android 12+ |
| Job | Turns on the camera's Wi-Fi, lists the card, serves previews and files | Connects, shows the card, saves what you pick |
| Talks over | Wi-Fi Direct: the camera is the access point at `192.168.122.1` | That network, joined only for AlphaLink |

## The camera is a small, old computer

Inside the α5100 is a full Linux system with an Android 2.3 layer for apps. AlphaLink measured it:

- **4 small cores** (ARM Cortex-A5) and **200 MB of RAM**.
- **Android 2.3 (API level 10).** The camera app is compiled against that exact version, so anything newer fails at build time instead of rebooting the camera.
- **A slow path to the memory card.** Apps reach the card through a translation layer (FUSE) where every read call is expensive. Reading a file in 4 KB pieces gives about 3 MB/s. AlphaLink reads in 16 to 256 KB blocks and remembers what it has parsed.
- **One app at a time.** While AlphaLink is open the camera can't shoot, and when you leave, the camera closes it.

## Connecting with one tap

On the camera, **Menu → Wireless → One-touch(NFC)** picks which camera app a touch starts. Set it to AlphaLink and the tap starts the camera side too.

The α5100's N mark is an NFC tag. Sony wrote two things on it:

1. The camera's Wi-Fi name and password, in a Sony-specific record.
2. An instruction for Android to open Sony's app, identified by its internal package name.

AlphaLink's phone app uses that same package name, so Android opens AlphaLink instead. It reads the Wi-Fi details from the tag and asks Android for that network with a `WifiNetworkSpecifier`. That is a private, app-only connection: the phone keeps mobile data for everything else, and Android only asks for permission the first time.

## Browsing without downloading photos

Every shot already carries small JPEGs inside it:

- **ARW (RAW):** a 160×120 thumbnail and a 1920×1080 preview.
- **JPG:** a 160×120 thumbnail in its EXIF data and a 1920×1080 preview after the main image (Multi-Picture Format).

The grid uses the thumbnails; opening a photo uses the preview, about 0.4 to 0.9 MB instead of 5 to 25 MB. The camera parses each file's header once, in a background pass right after launch, newest shots first.

The camera stores those previews in landscape, even for portrait shots. The camera app reads the orientation the camera recorded and sends it along (`X-Orientation`), and the phone turns the image upright.

## The camera's HTTP API

Port 8080, HTTP/1.1 with keep-alive.

| Request | Answer |
| --- | --- |
| `GET /api/info` | Model, card space, battery (when the camera reports it), list generation |
| `GET /api/photos` | Every shot, newest first, with file sizes |
| `GET /api/wait?gen=N` | Waits up to 25 s for the list to change from generation `N` |
| `GET /thumb/FOLDER/BASE` | The 160×120 thumbnail |
| `GET /preview/FOLDER/BASE` | The 1920×1080 preview |
| `GET /file/FOLDER/NAME.JPG` or `.ARW` | The original file. Supports `Range` for resuming, and compresses on the fly only when that saves time |
| `GET /api/delete?file=FOLDER/NAME.EXT` | Deletes one listed file. Nothing outside the card's photo folders |

## The fast transfer protocol

Plain HTTP over the camera's Wi-Fi works, but a single lost packet makes TCP slow right down. AlphaLink has its own protocol on UDP port 8081, called ALX:

- The phone asks for a file. The camera answers with its size, then sends it in 1,400-byte pieces at a paced rate.
- Every 40 ms the phone reports which pieces it has and which are missing. The camera resends only the missing ones.
- When the link gets lossy, the camera adds a parity piece for every 8 or 16 pieces, so the phone can rebuild a lost piece without waiting for a resend.
- The sending rate follows what actually arrives (in the spirit of BBR), so random radio loss doesn't make it back off the way TCP does.
- At the end, the camera sends a CRC32 of the whole file and the phone checks it. A failed fast transfer falls back to HTTP.

The desktop tests in [`tests/`](../tests) run it against simulated loss and a capped link. On a link capped at 3 MB/s with 25% of packets dropped at random, it still delivers about 2 MB/s, bit for bit.

## RAW on the phone

The α5100 records Sony's compressed RAW: blocks of 16 pixels stored as a maximum, a minimum and 7-bit steps, then passed through a tone curve. AlphaLink decodes it in plain Java and gets exactly the same numbers as LibRaw.

To show a RAW, AlphaLink takes colour and tone from the camera's own preview and adds the fine detail only the RAW has. Two things had to line up for that to work:

- **Aspect ratio.** In 16:9 mode the sensor still records 3:2; the preview shows only the middle band.
- **Lens correction.** The camera straightens the kit lens's barrel distortion in its preview but not in the RAW. AlphaLink measures that difference on each photo by matching patches across the frame, fits a radial model, and samples the preview where each RAW pixel really is.

Sony encrypts the as-shot white balance inside the ARW. AlphaLink decrypts it the same way dcraw does.

## DNG

**Save as DNG** writes the sensor values exactly as decoded, untouched, plus:

- the α5100's colour matrix (the one Adobe, dcraw and LibRaw use),
- the camera's as-shot white balance,
- the crop the camera used (3:2 or 16:9) and the orientation, including any turn you gave it in AlphaLink,
- the shot's EXIF: date, exposure, ISO, focal length, lens.

ExifTool validates the result, and LibRaw reads back pixel data identical to the ARW's.

## Bursts

Three or more shots in a row become one stack when their file numbers are consecutive, they're in the same folder, and they're at most 2 seconds apart. (The camera's file times step in 2-second increments.)

## Background mode (experimental, off)

The code can keep a small server running on the camera after AlphaLink exits, so shots reach the phone while you keep shooting. On the camera it runs as its own process started through `app_process`, launched by a tiny C program in [`camera-app/native`](../camera-app/native). It needs the camera and phone on a shared network, such as the phone's hotspot, so it is switched off for now.
