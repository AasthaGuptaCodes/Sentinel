package app.sentinel.android;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;

/** Owns one explicitly started trip after its route lines are available. */
public final class LiveRouteService extends Service {
    private static final String MONITOR_CHANNEL = "sentinel_live_monitor";
    private static final String NUDGE_CHANNEL = "sentinel_live_nudges";
    private static final String STOP = "app.sentinel.android.STOP_LIVE_MONITORING";
    private static final int ONGOING = 4;
    private static final int OFF_ROUTE = 5;
    private static final int GPS_GAP = 6;
    private static final int LONG_STOP = 7;
    private static final int REVERSED = 8;
    private static final long LOCATION_INTERVAL_MS = 5_000;

    // All service callbacks and screen reads run on the app's main thread. The handoff
    // stays in this process so large route lines do not have to fit in an Intent.
    private static Session pending;
    private static Location recentFix;
    private static TripMetrics tripMetrics;
    private static String previousSummary = "No completed trip in this app session.";
    private static State state = State.stopped("Monitoring is off.");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LocationListener listener = this::onReading;
    private NotificationManager notifications;
    private LocationManager locations;
    private RouteWatch watch;
    private LongStopWatch stopWatch;
    private DirectionWatch directionWatch;
    private Session session;
    private long lastFixTime = -1;
    private int fixCount;
    private boolean tracking;

    static final class State {
        final boolean active;
        final int routeCount;
        final int readingCount;
        final String message;

        State(boolean active, int routeCount, int readingCount, String message) {
            this.active = active;
            this.routeCount = routeCount;
            this.readingCount = readingCount;
            this.message = message;
        }

        static State stopped(String message) {
            return new State(false, 0, 0, message);
        }
    }

    private static final class Session {
        final List<RouteLine> routes;
        final LiveSettings settings;

        Session(List<RouteLine> routes, LiveSettings settings) {
            this.routes = List.copyOf(routes);
            this.settings = settings;
        }
    }

    static Location recentPosition() {
        long age = lastReadingAgeMs();
        return age >= 0 && age <= 30_000 ? new Location(recentFix) : null;
    }

    static long lastReadingAgeMs() {
        return recentFix == null ? -1
                : Math.max(0, SystemClock.elapsedRealtime() - recentFix.getElapsedRealtimeNanos() / 1_000_000L);
    }

    static String tripSummary() {
        return tripMetrics == null ? previousSummary
                : tripMetrics.summary(SystemClock.elapsedRealtime(), state.readingCount);
    }

    static State state() {
        return state;
    }

    static void restoreInterrupted(Context context) {
        if (!state.active && TripMarker.active(context)) {
            state = State.stopped("Previous trip interrupted. Start monitoring again to resume.");
        }
    }

    static void start(Context context, List<RouteLine> routes, LiveSettings settings) {
        if (state.active || routes.isEmpty()) {
            return;
        }
        if (!TripMarker.set(context, true)) {
            state = State.stopped("Monitoring could not start. Sentinel could not save the trip status.");
            return;
        }
        pending = new Session(routes, settings);
        state = new State(true, routes.size(), 0, "Starting monitoring…");
        try {
            context.startForegroundService(new Intent(context, LiveRouteService.class));
        } catch (IllegalStateException | SecurityException error) {
            pending = null;
            TripMarker.set(context, false);
            state = State.stopped("Could not start monitoring. Keep Sentinel open and try again.");
        }
    }

    static void stop(Context context) {
        TripMarker.set(context, false);
        pending = null;
        if (!context.stopService(new Intent(context, LiveRouteService.class))) {
            state = State.stopped("Monitoring is off.");
        }
    }

    static boolean prepareNotifications(NotificationManager manager, LiveSettings settings) {
        manager.createNotificationChannel(new NotificationChannel(
                MONITOR_CHANNEL, "Live monitoring status", NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(
                NUDGE_CHANNEL, "Live trip nudges", NotificationManager.IMPORTANCE_DEFAULT));
        return monitorChannelAvailable(manager)
                && (!settings.anyNudges() || nudgesAvailable(manager));
    }

    private static boolean monitorChannelAvailable(NotificationManager manager) {
        NotificationChannel channel = manager.getNotificationChannel(MONITOR_CHANNEL);
        return manager.areNotificationsEnabled() && channel != null
                && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private static boolean nudgesAvailable(NotificationManager manager) {
        NotificationChannel channel = manager.getNotificationChannel(NUDGE_CHANNEL);
        return manager.areNotificationsEnabled() && channel != null
                && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            finish("Monitoring is off.");
            return START_NOT_STICKY;
        }
        if (tracking) {
            return START_NOT_STICKY;
        }

        session = pending;
        pending = null;
        if (session == null) {
            finish("Monitoring is off.");
            return START_NOT_STICKY;
        }

        locations = getSystemService(LocationManager.class);
        notifications = getSystemService(NotificationManager.class);
        if (!prepareNotifications(notifications, session.settings)) {
            finish("Monitoring is off. Enable live monitoring notifications to start.");
            return START_NOT_STICKY;
        }
        String provider = locationProvider();
        if (provider == null) {
            finish("Monitoring is off. Enable precise location and turn on phone location.");
            return START_NOT_STICKY;
        }
        try {
            startForeground(ONGOING, ongoingNotification(RouteWatch.Status.WAITING.label),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            long startedAt = SystemClock.elapsedRealtime();
            lastFixTime = startedAt - 1;
            fixCount = 0;
            tripMetrics = new TripMetrics(startedAt);
            watch = session.settings.newWatch(startedAt);
            stopWatch = new LongStopWatch(1_000L * session.settings.longStopSeconds);
            directionWatch = new DirectionWatch(1_000L * session.settings.offRouteSeconds);
            tracking = true;
            notifications.cancel(OFF_ROUTE);
            notifications.cancel(GPS_GAP);
            notifications.cancel(LONG_STOP);
            notifications.cancel(REVERSED);
            locations.requestLocationUpdates(provider,
                    new LocationRequest.Builder(LOCATION_INTERVAL_MS)
                            .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                            .setMinUpdateIntervalMillis(2_500)
                            .build(),
                    getMainExecutor(), listener);
            publishStatus();
            handler.postDelayed(this::checkClock, 1_000);
        } catch (IllegalStateException | SecurityException | IllegalArgumentException error) {
            finish("Monitoring could not start. Check location permissions and try again.");
        }
        return START_NOT_STICKY;
    }

    private String locationProvider() {
        if (!hasPreciseLocation() || !locations.isLocationEnabled()) {
            return null;
        }
        List<String> enabled = locations.getProviders(true);
        if (enabled.contains(LocationManager.FUSED_PROVIDER)) {
            return LocationManager.FUSED_PROVIDER;
        }
        return enabled.contains(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER : null;
    }

    private boolean hasPreciseLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void onReading(Location fix) {
        if (!tracking) {
            return;
        }
        if (!hasPreciseLocation()) {
            finish("Monitoring is off. Precise location access was removed.");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long fixTime = fix.getElapsedRealtimeNanos() / 1_000_000L;
        long maxAge = session.settings.gapSeconds * 1_000L;
        if (fixTime <= lastFixTime || fixTime > now || now - fixTime >= maxAge) {
            return;
        }

        double nearest = Double.POSITIVE_INFINITY;
        double accuracy = fix.hasAccuracy() ? fix.getAccuracy() : Double.NaN;
        int plausibleRoutes = 0;
        int matchedRoute = -1;
        for (int index = 0; index < session.routes.size(); index++) {
            double distance = session.routes.get(index).distanceTo(fix.getLatitude(), fix.getLongitude());
            nearest = Math.min(nearest, distance);
            if (distance - accuracy <= session.settings.marginMetres) {
                plausibleRoutes++;
                matchedRoute = index;
            }
        }
        RouteWatch.Status previous = watch.status();
        RouteWatch.Update update = watch.observe(fixTime, nearest, accuracy);

        if (update.gap) {
            // The new reading ended a gap. The nudge refers to the earlier GPS fix.
            stopWatch.clearPending();
            directionWatch.clearEvidence();
            sendGapNudge(now);
        }
        lastFixTime = fixTime;
        recentFix = new Location(fix);
        fixCount++;

        if (session.settings.longStopNudge
                && stopWatch.observe(fixTime, fix.getLatitude(), fix.getLongitude(), accuracy)) {
            sendNudge(LONG_STOP, "Long stop",
                    "Fresh GPS readings stayed within " + LongStopWatch.STOP_RADIUS_METRES
                            + " metres of the same spot for at least "
                            + NudgeDetails.duration(session.settings.longStopSeconds) + ".", now, fixTime);
        }
        if (update.offRoute && session.settings.offRouteNudge) {
            int routeCount = session.routes.size();
            String routes = routeCount == 1 ? "the expected route"
                    : "all " + routeCount + " expected routes";
            sendNudge(OFF_ROUTE, "Away from expected routes",
                    "Fresh GPS readings placed you outside the " + session.settings.marginMetres
                            + "-metre margin around " + routes + " for at least "
                            + NudgeDetails.duration(session.settings.offRouteSeconds) + ".", now, fixTime);
        }
        if (session.settings.directionNudge) {
            if (watch.status() == RouteWatch.Status.NEAR && plausibleRoutes == 1
                    && accuracy <= DirectionWatch.MAX_ACCURACY_METRES) {
                double progress = session.routes.get(matchedRoute).progressAt(
                        fix.getLatitude(), fix.getLongitude(), nearest, accuracy);
                if (directionWatch.observe(fixTime, matchedRoute, progress)) {
                    sendNudge(REVERSED, "Possible turnaround",
                            "Recent GPS readings moved at least " + DirectionWatch.MIN_RETREAT_METRES
                                    + " metres back along the expected route. Check your trip.", now, fixTime);
                }
            } else {
                directionWatch.clearEvidence();
            }
        }
        publishStatus();
        if (previous != watch.status()) {
            refreshOngoingNotification();
        }
    }

    private void checkClock() {
        if (!tracking) {
            return;
        }
        if (!hasPreciseLocation() || !monitorChannelAvailable(notifications)) {
            finish("Monitoring is off. Check precise location and monitoring notifications.");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (watch.tick(now)) {
            stopWatch.clearPending();
            directionWatch.clearEvidence();
            publishStatus();
            sendGapNudge(now);
            refreshOngoingNotification();
        }
        if (tracking) {
            handler.postDelayed(this::checkClock, 1_000);
        }
    }

    private void sendGapNudge(long now) {
        if (session.settings.gapNudge) {
            sendNudge(GPS_GAP, "Location updates paused",
                    "No fresh GPS reading arrived for at least "
                            + NudgeDetails.duration(session.settings.gapSeconds)
                            + ". Sentinel paused the route check.",
                    now, fixCount == 0 ? -1 : lastFixTime);
        }
    }

    private void publishStatus() {
        tripMetrics.observeStatus(watch.status(), SystemClock.elapsedRealtime());
        String message = watch.status().label;
        if (session.settings.anyNudges()
                && !nudgesAvailable(notifications)) {
            message += " · Android nudges disabled";
        }
        state = new State(true, session.routes.size(), fixCount, message);
    }

    private void refreshOngoingNotification() {
        if (monitorChannelAvailable(notifications)) {
            try {
                notifications.notify(ONGOING, ongoingNotification(watch.status().label));
            } catch (SecurityException error) {
                finish("Monitoring is off. Notification access was removed.");
            }
        }
    }

    private Notification ongoingNotification(String message) {
        PendingIntent stopAction = PendingIntent.getService(this, ONGOING,
                new Intent(this, LiveRouteService.class).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, MONITOR_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Sentinel monitoring · " + session.routes.size()
                        + (session.routes.size() == 1 ? " route" : " routes"))
                .setContentText(message)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setContentIntent(openApp())
                .addAction(new Notification.Action.Builder(null, "Stop monitoring", stopAction).build())
                .build();
    }

    private void sendNudge(int id, String title, String reason, long now, long lastGpsTime) {
        if (!nudgesAvailable(notifications)) {
            return;
        }
        NudgeDetails details = NudgeDetails.capture(
                title, reason, System.currentTimeMillis(), now, lastGpsTime, false);
        try {
            notifications.notify(id, new Notification.Builder(this, NUDGE_CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(details.title)
                    .setContentText(details.reason)
                    .setStyle(new Notification.BigTextStyle().bigText(details.reason))
                    .setWhen(details.sentAtMillis)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
                    .setContentIntent(NudgeDetailActivity.open(this, id, details))
                    .build());
            tripMetrics.postedNudge();
        } catch (SecurityException ignored) {
            // Permission may change between checking it and posting.
        }
    }

    private PendingIntent openApp() {
        return PendingIntent.getActivity(this, ONGOING,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
    }

    private void finish(String message) {
        TripMarker.set(this, false);
        clearTracking();
        state = State.stopped(message);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void clearTracking() {
        if (tracking && tripMetrics != null) {
            previousSummary = tripMetrics.summary(SystemClock.elapsedRealtime(), fixCount);
            tripMetrics = null;
            recentFix = null;
        }
        tracking = false;
        handler.removeCallbacksAndMessages(null);
        if (locations != null) {
            locations.removeUpdates(listener);
        }
        if (notifications != null) {
            notifications.cancel(GPS_GAP);
        }
        session = null;
        watch = null;
        stopWatch = null;
        directionWatch = null;
    }

    @Override
    public void onDestroy() {
        clearTracking();
        if (state.active && pending == null) {
            state = State.stopped(TripMarker.active(this)
                    ? "Previous trip interrupted. Start monitoring again to resume."
                    : "Monitoring is off.");
        }
        super.onDestroy();
    }
}
