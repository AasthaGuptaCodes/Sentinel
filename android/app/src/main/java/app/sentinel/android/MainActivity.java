package app.sentinel.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.pm.ApplicationInfo;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import org.json.JSONException;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MainActivity extends Activity {
    private static final int LOCATION_PERMISSION = 1;
    private static final int NOTIFICATION_PERMISSION = 2;
    private static final int LOCKED_TEST_PERMISSION = 3;
    private static final int LIVE_LOCATION_PERMISSION = 4;
    private static final int LIVE_NOTIFICATION_PERMISSION = 5;
    private static final long LOCATION_TIMEOUT_MS = 15000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService linkWorker = Executors.newSingleThreadExecutor();
    private Future<?> pendingLink;
    private final ExecutorService routeWorker = Executors.newSingleThreadExecutor();
    private Future<?> pendingRoutes;
    private int routeVersion;
    private Location routeOrigin;
    private CancellationSignal locationRequest;
    private Runnable locationTimeout;
    private int shareVersion;
    private boolean confirmed;
    private MapsLink.Destination destination;

    private TextView destinationText;
    private TextView locationText;
    private Button confirmButton;
    private Button mapButton;
    private Button routeButton;
    private TextView routeText;
    private TextView notificationText;
    private TextView lockedTestText;
    private TextView monitoringStatus;
    private TextView monitoringFeedback;
    private Button startMonitoring;
    private Button stopMonitoring;
    private List<RouteLine> liveRoutes = List.of();
    private final Runnable monitoringRefresh = this::refreshMonitoringPanel;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        createScreen();
        showShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            setIntent(intent);
            showShare(intent);
        }
    }

    private void createScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(245, 248, 250));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(28), dp(24), dp(24));
        scroll.addView(content);
        setContentView(scroll);

        addText(content, "SENTINEL", 16, true);
        addText(content, "Destination", 26, true);
        destinationText = addText(content, "", 17, false);
        mapButton = new Button(this);
        mapButton.setText("View destination in Maps");
        mapButton.setVisibility(View.GONE);
        mapButton.setOnClickListener(view -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(destination.mapUrl())));
            } catch (android.content.ActivityNotFoundException error) {
                locationText.setText("No app could open the destination map.");
            }
        });
        content.addView(mapButton);

        confirmButton = new Button(this);
        confirmButton.setText("Confirm destination");
        confirmButton.setEnabled(false);
        confirmButton.setOnClickListener(view -> {
            confirmed = true;
            requestPhoneLocation();
        });
        content.addView(confirmButton);

        addText(content, "Your current location", 22, true);
        locationText = addText(content, "", 17, false);
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            addTestControls(content);
        }
    }

    private void addTestControls(LinearLayout content) {
        addText(content, "Driving routes", 22, true);
        routeButton = new Button(this);
        routeButton.setText("Get driving routes");
        routeButton.setEnabled(false);
        routeButton.setOnClickListener(view -> getDrivingRoutes());
        content.addView(routeButton);
        Button pairingButton = new Button(this);
        pairingButton.setText("Pair routing backend");
        pairingButton.setOnClickListener(view -> pairRoutingBackend());
        content.addView(pairingButton);
        routeText = addText(content, "", 16, false);
        addMonitoringControls(content);

        addText(content, "Notifications", 22, true);
        Button notificationButton = new Button(this);
        notificationButton.setText("Send test notification");
        notificationButton.setOnClickListener(view -> requestTestNotification());
        content.addView(notificationButton);
        notificationText = addText(content, "", 16, false);

        Button lockedTest = new Button(this);
        lockedTest.setText("Start locked-screen test");
        lockedTest.setOnClickListener(view -> requestLockedTest());
        content.addView(lockedTest);
        lockedTestText = addText(content, "Uses a pretend trip. No destination or GPS reading is needed.",
                16, false);
    }

    private static final String ROUTING_SETTINGS = "local_routing";
    private static final String PAIRING_CODE = "pairing_code";

    private void getDrivingRoutes() {
        if (routeOrigin == null || !confirmed || destination == null) {
            return;
        }
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                && !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            clearRouteLookup();
            routeText.setText("Allow location access, then refresh your location.");
            return;
        }
        long ageNanos = SystemClock.elapsedRealtimeNanos() - routeOrigin.getElapsedRealtimeNanos();
        if (ageNanos > 60_000_000_000L) {
            clearRouteLookup();
            routeText.setText("Refresh your location before getting routes.");
            return;
        }

        String pairingCode = getSharedPreferences(ROUTING_SETTINGS, MODE_PRIVATE)
                .getString(PAIRING_CODE, null);
        if (pairingCode == null) {
            pairRoutingBackend();
            return;
        }
        fetchRoutes(pairingCode);
    }

    private void pairRoutingBackend() {
        EditText input = new EditText(this);
        input.setHint("Phone pairing code");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setSaveEnabled(false);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setFilters(new InputFilter[] { new InputFilter.LengthFilter(100) });
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Pair routing backend")
                .setMessage("Enter the phone pairing code from backend setup on your PC.")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Forget pairing", (ignored, button) -> {
                    getSharedPreferences(ROUTING_SETTINGS, MODE_PRIVATE).edit().remove(PAIRING_CODE).apply();
                    routeText.setText("Pair with your PC before getting driving routes.");
                })
                .setPositiveButton("Save", null)
                .create();
        dialog.setOnDismissListener(ignored -> input.getText().clear());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String code = input.getText().toString().trim();
            if (!code.matches("[A-Za-z0-9_-]{43}")) {
                input.setError("Use the 43-character phone pairing code from your PC.");
                return;
            }
            getSharedPreferences(ROUTING_SETTINGS, MODE_PRIVATE).edit().putString(PAIRING_CODE, code).apply();
            dialog.dismiss();
            routeText.setText("Pairing code saved. Tap Get driving routes after confirming your destination.");
        });
    }

    private void fetchRoutes(String pairingCode) {
        int version = ++routeVersion;
        Location origin = routeOrigin;
        MapsLink.Destination confirmedDestination = destination;
        liveRoutes = List.of();
        showMonitoringStatus();
        routeButton.setEnabled(false);
        routeText.setText("Asking Google Maps for possible routes…");

        pendingRoutes = routeWorker.submit(() -> {
            RoutesBackend.Result result;
            try {
                result = RoutesBackend.find(
                        pairingCode, origin.getLatitude(), origin.getLongitude(), confirmedDestination);
            } catch (RoutesBackend.RequestFailure error) {
                result = new RoutesBackend.Result(error.getMessage(), List.of());
            } catch (IOException error) {
                result = new RoutesBackend.Result(
                        "Could not reach the PC backend. Check that it is running and USB is set up.",
                        List.of());
            } catch (JSONException | IllegalArgumentException error) {
                result = new RoutesBackend.Result(
                        "Route check unavailable. The backend did not return usable route lines.",
                        List.of());
            }

            RoutesBackend.Result received = result;
            runOnUiThread(() -> {
                if (version == routeVersion && !isDestroyed()) {
                    liveRoutes = received.lines;
                    routeText.setText(received.summary);
                    routeButton.setEnabled(true);
                    showMonitoringStatus();
                }
            });
        });
    }

    private void clearRouteLookup() {
        routeVersion++;
        routeOrigin = null;
        liveRoutes = List.of();
        showMonitoringStatus();
        if (pendingRoutes != null) {
            pendingRoutes.cancel(true);
            pendingRoutes = null;
        }
        if (routeButton != null) {
            routeButton.setEnabled(false);
            routeText.setText("Available after a current location reading.");
        }
    }

    private void addMonitoringControls(LinearLayout content) {
        addText(content, "Live monitoring", 22, true);
        monitoringStatus = addText(content, "Monitoring is off.", 16, false);
        startMonitoring = new Button(this);
        startMonitoring.setText("Start monitoring");
        startMonitoring.setEnabled(false);
        startMonitoring.setOnClickListener(view -> requestLiveMonitoring());
        content.addView(startMonitoring);

        stopMonitoring = new Button(this);
        stopMonitoring.setText("Stop monitoring");
        stopMonitoring.setEnabled(false);
        stopMonitoring.setOnClickListener(view -> {
            LiveRouteService.stop(this);
            monitoringFeedback.setText("");
            showMonitoringStatus();
        });
        content.addView(stopMonitoring);

        Button preferences = new Button(this);
        preferences.setText("Monitoring settings");
        preferences.setOnClickListener(view -> showMonitoringSettings());
        content.addView(preferences);
        monitoringFeedback = addText(content, "", 16, false);
    }

    private void requestLiveMonitoring() {
        if (liveRoutes.isEmpty() || LiveRouteService.state().active) {
            return;
        }
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            requestPermissions(new String[] {
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
            }, LIVE_LOCATION_PERMISSION);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS },
                    LIVE_NOTIFICATION_PERMISSION);
            return;
        }

        LiveSettings settings = LiveSettings.load(this);
        if (!LiveRouteService.prepareNotifications(getSystemService(NotificationManager.class), settings)) {
            monitoringFeedback.setText("Enable live monitoring notifications in Android settings and try again.");
            return;
        }
        monitoringFeedback.setText("");
        LiveRouteService.start(this, liveRoutes, settings);
        showMonitoringStatus();
    }

    private void showMonitoringStatus() {
        if (monitoringStatus == null) {
            return;
        }
        LiveRouteService.State state = LiveRouteService.state();
        String text = state.message;
        if (state.active) {
            text += "\n" + state.routeCount + (state.routeCount == 1 ? " expected route" : " expected routes")
                    + " · " + state.readingCount + " GPS readings";
        }
        monitoringStatus.setText(text);
        startMonitoring.setEnabled(!state.active && !liveRoutes.isEmpty());
        stopMonitoring.setEnabled(state.active);
    }

    private void showMonitoringSettings() {
        LiveSettings saved = LiveSettings.load(this);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), dp(4), dp(20), dp(4));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        EditText margin = addNumber(fields, "Route margin (metres)", saved.marginMetres);
        EditText wait = addNumber(fields, "Off-route wait (seconds)", saved.offRouteSeconds);
        EditText recovery = addNumber(fields, "Back near route to reset (seconds)", saved.recoverySeconds);
        EditText gap = addNumber(fields, "Missing GPS wait (seconds)", saved.gapSeconds);

        CheckBox offRouteNudge = new CheckBox(this);
        offRouteNudge.setText("Off-route nudge");
        offRouteNudge.setChecked(saved.offRouteNudge);
        fields.addView(offRouteNudge);
        CheckBox gapNudge = new CheckBox(this);
        gapNudge.setText("Missing GPS nudge");
        gapNudge.setChecked(saved.gapNudge);
        fields.addView(gapNudge);
        TextView feedback = addText(fields, "Changes apply to the next trip.", 14, false);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Monitoring settings")
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                new LiveSettings(number(margin), number(wait), number(recovery), number(gap),
                        offRouteNudge.isChecked(), gapNudge.isChecked()).save(this);
                dialog.dismiss();
            } catch (NumberFormatException error) {
                feedback.setText("Enter a whole number in every field.");
            } catch (IllegalArgumentException error) {
                feedback.setText(error.getMessage());
            }
        });
    }

    private EditText addNumber(LinearLayout parent, String label, int value) {
        TextView title = addText(parent, label, 14, false);
        EditText entry = new EditText(this);
        entry.setId(View.generateViewId());
        entry.setSingleLine(true);
        entry.setInputType(InputType.TYPE_CLASS_NUMBER);
        entry.setText(Integer.toString(value));
        title.setLabelFor(entry.getId());
        parent.addView(entry);
        return entry;
    }

    private static int number(EditText entry) {
        return Integer.parseInt(entry.getText().toString());
    }

    private void refreshMonitoringPanel() {
        showMonitoringStatus();
        handler.postDelayed(monitoringRefresh, 1_000);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(monitoringRefresh);
        refreshMonitoringPanel();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(monitoringRefresh);
        super.onPause();
    }

    private void requestLockedTest() {
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS },
                    LOCKED_TEST_PERMISSION);
            return;
        }
        startLockedTest();
    }

    private void startLockedTest() {
        if (!LockedRouteService.prepareNotifications(getSystemService(NotificationManager.class))) {
            lockedTestText.setText("Enable both locked-screen test notifications in Android settings.");
            return;
        }

        try {
            startForegroundService(new Intent(this, LockedRouteService.class));
            lockedTestText.setText("Lock your phone now. Check for one test nudge after about 40 seconds.");
        } catch (IllegalStateException | SecurityException error) {
            lockedTestText.setText("Could not start the test. Keep SENTINEL open and try again.");
        }
    }

    private void requestTestNotification() {
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS },
                    NOTIFICATION_PERMISSION);
            return;
        }
        sendTestNotification();
    }

    private void sendTestNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        String channelId = "sentinel_test";
        manager.createNotificationChannel(new NotificationChannel(
                channelId, "SENTINEL tests", NotificationManager.IMPORTANCE_DEFAULT));
        if (!manager.areNotificationsEnabled()
                || manager.getNotificationChannel(channelId).getImportance()
                    == NotificationManager.IMPORTANCE_NONE) {
            notificationText.setText("Notifications are off. You can enable them in Android settings.");
            return;
        }
        PendingIntent openApp = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        try {
            manager.notify(1, new Notification.Builder(this, channelId)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("SENTINEL test notification")
                    .setContentText("This is a test. No trip is being monitored.")
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setContentIntent(openApp)
                    .setAutoCancel(true)
                    .build());
            notificationText.setText("Test sent. Swipe down to check your notifications.");
        } catch (SecurityException error) {
            notificationText.setText("Notification permission is off.");
        }
    }

    private TextView addText(LinearLayout parent, String value, int size, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Color.rgb(20, 39, 53));
        if (bold) {
            text.setTypeface(null, Typeface.BOLD);
        }
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(12);
        parent.addView(text, layout);
        return text;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showShare(Intent intent) {
        int version = ++shareVersion;
        clearRouteLookup();
        if (pendingLink != null) {
            pendingLink.cancel(true);
        }
        endLocationRequest();
        confirmed = false;
        destination = null;
        confirmButton.setText("Confirm destination");
        confirmButton.setEnabled(false);
        mapButton.setVisibility(View.GONE);
        locationText.setText("Available after you confirm a destination.");

        if (!Intent.ACTION_SEND.equals(intent.getAction())) {
            destinationText.setText("In Google Maps, tap Share and choose SENTINEL.");
            return;
        }
        if (!"text/plain".equalsIgnoreCase(intent.getType())) {
            destinationText.setText("Share a Google Maps link as text.");
            return;
        }

        CharSequence sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        destinationText.setText("Reading your Google Maps link…");
        pendingLink = linkWorker.submit(() -> {
            try {
                MapsLink.Destination result = MapsLink.fromSharedText(
                        sharedText == null ? null : sharedText.toString());
                runOnUiThread(() -> {
                    if (version == shareVersion && !isDestroyed()) {
                        destination = result;
                        destinationText.setText(result.coordinates == null ? result.label
                                : result.label + "\n" + result.coordinates);
                        mapButton.setVisibility(View.VISIBLE);
                        confirmButton.setEnabled(true);
                    }
                });
            } catch (IllegalArgumentException | IOException error) {
                runOnUiThread(() -> {
                    if (version == shareVersion && !isDestroyed()) {
                        destinationText.setText(error instanceof IOException
                                ? "Could not open this link. Check your connection and share it again."
                                : "Could not identify one destination. Try Share place in Google Maps.");
                    }
                });
            }
        });
    }

    private boolean hasPermission(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestPhoneLocation() {
        if (!confirmed || destination == null) {
            return;
        }
        confirmButton.setEnabled(false);
        clearRouteLookup();
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                && !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            requestPermissions(new String[] {
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
            }, LOCATION_PERMISSION);
            return;
        }
        readPhoneLocation();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == LIVE_LOCATION_PERMISSION) {
            if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
                requestLiveMonitoring();
            } else {
                monitoringFeedback.setText("Enable precise location for SENTINEL in Android settings.");
            }
            return;
        }
        if (requestCode == LIVE_NOTIFICATION_PERMISSION) {
            if (hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
                requestLiveMonitoring();
            } else {
                monitoringFeedback.setText("Allow notifications before starting live monitoring.");
            }
            return;
        }
        if (requestCode == LOCKED_TEST_PERMISSION) {
            if (hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
                startLockedTest();
            } else {
                lockedTestText.setText("Allow notifications before starting the locked-screen test.");
            }
            return;
        }
        if (requestCode == NOTIFICATION_PERMISSION) {
            if (hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
                sendTestNotification();
            } else {
                notificationText.setText("Notification permission was declined.");
            }
            return;
        }
        if (requestCode != LOCATION_PERMISSION || !confirmed) {
            return;
        }
        if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            readPhoneLocation();
        } else {
            showLocationResult("Location access was declined. Allow access and try again when ready.");
        }
    }

    private void readPhoneLocation() {
        boolean precise = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION);
        LocationManager manager = getSystemService(LocationManager.class);
        if (!manager.isLocationEnabled()) {
            showLocationResult("Phone location is off. Turn it on, then try again.");
            return;
        }
        String provider;
        if (manager.getProviders(true).contains(LocationManager.FUSED_PROVIDER)) {
            provider = LocationManager.FUSED_PROVIDER;
        } else if (precise && manager.getProviders(true).contains(LocationManager.GPS_PROVIDER)) {
            provider = LocationManager.GPS_PROVIDER;
        } else if (manager.getProviders(true).contains(LocationManager.NETWORK_PROVIDER)) {
            provider = LocationManager.NETWORK_PROVIDER;
        } else {
            showLocationResult("A location provider is unavailable. Try again when location is available.");
            return;
        }

        CancellationSignal request = new CancellationSignal();
        locationRequest = request;
        locationText.setText("Getting a current location…");
        locationTimeout = () -> {
            if (locationRequest == request) {
                showLocationResult("Could not get a fresh location. Try again.");
            }
        };
        handler.postDelayed(locationTimeout, LOCATION_TIMEOUT_MS);
        try {
            manager.getCurrentLocation(provider, request, getMainExecutor(), location -> {
                if (locationRequest == request) {
                    displayPosition(location, precise);
                }
            });
        } catch (SecurityException | IllegalArgumentException error) {
            showLocationResult("Could not read your location. Check your settings and try again.");
        }
    }

    private void displayPosition(Location location, boolean precise) {
        if (location == null || SystemClock.elapsedRealtime() - (location.getElapsedRealtimeNanos() / 1000000L)
                > LOCATION_TIMEOUT_MS) {
            showLocationResult("Could not get a fresh location. Try again.");
            return;
        }
        String coordinates = String.format(Locale.ROOT, "%.6f, %.6f",
                location.getLatitude(), location.getLongitude());
        String accuracy = location.hasAccuracy()
                ? String.format(Locale.ROOT, "Estimated accuracy %.0f m", location.getAccuracy())
                : "Accuracy unavailable";
        showLocationResult((precise ? "" : "Approximate location\n") + coordinates + "\n" + accuracy);
        confirmButton.setText("Refresh location");
        routeOrigin = location;
        if (routeButton != null) {
            routeButton.setEnabled(true);
            routeText.setText("Use this location to request possible driving routes.");
        }
    }

    private void showLocationResult(String message) {
        endLocationRequest();
        locationText.setText(message);
        confirmButton.setText("Try location again");
        confirmButton.setEnabled(true);
    }

    private void endLocationRequest() {
        if (locationTimeout != null) {
            handler.removeCallbacks(locationTimeout);
            locationTimeout = null;
        }
        if (locationRequest != null) {
            CancellationSignal request = locationRequest;
            locationRequest = null;
            request.cancel();
        }
    }

    @Override
    protected void onStop() {
        if (locationRequest != null) {
            showLocationResult("Location check paused. Try again when ready.");
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        endLocationRequest();
        clearRouteLookup();
        routeWorker.shutdownNow();
        linkWorker.shutdownNow();
        super.onDestroy();
    }
}
