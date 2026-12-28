package app.sentinel.android;

/** Detects one prolonged stop per cluster of accurate location readings. */
final class LongStopWatch {
    static final int STOP_RADIUS_METRES = 25;
    private static final double MAX_ACCURACY_METRES = 10;

    private final long waitMs;
    private long startedAt = -1;
    private double anchorLatitude;
    private double anchorLongitude;
    private boolean reported;

    LongStopWatch(long waitMs) {
        this.waitMs = waitMs;
    }

    boolean observe(long timeMs, double latitude, double longitude, double accuracyMetres) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                || !Double.isFinite(accuracyMetres)
                || accuracyMetres < 0 || accuracyMetres > MAX_ACCURACY_METRES) {
            clearPending();
            return false;
        }

        if (startedAt < 0 || RouteLine.distanceBetween(
                anchorLatitude, anchorLongitude, latitude, longitude) > STOP_RADIUS_METRES) {
            startedAt = timeMs;
            anchorLatitude = latitude;
            anchorLongitude = longitude;
            reported = false;
        }

        if (!reported && timeMs - startedAt >= waitMs) {
            reported = true;
            return true;
        }
        return false;
    }

    void clearPending() {
        // A gap or a noisy fix is not evidence that a reported stop ended.
        if (!reported) {
            startedAt = -1;
        }
    }
}
