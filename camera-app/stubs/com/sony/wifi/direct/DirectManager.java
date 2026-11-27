// Compile-only stub. The real class lives in the camera firmware.
// Constant values from ma1co/OpenMemories-Framework stubs (javac inlines them).
package com.sony.wifi.direct;

public class DirectManager {
    public static final String WIFI_DIRECT_SERVICE = "wifi-direct";
    public static final String DIRECT_STATE_CHANGED_ACTION = "com.sony.wifi.direct.DIRECT_STATE_CHANGED_ACTION";
    public static final String GROUP_CREATE_SUCCESS_ACTION = "com.sony.wifi.direct.GROUP_CREATE_SUCCESS_ACTION";
    public static final String GROUP_CREATE_FAILURE_ACTION = "com.sony.wifi.direct.GROUP_CREATE_FAILURE_ACTION";
    public static final String STA_CONNECTED_ACTION = "com.sony.wifi.direct.STA_CONNECTED_ACTION";
    public static final String STA_DISCONNECTED_ACTION = "com.sony.wifi.direct.STA_DISCONNECTED_ACTION";
    public static final String EXTRA_DIRECT_STATE = "direct_state";
    public static final String EXTRA_DIRECT_CONFIG = "direct_config";
    public static final String EXTRA_STA_ADDR = "sta_addr";
    public static final int DIRECT_STATE_UNKNOWN = -1;
    public static final int DIRECT_STATE_ENABLED = 4;

    public boolean setDirectEnabled(boolean enabled) { throw new RuntimeException("stub"); }
    public java.util.List getConfigurations() { throw new RuntimeException("stub"); }
    public boolean startGo(int networkId) { throw new RuntimeException("stub"); }
    public boolean isDirectEnabled() { throw new RuntimeException("stub"); }
    public DirectConfiguration getCurrentConfiguration() { throw new RuntimeException("stub"); }
    public boolean removeGroup() { throw new RuntimeException("stub"); }
}
