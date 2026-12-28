package app.sentinel.android;

import android.content.Context;
import android.content.SharedPreferences;

final class LiveSettings {
    private static final String PREFERENCES = "live_monitoring";

    final int marginMetres;
    final int offRouteSeconds;
    final int recoverySeconds;
    final int gapSeconds;
    final int longStopSeconds;
    final boolean offRouteNudge;
    final boolean gapNudge;
    final boolean longStopNudge;
    final boolean directionNudge;

    LiveSettings(int marginMetres, int offRouteSeconds, int recoverySeconds, int gapSeconds,
                 int longStopSeconds, boolean offRouteNudge, boolean gapNudge, boolean longStopNudge,
                 boolean directionNudge) {
        if (marginMetres < 1 || offRouteSeconds < 1 || recoverySeconds < 1
                || gapSeconds <= 5 || longStopSeconds < 1) {
            throw new IllegalArgumentException("Use positive whole numbers and a GPS gap above 5 seconds.");
        }
        this.marginMetres = marginMetres;
        this.offRouteSeconds = offRouteSeconds;
        this.recoverySeconds = recoverySeconds;
        this.gapSeconds = gapSeconds;
        this.offRouteNudge = offRouteNudge;
        this.gapNudge = gapNudge;
        this.longStopSeconds = longStopSeconds;
        this.longStopNudge = longStopNudge;
        this.directionNudge = directionNudge;
    }

    static LiveSettings load(Context context) {
        SharedPreferences saved = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        return new LiveSettings(
                saved.getInt("margin", 50), saved.getInt("off_route_wait", 30),
                saved.getInt("recovery_wait", 15), saved.getInt("gap_wait", 15),
                saved.getInt("long_stop_wait", 180), saved.getBoolean("off_route_nudge", true),
                saved.getBoolean("gap_nudge", true), saved.getBoolean("long_stop_nudge", true),
                saved.getBoolean("direction_nudge", false));
    }

    void save(Context context) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
                .putInt("margin", marginMetres)
                .putInt("off_route_wait", offRouteSeconds)
                .putInt("recovery_wait", recoverySeconds)
                .putInt("gap_wait", gapSeconds)
                .putBoolean("off_route_nudge", offRouteNudge)
                .putBoolean("gap_nudge", gapNudge)
                .putInt("long_stop_wait", longStopSeconds)
                .putBoolean("long_stop_nudge", longStopNudge)
                .putBoolean("direction_nudge", directionNudge)
                .apply();
    }

    boolean anyNudges() {
        return offRouteNudge || gapNudge || longStopNudge || directionNudge;
    }

    RouteWatch newWatch(long startedAt) {
        return new RouteWatch(startedAt, marginMetres, 1000L * offRouteSeconds,
                1000L * recoverySeconds, 1000L * gapSeconds);
    }
}
