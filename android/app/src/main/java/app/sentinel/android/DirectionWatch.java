package app.sentinel.android;

/** Conservative direction check for one unambiguous route match at a time. */
final class DirectionWatch {
    static final int MIN_RETREAT_METRES = 80;
    static final int MAX_ACCURACY_METRES = 20;
    private static final int JITTER_METRES = 20;
    private final long waitMs;
    private int route = -1;
    private double furthest;
    private double previous;
    private long lastTime;
    private long retreatSince = -1;
    private long lastRetreatAt;
    private double lowestDuringRetreat;
    private boolean reported;

    DirectionWatch(long waitMs) {
        this.waitMs = waitMs;
    }

    boolean observe(long time, int routeIndex, double progress) {
        if (routeIndex < 0 || !Double.isFinite(progress)) {
            clearEvidence();
            return false;
        }
        if (route != routeIndex || time <= lastTime
                || Math.abs(progress - previous) > Math.max(100, (time - lastTime) * 0.045)) {
            route = routeIndex;
            furthest = progress;
            retreatSince = -1;
        }
        previous = progress;
        lastTime = time;
        furthest = Math.max(furthest, progress);
        double retreat = furthest - progress;
        if (retreat <= JITTER_METRES) {
            retreatSince = -1;
            return false;
        }
        if (retreatSince < 0) {
            retreatSince = time;
            lastRetreatAt = time;
            lowestDuringRetreat = progress;
        } else if (progress < lowestDuringRetreat - 8) {
            lowestDuringRetreat = progress;
            lastRetreatAt = time;
        }
        if (time - lastRetreatAt > 10_000 || progress > lowestDuringRetreat + JITTER_METRES) {
            clearEvidence();
            return false;
        }
        if (reported || retreat < MIN_RETREAT_METRES || time - retreatSince < waitMs) {
            return false;
        }
        // One direction nudge per trip until recovery is validated on real journeys.
        reported = true;
        return true;
    }

    void clearEvidence() {
        route = -1;
        retreatSince = -1;
    }
}
