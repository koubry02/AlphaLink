// Compile-only stub. The real class lives in the camera firmware.
// Signatures taken from ma1co/OpenMemories-Framework stubs.
package com.sony.scalar.hardware;

public class CameraEx {
    public static class OpenOptions {
        public OpenOptions() {}
    }

    public interface ShutterListener {
        int STATUS_OK = 0;
        void onShutter(int status, CameraEx camera);
    }

    public static CameraEx open(int id, OpenOptions options) { throw new RuntimeException("stub"); }
    public android.hardware.Camera getNormalCamera() { throw new RuntimeException("stub"); }
    public void cancelTakePicture() { throw new RuntimeException("stub"); }
    public void release() { throw new RuntimeException("stub"); }
    public void setShutterListener(ShutterListener l) { throw new RuntimeException("stub"); }
}
