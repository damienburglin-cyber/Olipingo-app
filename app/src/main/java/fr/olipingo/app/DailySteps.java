package fr.olipingo.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.Calendar;
import java.util.Map;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/* The day's steps (0.2.5): no service, no notification. Olipingo reads the step counter chip for a
   second, now and then, and StepLog keeps the difference hour by hour:
   - when the app opens or comes back (MainActivity.onResume), and when the page asks (bridge "pas");
   - about every hour, only while the phone is awake anyway (inexact, non-waking alarm: no battery cost);
   - once a little before midnight (the one alarm that wakes the phone), so each day's total is right;
   - after the phone restarts, after an app update, and when the phone shuts down;
   - while a walk runs, at each counter event of the pedometer service.
   On by default when the "physical activity" permission is already granted; the page can turn it off
   (bridge "pas" off), which also forgets the steps kept on the phone. */
public class DailySteps extends BroadcastReceiver {
    static final String TICK = "fr.olipingo.app.PAS_TICK", NIGHT = "fr.olipingo.app.PAS_NIGHT";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("pas", Context.MODE_PRIVATE); }

    static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 29 || c.checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") == PackageManager.PERMISSION_GRANTED;
    }

    static boolean sensor(Context c) {
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        return sm != null && sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null;
    }

    static boolean on(Context c) { return prefs(c).getBoolean("on", true) && allowed(c) && sensor(c); }

    /* ---------- Storage ---------- */

    static synchronized StepLog load(Context c) {
        StepLog s = new StepLog(TimeZone.getDefault());
        try {
            JSONObject o = new JSONObject(prefs(c).getString("log", "{}"));
            s.lastT = o.optLong("t", -1); s.lastV = o.optDouble("v", -1); s.boot = o.optLong("b", -1); s.since = o.optLong("s", -1);
            JSONObject d = o.optJSONObject("d");
            if (d != null) for (java.util.Iterator<String> it = d.keys(); it.hasNext(); ) {
                String k = it.next(); JSONArray h = d.optJSONArray(k); if (h == null) continue;
                int[] a = new int[24]; for (int i = 0; i < 24 && i < h.length(); i++) a[i] = h.optInt(i); s.days.put(k, a);
            }
        } catch (Exception ignored) { }
        return s;
    }

    static synchronized void save(Context c, StepLog s) {
        try {
            JSONObject d = new JSONObject();
            for (Map.Entry<String, int[]> e : s.days.entrySet()) { JSONArray h = new JSONArray(); for (int x : e.getValue()) h.put(x); d.put(e.getKey(), h); }
            JSONObject o = new JSONObject().put("t", s.lastT).put("v", s.lastV).put("b", s.boot).put("s", s.since).put("d", d);
            prefs(c).edit().putString("log", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    static long bootAt() { return System.currentTimeMillis() - SystemClock.elapsedRealtime(); }

    /* One counter value read now (from a walk or a short read). */
    static synchronized void record(Context c, double v, long at) {
        if (!prefs(c).getBoolean("on", true)) return;
        StepLog s = load(c); s.record(at, v, bootAt()); save(c, s);
    }

    /* For the bridge: {on, sensor, activity, since, last, now, jours: {"2026-11-30": {t, h: [24]}}} */
    static JSONObject status(Context c) throws org.json.JSONException {
        StepLog s = load(c);
        JSONObject j = new JSONObject();
        for (Map.Entry<String, int[]> e : s.days.entrySet()) {
            JSONArray h = new JSONArray(); int t = 0; for (int x : e.getValue()) { h.put(x); t += x; }
            j.put(e.getKey(), new JSONObject().put("t", t).put("h", h));
        }
        return new JSONObject().put("on", on(c)).put("sensor", sensor(c)).put("activity", allowed(c))
            .put("since", s.since).put("last", s.lastT).put("now", System.currentTimeMillis()).put("jours", j);
    }

    static void turnOff(Context c) {
        prefs(c).edit().putBoolean("on", false).remove("log").apply();
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) { am.cancel(pi(c, TICK)); am.cancel(pi(c, NIGHT)); }
    }

    static void turnOn(Context c) { prefs(c).edit().putBoolean("on", true).apply(); schedule(c); }

    /* ---------- Reading the counter for a second ---------- */

    /* Registers to the counter, keeps the highest value seen for one second after the first event (a batch
       of older values may come first), records it, and calls done. Gives up after 5 s (no event: the
       phone may only report on the next step; nothing is lost, the next reading counts them). */
    static void readNow(Context c, Runnable done) {
        final Context app = c.getApplicationContext();
        SensorManager sm = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        Sensor s = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        if (!on(app) || s == null) { if (done != null) done.run(); return; }
        final Handler h = new Handler(Looper.getMainLooper());
        final double[] best = { -1 };
        final boolean[] over = { false };
        final SensorEventListener[] l = new SensorEventListener[1];
        final Runnable finish = () -> {
            if (over[0]) return; over[0] = true;
            sm.unregisterListener(l[0]);
            if (best[0] >= 0) record(app, best[0], System.currentTimeMillis());
            if (done != null) done.run();
        };
        l[0] = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent e) {
                if (best[0] < 0) h.postDelayed(finish, 1000);
                best[0] = Math.max(best[0], e.values[0]);
            }
            @Override public void onAccuracyChanged(Sensor x, int a) { }
        };
        sm.registerListener(l[0], s, SensorManager.SENSOR_DELAY_NORMAL, 0, h);
        h.postDelayed(finish, 5000);
    }

    /* ---------- Alarms ---------- */

    private static PendingIntent pi(Context c, String action) {
        Intent i = new Intent(c, DailySteps.class).setAction(action);
        return PendingIntent.getBroadcast(c, action.equals(TICK) ? 21 : 22, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void schedule(Context c) {
        if (!on(c)) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        /* about every hour, only when the phone is awake for something else */
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_HOUR, AlarmManager.INTERVAL_HOUR, pi(c, TICK));
        /* once between 23:50 and 23:58, waking the phone */
        Calendar n = Calendar.getInstance(); n.set(Calendar.HOUR_OF_DAY, 23); n.set(Calendar.MINUTE, 50); n.set(Calendar.SECOND, 0); n.set(Calendar.MILLISECOND, 0);
        if (n.getTimeInMillis() <= System.currentTimeMillis()) n.add(Calendar.DAY_OF_MONTH, 1);
        am.setWindow(AlarmManager.RTC_WAKEUP, n.getTimeInMillis(), 8 * 60 * 1000L, pi(c, NIGHT));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (a == null || !on(c)) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a) || NIGHT.equals(a)) schedule(c);
        final PendingResult r = goAsync();
        readNow(c, r::finish);
    }
}
