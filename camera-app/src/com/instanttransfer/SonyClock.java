package com.instanttransfer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Calendar;
import java.util.TimeZone;

/**
 * The camera's own clock (the one written into photos), through Sony's TimeUtil. Android's
 * System.currentTimeMillis is not that clock. TimeUtil gives the time in UTC plus the camera's
 * time zone and summer-time offsets. Setting it goes through whichever setter the firmware has,
 * found by reflection; when there's none, the phone says how to set it on the camera.
 */
final class SonyClock {
    private static final String UTIL = "com.sony.scalar.sysutil.TimeUtil";
    private static final String CAL = "com.sony.scalar.sysutil.PlainCalendar";
    private static final String TZ = "com.sony.scalar.sysutil.PlainTimeZone";

    private SonyClock() {}

    /** The camera's clock as UTC milliseconds, or -1. */
    static long utc() {
        try {
            Object cal = Class.forName(UTIL).getMethod("getCurrentCalendar").invoke(null);
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(i(cal, "year"), i(cal, "month") - 1, i(cal, "day"), i(cal, "hour"), i(cal, "minute"), i(cal, "second"));
            return c.getTimeInMillis();
        } catch (Throwable t) {
            return -1;
        }
    }

    /** The camera's offset from UTC in minutes (time zone plus summer time), or Integer.MIN_VALUE. */
    static int offsetMinutes() {
        try {
            Object tz = Class.forName(UTIL).getMethod("getCurrentTimeZone").invoke(null);
            return i(tz, "gmtDiff") + i(tz, "summerTimeDiff");
        } catch (Throwable t) {
            return Integer.MIN_VALUE;
        }
    }

    /** What /api/info says about the clock. */
    static void describe(JSONObject o) {
        try {
            long u = utc();
            if (u > 0) o.put("clock", u);
            int off = offsetMinutes();
            if (off != Integer.MIN_VALUE) o.put("clockTz", off);
            o.put("clockSet", setter() != null);
        } catch (Throwable ignored) {}
    }

    /** TimeUtil's methods, for when setting fails: shows what this firmware offers. */
    static JSONArray methods() {
        JSONArray a = new JSONArray();
        try {
            for (Method m : Class.forName(UTIL).getMethods()) {
                if (m.getDeclaringClass() == Object.class) continue;
                StringBuilder b = new StringBuilder(m.getName()).append('(');
                Class<?>[] ps = m.getParameterTypes();
                for (int k = 0; k < ps.length; k++) b.append(k > 0 ? "," : "").append(ps[k].getSimpleName());
                a.put(b.append(')').toString());
            }
        } catch (Throwable t) {
            a.put("no TimeUtil: " + t);
        }
        return a;
    }

    /** A static TimeUtil method that takes a PlainCalendar and sets the clock with it, or null. */
    private static Method setter() {
        try {
            Class<?> cal = Class.forName(CAL);
            Method best = null;
            for (Method m : Class.forName(UTIL).getMethods()) {
                if (!Modifier.isStatic(m.getModifiers())) continue;
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length != 1 || ps[0] != cal) continue;
                String n = m.getName().toLowerCase();
                if (!n.startsWith("set")) continue;
                if (n.contains("current") || best == null) best = m;
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method tzSetter() {
        try {
            Class<?> tz = Class.forName(TZ);
            for (Method m : Class.forName(UTIL).getMethods()) {
                Class<?>[] ps = m.getParameterTypes();
                if (Modifier.isStatic(m.getModifiers()) && ps.length == 1 && ps[0] == tz && m.getName().toLowerCase().startsWith("set")) return m;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Sets the camera's clock to utcMs. tzMinutes (the phone's offset from UTC, summer time
     * included) also sets the camera's time zone when it differs and the firmware can.
     * Returns what happened, for the phone.
     */
    static JSONObject set(long utcMs, int tzMinutes) {
        JSONObject r = new JSONObject();
        try {
            Method m = setter();
            if (m == null) {
                r.put("ok", false);
                r.put("why", "This camera's firmware has no way for apps to set the clock");
                r.put("methods", methods());
                return r;
            }
            if (tzMinutes != Integer.MIN_VALUE && offsetMinutes() != tzMinutes) {
                Method t = tzSetter();
                if (t != null) try {
                    Object tz = Class.forName(UTIL).getMethod("getCurrentTimeZone").invoke(null);
                    // keep the camera's summer-time setting; move its zone so the total matches the phone
                    setInt(tz, "gmtDiff", tzMinutes - i(tz, "summerTimeDiff"));
                    t.invoke(null, tz);
                } catch (Throwable e) {
                    r.put("tzWhy", String.valueOf(e.getCause() != null ? e.getCause() : e));
                }
            }
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.setTimeInMillis(utcMs + 500); // the call takes a moment; round to the nearest second
            Object cal = newCalendar();
            setInt(cal, "year", c.get(Calendar.YEAR));
            setInt(cal, "month", c.get(Calendar.MONTH) + 1);
            setInt(cal, "day", c.get(Calendar.DAY_OF_MONTH));
            setInt(cal, "hour", c.get(Calendar.HOUR_OF_DAY));
            setInt(cal, "minute", c.get(Calendar.MINUTE));
            setInt(cal, "second", c.get(Calendar.SECOND));
            Object res = m.invoke(null, cal);
            long now = utc();
            r.put("ok", now > 0 && Math.abs(now - utcMs) < 120000);
            r.put("via", m.getName());
            if (res != null) r.put("result", String.valueOf(res));
            r.put("clock", now);
            r.put("clockTz", offsetMinutes());
            if (!r.getBoolean("ok")) r.put("methods", methods());
        } catch (Throwable t) {
            try {
                r.put("ok", false);
                r.put("why", String.valueOf(t.getCause() != null ? t.getCause() : t));
                r.put("methods", methods());
            } catch (Exception ignored) {}
        }
        return r;
    }

    private static Object newCalendar() throws Exception {
        Class<?> cal = Class.forName(CAL);
        try {
            return cal.newInstance();
        } catch (Throwable e) { // no empty constructor: start from the current one
            Object cur = Class.forName(UTIL).getMethod("getCurrentCalendar").invoke(null);
            for (Constructor<?> k : cal.getConstructors()) {
                Class<?>[] ps = k.getParameterTypes();
                if (ps.length == 1 && ps[0] == cal) return k.newInstance(cur);
            }
            return cur;
        }
    }

    private static int i(Object o, String f) throws Exception {
        Field x = o.getClass().getField(f);
        return x.getInt(o);
    }

    private static void setInt(Object o, String f, int v) throws Exception {
        Field x = o.getClass().getField(f);
        x.setAccessible(true);
        x.setInt(o, v);
    }
}
