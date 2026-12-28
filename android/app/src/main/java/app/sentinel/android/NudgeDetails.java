package app.sentinel.android;

/** The reason and GPS timing known at the instant a notification was sent. */
final class NudgeDetails {
    final String title;
    final String reason;
    final long sentAtMillis;
    final long lastGpsAtMillis;
    final long gpsAgeMillis;
    final boolean simulated;

    private NudgeDetails(String title, String reason, long sentAtMillis, long lastGpsAtMillis,
                         long gpsAgeMillis, boolean simulated) {
        this.title = title;
        this.reason = reason;
        this.sentAtMillis = sentAtMillis;
        this.lastGpsAtMillis = lastGpsAtMillis;
        this.gpsAgeMillis = gpsAgeMillis;
        this.simulated = simulated;
    }

    static NudgeDetails capture(String title, String reason, long wallMillis, long elapsedMillis,
                                long lastGpsElapsedMillis, boolean simulated) {
        long ageMillis = lastGpsElapsedMillis < 0 ? -1
                : Math.max(0, elapsedMillis - lastGpsElapsedMillis);
        long gpsWallMillis = ageMillis < 0 ? -1 : wallMillis - ageMillis;
        return new NudgeDetails(title, reason, wallMillis, gpsWallMillis, ageMillis, simulated);
    }

    static String duration(long seconds) {
        if (seconds < 60) {
            return seconds + (seconds == 1 ? " second" : " seconds");
        }
        long minutes = seconds / 60;
        long remainder = seconds % 60;
        String minutesLabel = minutes + (minutes == 1 ? " minute" : " minutes");
        return remainder == 0 ? minutesLabel
                : minutesLabel + " " + remainder + (remainder == 1 ? " second" : " seconds");
    }
}
