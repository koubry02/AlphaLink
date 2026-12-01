package org.json;
import java.util.*;
public class JSONArray { final List<Object> l = new ArrayList<Object>();
  public JSONArray() {}
  public JSONArray(Collection<?> c) { l.addAll(c); }
  public JSONArray put(Object o) { l.add(o); return this; }
  public String toString() { StringBuilder sb = new StringBuilder("["); for (int i=0;i<l.size();i++){ if(i>0)sb.append(','); sb.append(JSONObject.q(l.get(i))); } return sb.append(']').toString(); } }
