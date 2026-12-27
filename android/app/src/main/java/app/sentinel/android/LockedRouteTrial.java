package app.sentinel.android;

/** Deterministic readings for the locked-screen notification test. */
final class LockedRouteTrial {
    static final long SAMPLE_MS = 5_000;
    static final long END_MS = 55_000;
    private static final double[][][] ROUTES = {
        {{0, 0}, {600, 0}},
        {{0, 0}, {100, 80}, {500, 80}, {600, 0}}
    };

    private final RouteWatch watch = new RouteWatch(0, 50, 30_000, 15_000, 15_000);

    boolean sample(long elapsedMs) {
        double x = 120 + elapsedMs / 250.0;
        double y = elapsedMs < 10_000 ? 80 : 185;
        double closest = Double.POSITIVE_INFINITY;
        for (double[][] route : ROUTES) {
            for (int segment = 1; segment < route.length; segment++) {
                double[] start = route[segment - 1];
                double[] end = route[segment];
                closest = Math.min(closest,
                        RouteLine.segmentDistance(x, y, start[0], start[1], end[0], end[1]));
            }
        }
        return observe(elapsedMs, closest, 4);
    }

    boolean observe(long elapsedMs, double distanceMetres, double accuracyMetres) {
        return watch.observe(elapsedMs, distanceMetres, accuracyMetres).offRoute;
    }
}
