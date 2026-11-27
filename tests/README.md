# Desktop tests

These run the camera app's server and the fast transfer protocol on your computer, against a
fake memory card. No camera or phone needed.

```sh
./run.sh
```

Needs a JDK (8 or newer), Python 3 and Pillow (`pip install pillow`). The first run makes a test
card in `tests/card/` with `mkcard.py`.

What it checks:

- **HTTP API:** thumbnails and previews, lossless downloads, resuming with Range, compression only
  when it helps, blocked paths, the shot list and long poll.
- **Fast transfer:** every file arrives bit for bit with 0, 2, 10 and 25% of packets dropped, and two
  transfers share a 3 MB/s link with 10% loss.

`fakes/` holds minimal stand-ins for the few Android classes the camera code uses.
