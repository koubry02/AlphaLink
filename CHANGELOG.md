# Changelog

Camera and phone versions move together. Install both from the same release.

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
