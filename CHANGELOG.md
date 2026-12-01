# Changelog

Camera and phone versions move together. Install both from the same release.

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
