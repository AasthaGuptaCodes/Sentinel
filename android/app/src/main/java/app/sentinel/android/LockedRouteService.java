package app.sentinel.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/** A bounded, user-started replay for testing notification delivery with the screen off. */
public final class LockedRouteService extends Service {
    private static final String RUN_CHANNEL = "sentinel_locked_run";
    private static final String ALERT_CHANNEL = "sentinel_locked_alert";
    private static final String STOP = "app.sentinel.android.STOP_LOCKED_TEST";
    private static final int RUN_NOTIFICATION = 2;
    private static final int ALERT_NOTIFICATION = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private LockedRouteTrial trial;
    private long startedAt;
    private boolean active;

    static boolean prepareNotifications(NotificationManager manager) {
        manager.createNotificationChannel(new NotificationChannel(
                RUN_CHANNEL, "Locked-screen test progress", NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(
                ALERT_CHANNEL, "Off-route test nudges", NotificationManager.IMPORTANCE_DEFAULT));
        return manager.areNotificationsEnabled()
                && manager.getNotificationChannel(RUN_CHANNEL).getImportance()
                    != NotificationManager.IMPORTANCE_NONE
                && canNudge(manager);
    }

    private static boolean canNudge(NotificationManager manager) {
        NotificationChannel channel = manager.getNotificationChannel(ALERT_CHANNEL);
        return manager.areNotificationsEnabled() && channel != null
                && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())
                || (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
            finishTrial();
            return START_NOT_STICKY;
        }
        if (active) {
            return START_NOT_STICKY;
        }

        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!prepareNotifications(manager)) {
            finishTrial();
            return START_NOT_STICKY;
        }
        Notification progress = new Notification.Builder(this, RUN_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Sentinel locked-screen test running")
                .setContentText("Simulated trip. Tap Stop test to end the replay.")
                .setContentIntent(openApp())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "Stop test",
                        PendingIntent.getService(this, 2, new Intent(this, LockedRouteService.class)
                                .setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(RUN_NOTIFICATION, progress, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
        } else {
            startForeground(RUN_NOTIFICATION, progress);
        }

        manager.cancel(ALERT_NOTIFICATION);
        active = true;
        trial = new LockedRouteTrial();
        PowerManager power = getSystemService(PowerManager.class);
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sentinel:lockedRouteTrial");
        wakeLock.acquire(LockedRouteTrial.END_MS + LockedRouteTrial.SAMPLE_MS);
        startedAt = SystemClock.elapsedRealtime();
        sample();
        return START_NOT_STICKY;
    }

    private void sample() {
        if (!active) {
            return;
        }
        long elapsed = SystemClock.elapsedRealtime() - startedAt;
        if (elapsed >= LockedRouteTrial.END_MS) {
            finishTrial();
            return;
        }
        if (trial.sample(elapsed)) {
            sendNudge();
        }
        handler.postDelayed(this::sample, Math.min(LockedRouteTrial.SAMPLE_MS,
                LockedRouteTrial.END_MS - elapsed));
    }

    private void sendNudge() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!canNudge(manager)) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        NudgeDetails details = NudgeDetails.capture("Sentinel test · Off route",
                "The pretend cab stayed away from both expected routes for 30 seconds.",
                System.currentTimeMillis(), now, now, true);
        try {
            manager.notify(ALERT_NOTIFICATION, new Notification.Builder(this, ALERT_CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(details.title)
                    .setContentText(details.reason)
                    .setWhen(details.sentAtMillis)
                    .setContentIntent(NudgeDetailActivity.open(this, ALERT_NOTIFICATION, details))
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
                    .build());
        } catch (SecurityException ignored) {
            // Notification permission may have changed during the replay.
        }
    }

    private PendingIntent openApp() {
        return PendingIntent.getActivity(this, 2,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
    }

    private void finishTrial() {
        releaseTrial();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void releaseTrial() {
        active = false;
        handler.removeCallbacksAndMessages(null);
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
    }

    @Override
    public void onTimeout(int startId) {
        finishTrial();
    }

    @Override
    public void onDestroy() {
        releaseTrial();
        super.onDestroy();
    }
}
