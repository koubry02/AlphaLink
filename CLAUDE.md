# AlphaLink: notes for working on this repo

Two apps that move photos from a Sony α5100 to an Android phone over Wi-Fi.
`camera-app/` runs on the camera (PMCA, Android 2.3 / API 10). `phone-app/` is the phone app (Android 12+, targets 37).
The phone app uses Sony's package name `com.sony.playmemories.mobile` so the camera's NFC tag opens it.

## Build (no Gradle)
- `camera-app/build.sh`: javac (API 10 jar in `camera-app/tools/android-10.jar`, not committed) → dx → aapt → zipalign → debug signature.
- `phone-app/build.sh`: javac against an API 30+ android.jar (`RES_JAR`) → dx → aapt → zipalign → apksigner. Shaders are GLSL ES 3.00 strings in `EditEngine.java`; check them with glslangValidator.
- `phone-app/native/build.sh` (NDK) builds `libalphalink_raw.so` (LibRaw + `alphalink_raw.cpp`, for phone DNGs) into `phone-app/libs/lib/<abi>/`; rerun only when that code or the LibRaw version changes.
- Signing: the phone app must always be signed with the same key, or installs and in-app updates fail. Set `KEYSTORE`, `KS_PASS`, `KS_ALIAS`.
- Desktop tests: `tests/run.sh`.

## Constraints
- Camera: Android 2.3, Dalvik, 4× Cortex-A5 without NEON, ~200 MB RAM. Compile against API 10 so newer calls fail at build time.
- The card is reached through FUSE and every call is slow: read in large blocks (BlockReader, CachedFile).
- Sony firmware APIs are reached through reflection or compile-only stubs (`camera-app/stubs`).
- APIs newer than the compile jar are reached through reflection.

## Design rules
See TODO.md. In short: everything inside AlphaLink, extras are Settings switches (`Store.OPTIONS`), camera always battery-aware, phone Battery saver setting, offline, originals never changed, plain-language labels, black-and-yellow look (a light theme is a Settings choice and everything follows it; colours live in `Ui`, the viewer and editor palette with its canvas and frosted controls in `Ui.D`). The editor is photo-first, like Google Photos, Snapseed and Lightroom: the tool bar always shows (tap a tool again to put its controls away), there is no title bar, and a tool's controls stay small: section tabs, a strip of chips that slides sideways, one ruler for the chosen setting. One thing yellow at a time; on/off options are a light pill. What to do next is a hint over the photo, not text in the deck.

## Releases
- Build both apps locally (signed with the maintainer's keys), copy the APKs, `SHA256SUMS.txt` and `RELEASE_NOTES.md` into `release/`, set `release/VERSION`, push to `main`.
- `.github/workflows/release.yml` then checks the checksums and publishes release `vX.Y` ("AlphaLink X.Y") with the APKs. It skips a version that's already published.
- The phone app checks `releases/latest` of this repo for updates and can push the camera APK to the camera over Wi-Fi.
- Bump `versionCode`/`versionName` in both manifests for every release.

## Repo hygiene
- The repo is public: no personal names, addresses, network names, passwords or photo file names from real cards.
- Commits are authored by the repo owner. No tool or assistant attribution in commits or release notes; the README's "Made with AI" section is the one place AI help is acknowledged.
