# AlphaLink 5.40

Install both: the camera app is the one that now catches its errors.

- **The camera app no longer goes down on an error.** Any error inside AlphaLink on the camera is now caught: the screen says "AlphaLink hit a problem and kept going" (Trash still exits), the transfer servers keep answering, and the Send as you shoot part on the camera keeps running or stops cleanly. If an error hits before the screen is up, AlphaLink closes quietly instead of leaving Android's "has stopped" box, which can't be closed on the camera.
- **Switching the camera off is never held up by AlphaLink:** saying bye to the phone now takes under a second, all phones at once.
- **See what went wrong:** errors the camera caught are kept in a small log. The camera's details page on the phone shows the last one; tap it to read or copy the log.
- **Fixed: the face model didn't download while connected to the camera.** The download went through the camera's Wi-Fi, which has no internet. It now uses mobile data or a Wi-Fi with internet, like updates do, and says so when there's none. Shots checked before the model arrived get their eyes checked later by themselves.
