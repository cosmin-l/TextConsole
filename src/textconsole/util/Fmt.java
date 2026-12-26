package textconsole.util;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Formatting helpers, mostly mirroring the way JConsole prints values. */
public final class Fmt {
    private Fmt() {}

    public static String kbytes(long bytes) {
        if (bytes < 0) return "n/a";
        return String.format(Locale.ROOT, "%,d kbytes", (bytes + 1023) / 1024);
    }

    /** Compact human readable size, e.g. "12.3 Mb". */
    public static String bytes(double bytes) {
        if (bytes < 0 || Double.isNaN(bytes)) return "n/a";
        String[] units = {"b", "Kb", "Mb", "Gb", "Tb"};
        int u = 0;
        while (bytes >= 1024 && u < units.length - 1) { bytes /= 1024; u++; }
        if (u == 0) return String.format(Locale.ROOT, "%.0f %s", bytes, units[u]);
        return String.format(Locale.ROOT, bytes >= 100 ? "%.0f %s" : "%.1f %s", bytes, units[u]);
    }

    public static String count(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    public static String number(double n) {
        if (Math.abs(n) >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", n / 1_000_000);
        if (Math.abs(n) >= 10_000) return String.format(Locale.ROOT, "%.1fk", n / 1000);
        if (n == Math.rint(n)) return String.format(Locale.ROOT, "%,d", (long) n);
        return String.format(Locale.ROOT, "%.2f", n);
    }

    public static String percent(double p) {
        if (p < 0 || Double.isNaN(p)) return "n/a";
        return String.format(Locale.ROOT, "%.1f%%", p);
    }

    public static String seconds(long millis) {
        return String.format(Locale.ROOT, "%,.3f seconds", millis / 1000.0);
    }

    /** JConsole-style duration: "2 days 3 hours 12 minutes". */
    public static String duration(long millis) {
        if (millis < 0) return "n/a";
        long secs = millis / 1000;
        long days = secs / 86400; secs %= 86400;
        long hours = secs / 3600; secs %= 3600;
        long mins = secs / 60; secs %= 60;
        StringBuilder sb = new StringBuilder();
        if (days > 0) sb.append(days).append(days == 1 ? " day " : " days ");
        if (hours > 0) sb.append(hours).append(hours == 1 ? " hour " : " hours ");
        if (mins > 0) sb.append(mins).append(mins == 1 ? " minute " : " minutes ");
        if (days == 0 && hours == 0) sb.append(secs).append(secs == 1 ? " second" : " seconds");
        return sb.toString().trim();
    }

    public static String nanosAsSeconds(long nanos) {
        if (nanos < 0) return "n/a";
        return String.format(Locale.ROOT, "%,.3f seconds", nanos / 1e9);
    }

    public static String time(long epochMillis) {
        return new SimpleDateFormat("HH:mm:ss").format(new Date(epochMillis));
    }

    public static String shortTime(long epochMillis, long rangeMillis) {
        String p = rangeMillis > 86_400_000L ? "MM-dd HH:mm" : rangeMillis > 600_000L ? "HH:mm" : "HH:mm:ss";
        return new SimpleDateFormat(p).format(new Date(epochMillis));
    }

    public static String dateTime(long epochMillis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(epochMillis));
    }

    public static String pad(String s, int width) {
        if (s.length() >= width) return s;
        return s + " ".repeat(width - s.length());
    }

    public static String trunc(String s, int width) {
        if (s == null) return "";
        if (width <= 0) return "";
        if (s.length() <= width) return s;
        if (width <= 3) return s.substring(0, width);
        return s.substring(0, width - 3) + "...";
    }

    /** Returns the root cause message of an exception, for error dialogs. */
    public static String error(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        String msg = c.getMessage();
        String outer = t.getMessage();
        StringBuilder sb = new StringBuilder();
        sb.append(c.getClass().getSimpleName());
        if (msg != null) sb.append(": ").append(msg);
        if (c != t && outer != null && !outer.equals(msg)) sb.append("\n(").append(outer).append(')');
        return sb.toString();
    }
}
