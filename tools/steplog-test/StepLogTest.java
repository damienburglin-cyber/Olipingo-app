package fr.olipingo.app;

import java.util.Calendar;
import java.util.TimeZone;

/* Tests for StepLog, with the plain JDK (no Android needed):
   javac -d out app/src/main/java/fr/olipingo/app/StepLog.java tools/steplog-test/StepLogTest.java
   java -cp out fr.olipingo.app.StepLogTest */
public class StepLogTest {
    static final TimeZone TZ = TimeZone.getTimeZone("Europe/Paris");
    static int fails = 0;

    static long at(int d, int h, int m) { Calendar c = Calendar.getInstance(TZ); c.clear(); c.set(2026, Calendar.NOVEMBER, d, h, m, 0); return c.getTimeInMillis(); }
    static void eq(String what, long got, long want) { if (got != want) { fails++; System.out.println("FAIL " + what + ": " + got + " ≠ " + want); } else System.out.println("ok   " + what); }

    public static void main(String[] a) {
        long boot = at(20, 8, 0);
        { // first reading counts nothing; then the difference goes to the right hour
            StepLog s = new StepLog(TZ);
            eq("first reading adds nothing", s.record(at(30, 8, 0), 10000, boot), 0);
            eq("since is the first reading", s.since, at(30, 8, 0));
            s.record(at(30, 8, 40), 10800, boot);
            eq("800 steps in hour 8", s.days.get("2026-11-30")[8], 800);
            eq("day total", s.total("2026-11-30"), 800);
        }
        { // spread over hours, rounding exact
            StepLog s = new StepLog(TZ);
            s.record(at(30, 9, 30), 0, boot); s.record(at(30, 11, 30), 1001, boot);
            int[] h = s.days.get("2026-11-30");
            eq("hour 9 gets a quarter", h[9], 250); eq("hour 10 gets half", h[10], 501); eq("hour 11 gets a quarter", h[11], 250);
            eq("nothing lost to rounding", s.total("2026-11-30"), 1001);
        }
        { // across midnight
            StepLog s = new StepLog(TZ);
            s.record(at(29, 23, 0), 500, boot); s.record(at(30, 1, 0), 900, boot);
            eq("half before midnight", s.total("2026-11-29"), 200); eq("half after", s.total("2026-11-30"), 200);
        }
        { // reboot: counter back to a small value, steps since the boot only
            StepLog s = new StepLog(TZ);
            s.record(at(30, 8, 0), 9000, boot);
            long boot2 = at(30, 12, 0);
            eq("after reboot, the new count", s.record(at(30, 13, 0), 300, boot2), 300);
            eq("placed after the boot", s.days.get("2026-11-30")[12], 300);
        }
        { // reboot detected by the boot time even if the new count is higher than the old one
            StepLog s = new StepLog(TZ);
            s.record(at(30, 8, 0), 100, boot);
            eq("reboot seen from boot time", s.record(at(30, 14, 0), 2500, at(30, 12, 0)), 2500);
        }
        { // glitch: absurd jump dropped, older reading ignored
            StepLog s = new StepLog(TZ);
            s.record(at(30, 8, 0), 1000, boot);
            eq("glitch dropped", s.record(at(30, 8, 1), 90000, boot), 0);
            eq("older reading counts nothing", s.record(at(30, 7, 0), 95000, boot), 0);
            eq("next reading measured from the glitch value", s.record(at(30, 9, 0), 90500, boot), 500);
        }
        { // no steps, no day created; old days pruned
            StepLog s = new StepLog(TZ);
            s.record(at(1, 8, 0), 0, boot); s.record(at(1, 9, 0), 100, boot);
            s.record(at(1, 10, 0), 100, boot);
            eq("one day only", s.days.size(), 1);
            s.record(at(30, 9, 0), 200, boot);
            eq("day 1 pruned after 14 days", s.days.containsKey("2026-11-01") ? 1 : 0, 0);
        }
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
