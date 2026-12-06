# AlphaLink 5.21

Install both: the phone app and the camera app changed.

- **Fixed: the camera app could freeze on a blank screen** (even the power switch did nothing) when opened while Send as you shoot was still running. Ending Send as you shoot now happens out of the way, takes at most a few seconds, and the screen says "Ending Send as you shoot" meanwhile.
- **The camera finds the phone more surely:** it now knows the phone's address from the network it joined and says hello to it directly, instead of only calling out to everyone. Phone hotspots often drop those calls.
- **The camera's screen says whether the phone answered** before it goes back to shooting: "Phone found", or where it looked and that the phone didn't answer (then it waits 10 s so you can read it).
- **The phone's status says where it searched** when it can't find the camera.
