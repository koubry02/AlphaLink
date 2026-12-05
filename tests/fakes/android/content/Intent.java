package android.content;
/** Desktop stand-in: just enough for the updater. */
public class Intent {
    public static final String ACTION_VIEW = "android.intent.action.VIEW";
    private final String action;
    private android.net.Uri data;
    private String type;
    private ComponentName component;
    public Intent(String action) { this.action = action; }
    public Intent setDataAndType(android.net.Uri data, String type) { this.data = data; this.type = type; return this; }
    public Intent setClassName(String pkg, String cls) { component = new ComponentName(pkg, cls); return this; }
    public ComponentName getComponent() { return component; }
    public int getIntExtra(String name, int def) { return def; }
    public String toString() { return action + " " + data + " " + type; }
}
