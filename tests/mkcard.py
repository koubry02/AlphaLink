import io, os, struct, sys
from PIL import Image
d = sys.argv[1]
os.makedirs(d, exist_ok=True)
def jpeg(w, h, seed):
    im = Image.effect_noise((w, h), 60 + seed).convert("RGB")
    b = io.BytesIO(); im.save(b, "JPEG", quality=90); return b.getvalue()
def arw(path, raw_bytes):
    preview, thumb = jpeg(1616, 1080, 1), jpeg(160, 120, 2)
    # layout: header(8) | IFD0 | IFD1 | preview | thumb | raw data
    ifd0_off = 8
    ifd_size = 2 + 2*12 + 4
    ifd1_off = ifd0_off + ifd_size
    prev_off = ifd1_off + ifd_size
    th_off = prev_off + len(preview)
    def ifd(off, ln, nxt):
        return struct.pack("<H", 2) + struct.pack("<HHII", 0x0201, 4, 1, off) + struct.pack("<HHII", 0x0202, 4, 1, ln) + struct.pack("<I", nxt)
    with open(path, "wb") as f:
        f.write(b"II*\x00" + struct.pack("<I", ifd0_off))
        f.write(ifd(prev_off, len(preview), ifd1_off))
        f.write(ifd(th_off, len(thumb), 0))
        f.write(preview); f.write(thumb); f.write(raw_bytes)
open(os.path.join(d, "DSC00001.JPG"), "wb").write(jpeg(3000, 2000, 3))
arw(os.path.join(d, "DSC00001.ARW"), os.urandom(20 * 1024 * 1024))
open(os.path.join(d, "DSC00002.JPG"), "wb").write(b"\xff\xd8" + b"compressible " * 400000)
arw(os.path.join(d, "DSC00003.ARW"), os.urandom(3 * 1024 * 1024))
for n in sorted(os.listdir(d)): print(n, os.path.getsize(os.path.join(d, n)))
