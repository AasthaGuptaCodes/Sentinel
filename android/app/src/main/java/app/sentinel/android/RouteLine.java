package app.sentinel.android;

import java.util.ArrayList;
import java.util.List;

/** Decodes a Google route and measures distance to its line segments. */
final class RouteLine {
    private static final double METRES_PER_DEGREE = Math.PI * 6_371_000 / 180;

    private final List<Point> points;

    private RouteLine(List<Point> points) {
        this.points = List.copyOf(points);
    }

    static RouteLine decode(String encoded) {
        Decoder decoder = new Decoder(encoded);
        List<Point> points = new ArrayList<>();
        long latitude = 0;
        long longitude = 0;
        while (decoder.hasMore()) {
            latitude += decoder.nextDelta();
            longitude += decoder.nextDelta();
            if (Math.abs(latitude) > 9_000_000 || Math.abs(longitude) > 18_000_000) {
                throw new IllegalArgumentException("Route coordinates are out of range.");
            }
            points.add(new Point(latitude / 100_000.0, longitude / 100_000.0));
        }
        if (points.size() < 2) {
            throw new IllegalArgumentException("A route needs at least two points.");
        }
        return new RouteLine(points);
    }

    double distanceTo(double latitude, double longitude) {
        // Project each local segment onto the east/north plane centred on the GPS fix.
        double eastScale = METRES_PER_DEGREE * Math.cos(Math.toRadians(latitude));
        double nearest = Double.POSITIVE_INFINITY;
        for (int index = 1; index < points.size(); index++) {
            Point start = points.get(index - 1);
            Point end = points.get(index);
            double startX = eastScale * Math.IEEEremainder(start.longitude - longitude, 360);
            double endX = startX + eastScale * Math.IEEEremainder(end.longitude - start.longitude, 360);
            double startY = (start.latitude - latitude) * METRES_PER_DEGREE;
            double endY = (end.latitude - latitude) * METRES_PER_DEGREE;
            nearest = Math.min(nearest, segmentDistance(0, 0, startX, startY, endX, endY));
        }
        return nearest;
    }

    static double segmentDistance(double x, double y, double sx, double sy, double ex, double ey) {
        double dx = ex - sx;
        double dy = ey - sy;
        double px = x - sx;
        double py = y - sy;
        double lengthSquared = dx * dx + dy * dy;
        if (lengthSquared == 0) {
            return Math.hypot(px, py);
        }
        double fraction = Math.max(0, Math.min(1, (px * dx + py * dy) / lengthSquared));
        return Math.hypot(px - fraction * dx, py - fraction * dy);
    }

    private static final class Point {
        final double latitude;
        final double longitude;

        Point(double latitude, double longitude) {
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }

    private static final class Decoder {
        final String input;
        int offset;

        Decoder(String input) {
            this.input = input;
        }

        boolean hasMore() {
            return offset < input.length();
        }

        long nextDelta() {
            long value = 0;
            for (int shift = 0; shift <= 30 && hasMore(); shift += 5) {
                int group = input.charAt(offset++) - 63;
                if (group < 0 || group > 63) {
                    break;
                }
                value |= (long) (group & 31) << shift;
                if ((group & 32) == 0) {
                    return (value >>> 1) ^ -(value & 1);
                }
            }
            throw new IllegalArgumentException("Invalid encoded route line.");
        }
    }
}
