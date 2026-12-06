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
            o.put("clockSet", setter2() != null || setter() != null);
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
    static JSONObject set(android.content.Context ctx, long utcMs, int tzMinutes) { return set(ctx, utcMs, tzMinutes, Integer.MIN_VALUE, Integer.MIN_VALUE); }

    /**
     * Sets the camera's clock to utcMs. rawMinutes / dstMinutes (the phone's zone and its summer
     * time now) also set the camera's zone; without them its zone stays and only the total moves.
     * Uses TimeUtil.setCurrentTime(PlainCalendar, PlainTimeZone) where the firmware has it (the
     * a5100 does), else a one-argument setter, else the system route.
     */
    static JSONObject set(android.content.Context ctx, long utcMs, int tzMinutes, int rawMinutes, int dstMinutes) {
        JSONObject r = new JSONObject();
        try {
            Method two = setter2();
            Method m = two == null ? setter() : null;
            if (two == null && m == null) return rootSet(ctx, utcMs, r);
            Object tz = Class.forName(UTIL).getMethod("getCurrentTimeZone").invoke(null);
            if (rawMinutes != Integer.MIN_VALUE) {
                setInt(tz, "gmtDiff", rawMinutes);
                setInt(tz, "summerTimeDiff", dstMinutes == Integer.MIN_VALUE ? 0 : dstMinutes);
            } else if (tzMinutes != Integer.MIN_VALUE) {
                setInt(tz, "gmtDiff", tzMinutes - i(tz, "summerTimeDiff")); // keep its summer time, match the total
            }
            int off = i(tz, "gmtDiff") + i(tz, "summerTimeDiff");
            Object res;
            if (two != null) {
                // TimeUtil reads back in UTC; it's set the same way. If the camera then reads local
                // time instead, set it again with local fields.
                Object target = Modifier.isStatic(two.getModifiers()) ? null : Class.forName(UTIL).newInstance();
                res = two.invoke(target, calendar(utcMs + 500), tz);
                long now = utc();
                if (now > 0 && Math.abs(now - utcMs) > 120000 && Math.abs((now - utcMs) + off * 60000L) < 120000) {
                    res = two.invoke(target, calendar(utcMs + off * 60000L + 500), tz);
                    r.put("local", true);
                }
                r.put("via", two.getName() + "(calendar, zone)");
            } else {
                Method t = tzSetter();
                if (t != null) try { t.invoke(null, tz); } catch (Throwable e) { r.put("tzWhy", String.valueOf(e.getCause() != null ? e.getCause() : e)); }
                res = m.invoke(null, calendar(utcMs + 500));
                r.put("via", m.getName());
            }
            long now = utc();
            r.put("ok", now > 0 && Math.abs(now - utcMs) < 120000);
            if (res != null) r.put("result", String.valueOf(res));
            r.put("clock", now);
            r.put("clockTz", offsetMinutes());
            if (!r.getBoolean("ok")) {
                r.put("why", "The camera took the call but its clock reads " + now + " (wanted " + utcMs + ")");
                r.put("methods", methods());
            }
        } catch (Throwable t) {
            try {
                r.put("ok", false);
                r.put("why", String.valueOf(t.getCause() != null ? t.getCause() : t));
                r.put("methods", methods());
            } catch (Exception ignored) {}
        }
        return r;
    }

    /** A PlainCalendar holding utcMs's fields in UTC. */
    private static Object calendar(long utcMs) throws Exception {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.setTimeInMillis(utcMs);
        Object cal = newCalendar();
        setInt(cal, "year", c.get(Calendar.YEAR));
        setInt(cal, "month", c.get(Calendar.MONTH) + 1);
        setInt(cal, "day", c.get(Calendar.DAY_OF_MONTH));
        setInt(cal, "hour", c.get(Calendar.HOUR_OF_DAY));
        setInt(cal, "minute", c.get(Calendar.MINUTE));
        setInt(cal, "second", c.get(Calendar.SECOND));
        return cal;
    }

    /** TimeUtil.setCurrentTime(PlainCalendar, PlainTimeZone), or null. */
    private static Method setter2() {
        try {
            for (Method m : Class.forName(UTIL).getMethods()) { // matched by name: the classes may come from another loader
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length == 2 && ps[0].getSimpleName().equals("PlainCalendar") && ps[1].getSimpleName().equals("PlainTimeZone")
                        && m.getName().toLowerCase().startsWith("set")) return m;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * No setter for apps: sets the system clock and the hardware clock as the system, through the
     * same route as installing updates (busybox date and hwclock), then reads Sony's clock again.
     * Sony's clock may follow at once, or only after the camera restarts. What ran is returned in
     * "diag", so the phone can show it.
     */
    private static JSONObject rootSet(android.content.Context ctx, long utcMs, JSONObject r) throws Exception {
        r.put("methods", methods());
        if (ctx == null || !RootExec.available(ctx)) {
            r.put("ok", false);
            r.put("why", "This camera's firmware has no way for apps to set the clock, and the system route isn't available"
                    + (RootExec.lastError() != null ? " (" + RootExec.lastError() + ")" : ""));
            return r;
        }
        java.io.File out = new java.io.File(ctx.getFilesDir(), "clock.txt");
        out.delete();
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String when = f.format(new java.util.Date(utcMs + 1500)); // the bus takes a moment
        String path = out.getPath();
        String cmd = "(echo '# before'; date -u; cat /sys/class/rtc/rtc0/since_epoch; ls /dev/rtc* /dev/alarm;"
                + " echo '# set'; date -u -s '" + when + "'; echo date=$?; hwclock -u -w; echo hwclock=$?;"
                + " echo '# after'; date -u; cat /sys/class/rtc/rtc0/since_epoch) > " + path + " 2>&1; chmod 666 " + path;
        int rc = RootExec.run(ctx, cmd);
        String diag = null;
        for (int i = 0; i < 60 && rc >= 0; i++) {
            if (out.exists() && out.length() > 0 && read(out).contains("# after")) { Thread.sleep(300); diag = read(out); break; }
            Thread.sleep(100);
        }
        Thread.sleep(1000);
        long now = utc();
        boolean ok = now > 0 && Math.abs(now - utcMs) < 120000;
        r.put("ok", ok);
        r.put("via", "system date");
        r.put("clock", now);
        r.put("clockTz", offsetMinutes());
        if (diag != null) r.put("diag", diag.length() > 1500 ? diag.substring(0, 1500) : diag);
        if (!ok) r.put("why", rc < 0 ? "The system route refused the command (" + rc + ")"
                : diag == null ? "The system route didn't answer"
                : "The system clock was set, but the camera's own clock didn't follow yet. Switch the camera off and on, then connect: AlphaLink checks again");
        return r;
    }

    private static String read(java.io.File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                byte[] b = new byte[(int) Math.min(f.length(), 8192)];
                int n = in.read(b);
                return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return "";
        }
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
