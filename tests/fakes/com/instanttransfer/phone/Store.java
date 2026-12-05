package com.instanttransfer.phone;

/** Desktop stand-in for the phone app's settings store: strings in a map. */
public class Store {
    private final java.util.Map<String, String> m = new java.util.HashMap<String, String>();
    public String str(String k) { return m.get(k); }
    public void setStr(String k, String v) { if (v == null) m.remove(k); else m.put(k, v); }
}
