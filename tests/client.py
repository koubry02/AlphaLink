import urllib.request, zlib, hashlib, io, json, time, threading
from PIL import Image
B = "http://127.0.0.1:8080"
def get(p, headers={}):
    r = urllib.request.urlopen(urllib.request.Request(B + p, headers=headers), timeout=40)
    return r.status, dict(r.headers), r.read()
ok = lambda c, m: print(("PASS " if c else "FAIL ") + m)
card = "card/DCIM/100MSDCF/"
sha = lambda b: hashlib.sha256(b).hexdigest()

s, h, b = get("/thumb/100MSDCF/DSC00001"); im = Image.open(io.BytesIO(b)); ok(im.size == (160, 120), f"ARW thumb is embedded 160x120 ({im.size})")
s, h, b = get("/preview/100MSDCF/DSC00001"); im = Image.open(io.BytesIO(b)); ok(im.size == (1616, 1080), f"ARW preview is embedded 1616x1080 ({im.size})")
s, h, b = get("/preview/100MSDCF/DSC00003"); ok(Image.open(io.BytesIO(b)).size == (1616, 1080), "RAW-only shot has preview")

for name in ["DSC00001.JPG", "DSC00001.ARW", "DSC00002.JPG"]:
    orig = open(card + name, "rb").read()
    t = time.time(); s, h, b = get("/file/100MSDCF/" + name, {"Accept-Encoding": "deflate"}); dt = time.time() - t
    enc = h.get("Content-Encoding", "identity")
    data = zlib.decompress(b) if enc == "deflate" else b
    ok(sha(data) == sha(orig), f"{name}: lossless round trip, encoding={enc}, wire {len(b)/1e6:.1f} MB for {len(orig)/1e6:.1f} MB, {dt:.2f}s")

orig = open(card + "DSC00001.ARW", "rb").read()
s, h, b1 = get("/file/100MSDCF/DSC00001.ARW", {"Range": "bytes=0-"})
cut = 7_000_001
s, h, b2 = get("/file/100MSDCF/DSC00001.ARW", {"Range": f"bytes={cut}-", "Accept-Encoding": "identity"})
ok(s == 206 and h.get("Content-Range") == f"bytes {cut}-{len(orig)-1}/{len(orig)}", f"Range resume answers 206 {h.get('Content-Range')}")
ok(sha(orig[:cut] + b2) == sha(orig), "resumed download reassembles identically")

for bad in ["/file/100MSDCF/..%2F..%2Fetc.JPG", "/file/../DSC00001.JPG", "/thumb/100MSDCF/../x", "/file/100MSDCF/DSC00009.JPG"]:
    try:
        get(bad); ok(False, "blocked " + bad)
    except urllib.error.HTTPError as e:
        ok(e.code in (400, 404), f"blocked {bad} -> {e.code}")

s, h, b = get("/api/photos"); photos = json.loads(b)["photos"]
ok(len(photos) == 3 and photos[0]["base"] == "DSC00003", f"whole card listed after one read, newest first = {photos[0]['base']}")
t0 = time.time(); s, h, b = get("/api/wait?gen=0"); ok(json.loads(b)["gen"] != 0 and time.time() - t0 < 2, "long poll answers at once when the list already changed")
s, h, b = get("/api/info"); info = json.loads(b); ok(info["app"] == "AlphaLink" and "cardFree" in info, f"info reports card space ({info.get('cardFree', 0) / 1e9:.1f} GB free)")
