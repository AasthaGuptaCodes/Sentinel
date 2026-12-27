package app.sentinel.android;

/** The route and GPS-gap rules, with no Android or network dependencies. */
final class RouteWatch {
    enum Status {
        WAITING("Waiting for GPS"),
        NEAR("Near an expected route"),
        AWAY("Away from expected routes"),
        UNCERTAIN("Route uncertain"),
        PAUSED("Location updates paused");

        final String label;

        Status(String label) {
            this.label = label;
        }
    }

    static final class Update {
        final boolean offRoute;
        final boolean gap;

        Update(boolean offRoute, boolean gap) {
            this.offRoute = offRoute;
            this.gap = gap;
        }
    }

    private static final Update NO_EVENT = new Update(false, false);

    private final long startedAt;
    private final int margin;
    private final long offRouteWait;
    private final long recoveryWait;
    private final long gapWait;
    private long lastReading = -1;
    private long awaySince = -1;
    private long nearSince = -1;
    private boolean nudged;
    private Status status = Status.WAITING;

    RouteWatch(long startedAt, int margin, long offRouteWait, long recoveryWait, long gapWait) {
        this.startedAt = startedAt;
        this.margin = margin;
        this.offRouteWait = offRouteWait;
        this.recoveryWait = recoveryWait;
        this.gapWait = gapWait;
    }

    Status status() {
        return status;
    }

    boolean tick(long time) {
        return time - lastSeen() >= gapWait && beginGap();
    }

    Update observe(long time, double distance, double accuracy) {
        if (time < startedAt || time <= lastReading) {
            return NO_EVENT;
        }
        // At exactly the deadline, a fresh reading takes precedence over the gap timer.
        boolean gap = time - lastSeen() > gapWait && beginGap();
        lastReading = time;

        if (!Double.isFinite(distance) || !Double.isFinite(accuracy) || accuracy < 0) {
            status = Status.UNCERTAIN;
        } else if (distance + accuracy <= margin) {
            status = Status.NEAR;
        } else if (distance - accuracy > margin) {
            status = Status.AWAY;
        } else {
            status = Status.UNCERTAIN;
        }

        if (status == Status.NEAR) {
            awaySince = -1;
            if (nearSince < 0) {
                nearSince = time;
            }
            if (time - nearSince >= recoveryWait) {
                nudged = false;
            }
            return new Update(false, gap);
        }

        nearSince = -1;
        if (status == Status.UNCERTAIN) {
            awaySince = -1;
            return new Update(false, gap);
        }

        if (awaySince < 0) {
            awaySince = time;
        }
        boolean offRoute = !nudged && time - awaySince >= offRouteWait;
        nudged |= offRoute;
        return new Update(offRoute, gap);
    }

    private long lastSeen() {
        return lastReading < 0 ? startedAt : lastReading;
    }

    private boolean beginGap() {
        if (status == Status.PAUSED) {
            return false;
        }
        status = Status.PAUSED;
        awaySince = -1;
        nearSince = -1;
        return true;
    }
}
