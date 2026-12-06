package org.json;
import java.util.*;
public class JSONObject { final Map<String,Object> m = new LinkedHashMap<String,Object>();
  public JSONObject put(String k, Object v) throws JSONException { m.put(k, v); return this; }
  public JSONObject put(String k, long v) throws JSONException { m.put(k, v); return this; }
  public JSONObject put(String k, int v) throws JSONException { m.put(k, v); return this; }
  public JSONObject put(String k, boolean v) throws JSONException { m.put(k, v); return this; }
  public boolean getBoolean(String k) throws JSONException { Object v = m.get(k); if (v instanceof Boolean) return (Boolean) v; throw new JSONException(k); }
  static String q(Object o) { if (o instanceof String) return "\"" + ((String)o).replace("\\","\\\\").replace("\"","\\\"") + "\""; return String.valueOf(o); }
  public String toString() { StringBuilder sb = new StringBuilder("{"); boolean f=true; for (Map.Entry<String,Object> e : m.entrySet()) { if(!f)sb.append(','); f=false; sb.append(q(e.getKey())).append(':').append(q(e.getValue())); } return sb.append('}').toString(); } }
