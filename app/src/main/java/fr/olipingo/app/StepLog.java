package fr.olipingo.app;

import java.util.Calendar;
import java.util.Iterator;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;

/* The day's steps (0.2.5), without the pedometer running. Pure Java, so it is tested on its own
   (tools/steplog-test/StepLogTest.java).

   The phone's step counter is a chip that counts on its own since the phone started. Olipingo reads it
   now and then (app opened, about every hour while the phone is awake, a little before midnight, while a
   walk runs) and keeps only the difference between two readings, spread evenly over the hours between
   them. So a day's total is right as long as a reading falls near midnight; the hours are an estimate
   when two readings are far apart.

   Kept per day ("2026-11-30"): 24 hourly counts. Nothing counted before the first reading ("since"). */
public final class StepLog {
    static final int KEEP_DAYS = 14;
    static final double MAX_PER_MIN = 250;      /* more than this on average between two readings: a glitch, dropped */

    long lastT = -1;        /* time of the last reading (ms) */
    double lastV = -1;      /* counter value at that reading */
    long boot = -1;         /* when the phone started, as seen at the last reading (ms) */
    long since = -1;        /* first reading ever: nothing is known before it */
    final TreeMap<String, int[]> days = new TreeMap<>();
    private final TimeZone tz;

    StepLog(TimeZone tz) { this.tz = tz; }

    /* A counter reading "v" at time "t", the phone having started at "bootAt". Returns the steps added. */
    int record(long t, double v, long bootAt) {
        if (v < 0) return 0;
        if (lastT < 0) { lastT = t; lastV = v; boot = bootAt; since = t; return 0; }
        if (t <= lastT) return 0;               /* same or older reading (clock set back): ignored */
        boolean rebooted = Math.abs(bootAt - boot) >= 60000L || v < lastV;
        double d = rebooted ? v : v - lastV;    /* after a restart the counter starts again from 0 */
        long from = rebooted ? Math.max(lastT, bootAt) : lastT;
        if (from >= t) from = lastT;
        int added = 0;
        if (d > 0 && d <= MAX_PER_MIN * Math.max(1, (t - from) / 60000.0)) added = spread((int) Math.round(d), from, t);
        lastT = t; lastV = v; boot = bootAt;
        prune(t);
        return added;
    }

    /* Spreads n steps evenly over [a, b], hour by hour, with the rounding kept exact. */
    private int spread(int n, long a, long b) {
        if (n <= 0) return 0;
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(a);
        c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        double span = b - a; int given = 0; long done = 0;
        while (c.getTimeInMillis() < b) {
            long h0 = Math.max(a, c.getTimeInMillis());
            String key = key(c); int hour = c.get(Calendar.HOUR_OF_DAY);
            c.add(Calendar.HOUR_OF_DAY, 1);
            long h1 = Math.min(b, c.getTimeInMillis());
            done += h1 - h0;
            int upTo = (int) Math.round(n * (done / span)), part = upTo - given;
            if (part > 0) { days.computeIfAbsent(key, k -> new int[24])[hour] += part; given = upTo; }
        }
        return given;
    }

    String key(Calendar c) {
        return String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    String keyOf(long t) { Calendar c = Calendar.getInstance(tz); c.setTimeInMillis(t); return key(c); }

    int total(String day) { int[] h = days.get(day); int s = 0; if (h != null) for (int x : h) s += x; return s; }

    private void prune(long now) {
        Calendar c = Calendar.getInstance(tz); c.setTimeInMillis(now); c.add(Calendar.DAY_OF_MONTH, -KEEP_DAYS);
        String oldest = key(c);
        for (Iterator<Map.Entry<String, int[]>> it = days.entrySet().iterator(); it.hasNext(); ) if (it.next().getKey().compareTo(oldest) < 0) it.remove();
    }
}
