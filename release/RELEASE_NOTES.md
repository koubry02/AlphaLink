# AlphaLink 5.44

Install the phone app; the camera app only changes its version number.

- **Fixed: the faces and eyes model never finished downloading** ("The download was incomplete"). Its file has a few bytes in front of the packed models, which Android's unpacker refuses; AlphaLink now unpacks it itself. Closed-eye checks work from now on: tap Download in Settings > Downloads, or just check shots again.
- 5.42 and 5.43 had the wrong version number in the phone app; this one is right.
