# AlphaLink 5.67

- **Phone DNGs are now edited as real RAWs.** A DNG added from the phone (Pixel, iPhone ProRAW, Samsung Expert RAW, Xiaomi, OnePlus and others) is developed from its sensor data with [LibRaw](https://www.libraw.org), the standard open RAW library: full highlight range, the phone's white balance and colour, and its own exposure. "HDR from RAW" works on them like on the camera's RAWs.
- The lens shading phones store in their DNGs is applied, as Lightroom does, so corners are no longer dark and tinted. The file's default crop is used too.
- Very large DNGs (50 MP and up) are developed at a quarter of the pixels so the phone has the memory. A DNG LibRaw can't read is still editable from the phone's own rendering, and the editor says so.
- Honest labels: a picture added from the phone shows its real kind everywhere (DNG, HEIC, PNG…) in the library, the viewer, the editor badge and when sharing. Before, everything from the phone said JPG. The "RAW only" filter includes phone DNGs.
- The editor names the format a copy is saved in: with "Save edits as HEIC" on, it says HEIC, and says that HDR copies are saved as JPG (the format that carries HDR).
- Deleting pictures that came from the phone explains that the files themselves are deleted.
- The app is about 1 MB larger (the RAW library for 64- and 32-bit phones).
