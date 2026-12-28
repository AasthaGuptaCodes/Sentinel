package app.sentinel.android;

/** In-memory operational counts for a single trip. No location is recorded. */
final class TripMetrics {
    private long changedAt;
    private RouteWatch.Status status = RouteWatch.Status.WAITING;
    private long uncertainMs;
    private long pausedMs;
    private int nudges;

    TripMetrics(long startedAt) {
        changedAt = startedAt;
    }

    void observeStatus(RouteWatch.Status next, long now) {
        if (status != next) {
            long interval = Math.max(0, now - changedAt);
            if (status == RouteWatch.Status.UNCERTAIN) {
                uncertainMs += interval;
            } else if (status == RouteWatch.Status.PAUSED) {
                pausedMs += interval;
            }
            changedAt = now;
            status = next;
        }
    }

    void postedNudge() {
        nudges++;
    }

    String summary(long now, int readings) {
        long interval = Math.max(0, now - changedAt);
        long uncertain = uncertainMs + (status == RouteWatch.Status.UNCERTAIN ? interval : 0);
        long paused = pausedMs + (status == RouteWatch.Status.PAUSED ? interval : 0);
        return readings + " GPS readings · " + nudges + (nudges == 1 ? " nudge posted" : " nudges posted")
                + "\nRoute uncertain: " + NudgeDetails.duration(uncertain / 1000)
                + "\nLocation updates paused: " + NudgeDetails.duration(paused / 1000);
    }
}
