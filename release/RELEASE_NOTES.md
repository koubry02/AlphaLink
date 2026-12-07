# AlphaLink 5.49

Fixes from a review of the whole app:
- Queued shots are only fetched from the camera they came from; size mismatches are refused.
- Delete after saving waits until the saved copy is checked; direction and location no longer overwrite each other.
- Stop always clears waiting files; reconnecting after the camera drops no longer sticks on "Joining".
- The camera shows a file as sent only when the phone confirmed it, and clears "Sending" when a send breaks off.
- Safer library saves, no leftover gallery entries after a failed save, clearer Get and Stop camera messages.

Install both APKs: the phone app first, then the camera app over USB from the phone (Settings > Camera on USB), or with a computer.
