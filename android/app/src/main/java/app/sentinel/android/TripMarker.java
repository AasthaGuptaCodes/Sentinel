package app.sentinel.android;

import android.content.Context;
import android.content.SharedPreferences;

/** Remembers whether a previous process left a trip running. Stores no position. */
final class TripMarker {
    private static final String FILE = "trip_recovery";
    private static final String ACTIVE = "active";

    static boolean active(Context context) {
        return preferences(context).getBoolean(ACTIVE, false);
    }

    static boolean set(Context context, boolean active) {
        return preferences(context).edit().putBoolean(ACTIVE, active).commit();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }
}
