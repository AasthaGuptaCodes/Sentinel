package app.sentinel.android;

import java.util.ArrayList;
import java.util.List;

final class AndroidChecks {
    private static void expect(boolean okay, String test) {
        if (!okay) throw new AssertionError(test);
    }

    public static void main(String[] args) {
        routeAndGap();
        stops();
        direction();
        summaries();
        System.out.println("Android route, stop, GPS gap, turnaround, nudge detail, and summary checks passed.");
    }

    private static void routeAndGap() {
        RouteLine route = RouteLine.decode("??gE?");
        expect(route.distanceTo(0.0005, 0) < 0.1, "route segment midpoint");
        expect(Math.abs(route.distanceTo(0.0005, 0.0005) - 55.6) < 1, "distance in metres");
        expect(Math.abs(route.progressAt(0.0005, 0, 0, 4) - 55.6) < 1, "route progress");
        RouteLine overlap = RouteLine.decode("??gE?fE?");
        expect(Double.isNaN(overlap.progressAt(0.0004, 0, 0, 4)), "overlap is ambiguous");

        LockedRouteTrial trial = new LockedRouteTrial();
        List<Long> events = new ArrayList<>();
        for (long t = 0; t < LockedRouteTrial.END_MS; t += LockedRouteTrial.SAMPLE_MS) {
            if (trial.sample(t)) events.add(t);
        }
        expect(events.equals(List.of(40_000L)), "one mock detour nudge at forty seconds");
        RouteWatch watch = new RouteWatch(0, 50, 30_000, 15_000, 15_000);
        watch.observe(0, 10, 4);
        expect(watch.status() == RouteWatch.Status.NEAR, "near expected route");
        expect(!watch.tick(14_999) && watch.tick(15_000) && !watch.tick(16_000), "one GPS gap");
        expect(watch.status() == RouteWatch.Status.PAUSED, "gap clears old route status");
        watch.observe(20_000, 55, 15);
        expect(watch.status() == RouteWatch.Status.UNCERTAIN, "uncertainty after recovery");
    }

    private static void stops() {
        LongStopWatch stop = new LongStopWatch(30_000);
        expect(!stop.observe(0, 28, 77, 4), "start stop candidate");
        expect(!stop.observe(25_000, 28, 77, 12), "poor GPS breaks stop");
        expect(!stop.observe(30_000, 28, 77, 4), "start again");
        stop.clearPending();
        expect(!stop.observe(60_000, 28, 77, 4), "GPS gap invalidates old timing");
        expect(stop.observe(90_000, 28, 77, 4), "one stop at the configured time");
        stop.clearPending();
        expect(!stop.observe(95_000, 28, 77, 4), "gap does not rearm an existing stop");
        expect(!stop.observe(100_000, 28.0005, 77, 4), "movement rearms");
        expect(stop.observe(130_000, 28.0005, 77, 4), "another stop after movement");
    }

    private static void direction() {
        DirectionWatch watch = new DirectionWatch(30_000);
        expect(!watch.observe(0, 0, 300), "start progress");
        expect(!watch.observe(5_000, 0, 310), "ordinary forward progress");
        expect(!watch.observe(10_000, 0, 280), "short reversal quiet");
        expect(!watch.observe(15_000, 0, 320), "forward recovery resets evidence");
        expect(!watch.observe(20_000, 0, 900), "location jump quiet");
        expect(!watch.observe(25_000, 0, 850), "begin a reverse candidate");
        watch.clearEvidence();
        expect(!watch.observe(60_000, 0, 300), "gap breaks direction evidence");
        for (long t = 65_000; t < 95_000; t += 5000) {
            expect(!watch.observe(t, 0, 300 - (t - 60_000) / 200), "wait for continuing reverse travel");
        }
        expect(watch.observe(95_000, 0, 140), "sustained retreat nudges once");
        expect(!watch.observe(100_000, 0, 110), "repeat suppression");

        DirectionWatch parked = new DirectionWatch(30_000);
        parked.observe(0, 0, 300);
        parked.observe(5_000, 0, 210);
        for (long t = 10_000; t <= 45_000; t += 5000) {
            expect(!parked.observe(t, 0, 210), "parking after reversing does not count as ongoing reversal");
        }

        RouteLine bend = RouteLine.decode("??gE??gEfE?");
        double before = bend.progressAt(0.0005, 0, 0, 4);
        double atBend = bend.progressAt(0.001, 0.0005, 0, 4);
        double after = bend.progressAt(0.0005, 0.001, 0, 4);
        expect(before < atBend && atBend < after, "forward progress stays forward through a bend");
    }

    private static void summaries() {
        NudgeDetails gap = NudgeDetails.capture("Paused", "No fresh GPS", 100_000, 25_000, 5000, false);
        expect(gap.lastGpsAtMillis == 80_000 && gap.gpsAgeMillis == 20_000, "GPS snapshot");
        NudgeDetails unknown = NudgeDetails.capture("Paused", "No GPS", 100_000, 25_000, -1, false);
        expect(unknown.lastGpsAtMillis == -1, "no first reading");
        TripMetrics metrics = new TripMetrics(0);
        metrics.observeStatus(RouteWatch.Status.UNCERTAIN, 5000);
        metrics.observeStatus(RouteWatch.Status.PAUSED, 10_000);
        metrics.postedNudge();
        String report = metrics.summary(15_000, 20);
        expect(report.contains("1 nudge posted") && report.contains("Route uncertain: 5 seconds")
                && report.contains("Location updates paused: 5 seconds"), "time and nudge count");
    }
}
