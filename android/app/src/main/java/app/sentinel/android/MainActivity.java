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
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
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
import android.widget.Switch;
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
    private static final int INK = Color.rgb(20, 39, 53);
    private static final int ACCENT = Color.rgb(0, 99, 86);
    private static final int SCREEN = Color.rgb(235, 243, 246);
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
    private boolean tripStartPending;
    private boolean screenVisible;
    private int locationPermissionDestination;
    private int livePermissionRoute;
    private AlertDialog destinationPicker;
    private final ExecutorService searchWorker = Executors.newSingleThreadExecutor();
    private MapsLink.Destination destination;

    private ScrollView tripScroll;
    private LinearLayout monitoringCard;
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
    private boolean checkInBusy;
    private Button startMonitoring;
    private Button stopMonitoring;
    private List<RouteLine> liveRoutes = List.of();
    private final Runnable monitoringRefresh = this::refreshMonitoringPanel;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LiveRouteService.restoreInterrupted(this);
        createScreen();
        showShare(getIntent());
        if (state != null && state.containsKey("typed_destination")) {
            showDestination(new MapsLink.Destination(state.getString("typed_destination"),
                    state.getString("typed_coordinates"), null));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (destination != null && !Intent.ACTION_SEND.equals(getIntent().getAction())) {
            state.putString("typed_destination", destination.label);
            state.putString("typed_coordinates", destination.coordinates);
        }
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
        getWindow().setStatusBarColor(INK);
        getWindow().setNavigationBarColor(INK);
        tripScroll = new ScrollView(this);
        tripScroll.setFillViewport(true);
        tripScroll.setBackgroundColor(SCREEN);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        tripScroll.addView(content);
        setContentView(tripScroll);

        LinearLayout header = addCard(content, INK);
        TextView title = addText(header, "Sentinel", 28, true);
        title.setTextColor(Color.WHITE);
        title.setLetterSpacing(0.01f);

        LinearLayout destinationCard = addCard(content, Color.WHITE);
        addText(destinationCard, "Destination", 21, true);
        destinationText = addText(destinationCard, "", 16, false);

        confirmButton = addButton(destinationCard, "Confirm & start monitoring", ButtonStyle.PRIMARY,
                view -> confirmTrip());
        addButton(destinationCard, "Choose destination", ButtonStyle.SECONDARY, view -> {
            if (tripStartPending) {
                endLocationRequest();
                endAutomaticStart();
                clearRouteLookup();
                locationText.setText("Confirm the destination when ready.");
            }
            destinationPicker = DestinationPicker.show(this, searchWorker, selected -> {
                setIntent(new Intent(Intent.ACTION_MAIN));
                resetDestination();
                showDestination(selected);
            });
        });
        confirmButton.setEnabled(false);
        mapButton = addButton(destinationCard, "View destination in Maps", ButtonStyle.SECONDARY, view -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(destination.mapUrl())));
            } catch (android.content.ActivityNotFoundException error) {
                locationText.setText("No app could open the destination map.");
            }
        });
        mapButton.setVisibility(View.GONE);

        TextView locationHeading = addText(destinationCard, "Your current location", 15, true);
        locationHeading.setPadding(0, dp(12), 0, 0);
        locationText = addText(destinationCard, "", 15, false);

        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            addTripControls(content);
        }
    }

    private void addTripControls(LinearLayout content) {
        LinearLayout routesCard = addCard(content, Color.WHITE);
        addText(routesCard, "Driving routes", 21, true);
        routeText = addText(routesCard, "", 15, false);
        routeButton = addButton(routesCard, "Get driving routes", ButtonStyle.PRIMARY,
                view -> getDrivingRoutes());
        routeButton.setEnabled(false);
        addButton(routesCard, "Pair routing backend", ButtonStyle.SECONDARY,
                view -> pairRoutingBackend());

        monitoringCard = addCard(content, Color.WHITE);
        addMonitoringControls(monitoringCard);

        LinearLayout testCard = addCard(content, Color.WHITE);
        LinearLayout testPanel = new LinearLayout(this);
        testPanel.setOrientation(LinearLayout.VERTICAL);
        testPanel.setVisibility(View.GONE);
        addButton(testCard, "Show test tools", ButtonStyle.SECONDARY, view -> {
            boolean expand = testPanel.getVisibility() != View.VISIBLE;
            testPanel.setVisibility(expand ? View.VISIBLE : View.GONE);
            ((Button) view).setText(expand ? "Hide test tools" : "Show test tools");
        });
        testCard.addView(testPanel);

        addButton(testPanel, "Send test notification", ButtonStyle.SECONDARY,
                view -> requestTestNotification());
        notificationText = addText(testPanel, "", 14, false);
        addButton(testPanel, "Start locked-screen test", ButtonStyle.SECONDARY,
                view -> requestLockedTest());
        lockedTestText = addText(testPanel,
                "Uses a pretend trip. No destination or GPS reading is needed.", 14, false);
    }

    private LinearLayout addCard(LinearLayout parent, int color) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(rounded(color, 18));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(12);
        parent.addView(card, layout);
        return card;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    private enum ButtonStyle {
        PRIMARY, SECONDARY, STOP
    }

    private Button addButton(LinearLayout parent, String label, ButtonStyle style,
                             View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        int enabledFill = style == ButtonStyle.PRIMARY ? ACCENT
                : style == ButtonStyle.STOP ? Color.rgb(252, 234, 231) : SCREEN;
        int enabledText = style == ButtonStyle.PRIMARY ? Color.WHITE
                : style == ButtonStyle.STOP ? Color.rgb(121, 34, 32) : INK;
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] { -android.R.attr.state_enabled }, rounded(SCREEN, 12));
        background.addState(new int[] {}, rounded(enabledFill, 12));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2637474F), background, null));
        button.setTextColor(new ColorStateList(
                new int[][] { { -android.R.attr.state_enabled }, {} },
                new int[] { Color.rgb(83, 102, 112), enabledText }));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(6);
        parent.addView(button, layout);
        button.setOnClickListener(action);
        return button;
    }

    private static final String ROUTING_SETTINGS = "local_routing";
    private static final String PAIRING_CODE = "pairing_code";
    private static final String BACKEND_URL = "hosted_origin";

    private void confirmTrip() {
        if (destination == null || tripStartPending || LiveRouteService.state().active) {
            return;
        }
        if (routeButton != null && getSharedPreferences(ROUTING_SETTINGS, MODE_PRIVATE)
                .getString(PAIRING_CODE, null) == null) {
            routeText.setText("Pair your routing backend, then confirm your destination.");
            pairRoutingBackend();
            return;
        }
        confirmed = true;
        tripStartPending = routeButton != null;
        requestPhoneLocation();
    }

    private void endAutomaticStart() {
        tripStartPending = false;
        if (confirmButton != null) {
            confirmButton.setText("Confirm & start monitoring");
            confirmButton.setEnabled(destination != null && locationRequest == null
                    && !LiveRouteService.state().active);
        }
    }

    private void getDrivingRoutes() {
        if (routeOrigin == null || !confirmed || destination == null) {
            return;
        }
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                && !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            clearRouteLookup();
            endAutomaticStart();
            routeText.setText("Allow location access, then confirm your destination again.");
            return;
        }
        long ageNanos = SystemClock.elapsedRealtimeNanos() - routeOrigin.getElapsedRealtimeNanos();
        if (ageNanos > 60_000_000_000L) {
            clearRouteLookup();
            endAutomaticStart();
            routeText.setText("Confirm your destination again to refresh your starting point.");
            return;
        }

        SharedPreferences prefs = getSharedPreferences(ROUTING_SETTINGS, MODE_PRIVATE);
        String pairingCode = prefs.getString(PAIRING_CODE, null);
        if (pairingCode == null) {
            endAutomaticStart();
            pairRoutingBackend();
            return;
        }
        fetchRoutes(prefs.getString(BACKEND_URL, ""), pairingCode);
    }

    private void pairRoutingBackend() {
        SharedPreferences prefs = getSharedPreferences(ROUTING_SETTINGS, MODE_PRIVATE);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), dp(4), dp(20), dp(4));

        EditText server = new EditText(this);
        server.setHint("Hosted server URL (blank for USB)");
        server.setSingleLine(true);
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(prefs.getString(BACKEND_URL, ""));
        fields.addView(server);

        EditText input = new EditText(this);
        input.setHint("Phone pairing code");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setSaveEnabled(false);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setFilters(new InputFilter[] { new InputFilter.LengthFilter(100) });
        fields.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Pair routing backend")
                .setMessage("Enter the server URL and its pairing code once. Leave the URL blank for USB.")
                .setView(fields)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Forget pairing", (ignored, button) -> {
                    prefs.edit().remove(PAIRING_CODE).remove(BACKEND_URL).apply();
                    routeText.setText("Pair with a routing backend before getting driving routes.");
                })
                .setPositiveButton("Save", null)
                .create();
        dialog.setOnDismissListener(ignored -> input.getText().clear());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String url;
            try {
                url = RoutesBackend.hostedOrigin(server.getText().toString());
            } catch (IllegalArgumentException error) {
                server.setError("Use the HTTPS address from Render or Cloud Run.");
                return;
            }
            String code = input.getText().toString().trim();
            if (!code.matches("[A-Za-z0-9_-]{43}")) {
                input.setError("Enter the 43-character phone pairing code for this server.");
                return;
            }
            prefs.edit().putString(PAIRING_CODE, code).putString(BACKEND_URL, url).apply();
            dialog.dismiss();
            routeText.setText(url.isEmpty() ? "USB backend paired." : "Hosted backend paired.");
        });
    }

    private void fetchRoutes(String hostedOrigin, String pairingCode) {
        int version = ++routeVersion;
        Location origin = routeOrigin;
        MapsLink.Destination confirmedDestination = destination;
        liveRoutes = List.of();
        showMonitoringStatus();
        routeButton.setEnabled(false);
        routeText.setText(hostedOrigin.isEmpty() ? "Asking Google Maps for possible routes…"
                : "Getting routes. A free server may take about a minute to wake up.");

        pendingRoutes = routeWorker.submit(() -> {
            RoutesBackend.Result result;
            try {
                result = RoutesBackend.find(
                        hostedOrigin, pairingCode, origin.getLatitude(), origin.getLongitude(), confirmedDestination);
            } catch (RoutesBackend.RequestFailure error) {
                result = new RoutesBackend.Result(error.getMessage(), List.of());
            } catch (IOException error) {
                result = new RoutesBackend.Result(
                        hostedOrigin.isEmpty()
                                ? "Could not reach the PC backend. Check that it is running and USB is set up."
                                : "Could not reach the hosted backend. Check internet access and the server URL, then retry.",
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
                    if (tripStartPending && screenVisible && !liveRoutes.isEmpty()) {
                        requestLiveMonitoring();
                    } else {
                        endAutomaticStart();
                        showMonitoringStatus();
                    }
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
        addText(content, "Live monitoring", 21, true);
        monitoringStatus = addText(content, "Monitoring is off.", 16, false);
        monitoringStatus.setPadding(dp(12), dp(10), dp(12), dp(10));
        monitoringStatus.setBackground(rounded(SCREEN, 12));
        startMonitoring = addButton(content, "Start monitoring", ButtonStyle.PRIMARY,
                view -> requestLiveMonitoring());
        startMonitoring.setEnabled(false);
        stopMonitoring = addButton(content, "Stop monitoring", ButtonStyle.STOP, view -> {
            LiveRouteService.stop(this);
            monitoringFeedback.setText("");
            showMonitoringStatus();
        });
        stopMonitoring.setVisibility(View.GONE);

        addButton(content, "Monitoring settings", ButtonStyle.SECONDARY,
                view -> showMonitoringSettings());
        addButton(content, "Trip summary", ButtonStyle.SECONDARY, view ->
                new AlertDialog.Builder(this).setTitle("Trip summary")
                        .setMessage(LiveRouteService.tripSummary())
                        .setPositiveButton("Done", null).show());
        addButton(content, "Share a check-in", ButtonStyle.SECONDARY, view -> previewCheckIn());
        addButton(content, "End check-in link", ButtonStyle.SECONDARY,
                view -> requestCheckIn(0, 0, 0, 0, true));
        monitoringFeedback = addText(content, "", 15, false);
    }

    private void previewCheckIn() {
        Location fix = LiveRouteService.recentPosition();
        if (fix == null || !fix.hasAccuracy() || fix.getAccuracy() > 100) {
            monitoringFeedback.setText("Wait for a fresh GPS reading before sharing.");
            return;
        }
        double latitude = Math.round(fix.getLatitude() * 100_000) / 100_000.0;
        double longitude = Math.round(fix.getLongitude() * 100_000) / 100_000.0;
        double accuracy = Math.ceil(fix.getAccuracy());
        long capturedAt = fix.getTime();
        String time = java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.MEDIUM, java.text.DateFormat.MEDIUM)
                .format(new java.util.Date(capturedAt));
        new AlertDialog.Builder(this)
                .setTitle("Share one location")
                .setMessage(String.format(Locale.ROOT,
                        "%.5f, %.5f\n%s · about %.0f m accuracy\n\n"
                                + "Anyone with the link can view this point for 10 minutes. "
                                + "Your location will not update. You can end the link here.",
                        latitude, longitude, time, accuracy))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create and share link",
                        (dialog, which) -> requestCheckIn(latitude, longitude, capturedAt, accuracy, false))
                .show();
    }

    private void requestCheckIn(double latitude, double longitude, long capturedAt,
                                double accuracy, boolean end) {
        if (checkInBusy) {
            return;
        }
        SharedPreferences saved = getSharedPreferences(ROUTING_SETTINGS, MODE_PRIVATE);
        String origin = saved.getString(BACKEND_URL, "");
        String pairing = saved.getString(PAIRING_CODE, "");
        if (origin.isEmpty() || pairing.isEmpty()) {
            monitoringFeedback.setText("Pair with the hosted backend before using check-in sharing.");
            return;
        }
        checkInBusy = true;
        monitoringFeedback.setText(end ? "Ending check-in link…" : "Creating a check-in link…");
        routeWorker.submit(() -> {
            try {
                if (end) {
                    CheckInClient.end(origin, pairing);
                    runOnUiThread(() -> finishCheckIn("Check-in link ended.", null));
                } else {
                    String link = CheckInClient.create(origin, pairing, latitude, longitude, capturedAt, accuracy);
                    runOnUiThread(() -> finishCheckIn("Check-in link expires in 10 minutes.", link));
                }
            } catch (IOException | JSONException | IllegalArgumentException error) {
                String message = error.getMessage();
                if (message == null || !message.startsWith("Sentinel")
                        && !message.startsWith("Your hosted") && !message.startsWith("Pair with")
                        && !message.startsWith("The location")) {
                    message = "Check-in sharing is unavailable. Try again with an internet connection.";
                }
                String feedback = message;
                runOnUiThread(() -> finishCheckIn(feedback, null));
            }
        });
    }

    private void finishCheckIn(String message, String link) {
        checkInBusy = false;
        if (isDestroyed()) {
            return;
        }
        monitoringFeedback.setText(message);
        if (link != null && hasWindowFocus()) {
            Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "I shared a Sentinel check-in with you: " + link);
            startActivity(Intent.createChooser(share, "Share Sentinel check-in"));
        } else if (link != null) {
            monitoringFeedback.setText("Reopen Sentinel to create a share link. The previous link expires in 10 minutes.");
        }
    }

    private void requestLiveMonitoring() {
        if (liveRoutes.isEmpty() || LiveRouteService.state().active || !screenVisible) {
            endAutomaticStart();
            return;
        }
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            livePermissionRoute = routeVersion;
            requestPermissions(new String[] {
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
            }, LIVE_LOCATION_PERMISSION);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            livePermissionRoute = routeVersion;
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS },
                    LIVE_NOTIFICATION_PERMISSION);
            return;
        }

        LiveSettings settings = LiveSettings.load(this);
        if (!LiveRouteService.prepareNotifications(getSystemService(NotificationManager.class), settings)) {
            endAutomaticStart();
            monitoringFeedback.setText("Enable live monitoring notifications in Android settings and try again.");
            return;
        }
        monitoringFeedback.setText("");
        LiveRouteService.start(this, liveRoutes, settings);
        endAutomaticStart();
        showMonitoringStatus();
        if (LiveRouteService.state().active) {
            tripScroll.post(() -> tripScroll.smoothScrollTo(0, monitoringCard.getTop()));
        }
    }

    private void showMonitoringStatus() {
        if (monitoringStatus == null) {
            return;
        }
        LiveRouteService.State state = LiveRouteService.state();
        String text = state.message;
        if (state.active) {
            text += "\n" + state.routeCount + (state.routeCount == 1 ? " expected route" : " expected routes")
                    + " · " + state.readingCount
                    + (state.readingCount == 1 ? " GPS reading" : " GPS readings");
            long age = LiveRouteService.lastReadingAgeMs();
            if (age >= 0) {
                text += "\nLast GPS update " + NudgeDetails.duration(age / 1_000) + " ago";
            }
        }
        if (!text.contentEquals(monitoringStatus.getText())) {
            monitoringStatus.setText(text);
        }
        startMonitoring.setVisibility(state.active ? View.GONE : View.VISIBLE);
        startMonitoring.setEnabled(!liveRoutes.isEmpty());
        stopMonitoring.setVisibility(state.active ? View.VISIBLE : View.GONE);
        confirmButton.setEnabled(destination != null && !state.active
                && !tripStartPending && locationRequest == null);
    }

    private void showMonitoringSettings() {
        LiveSettings saved = LiveSettings.load(this);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), dp(4), dp(20), dp(4));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        TextView feedback = addText(fields, "Changes apply to the next trip.", 14, false);

        Switch offRouteNudge = addSwitch(fields, "Off-route nudge", saved.offRouteNudge);
        EditText wait = addNumber(fields, "Off-route wait (seconds)", saved.offRouteSeconds);
        EditText margin = addNumber(fields, "Route margin (metres)", saved.marginMetres);
        EditText recovery = addNumber(fields, "Back near route to reset (seconds)", saved.recoverySeconds);
        Switch directionNudge = addSwitch(fields, "Possible turnaround (experimental)", saved.directionNudge);

        Switch longStopNudge = addSwitch(fields, "Long-stop nudge", saved.longStopNudge);
        EditText stopWait = addNumber(fields, "Long-stop wait (seconds)", saved.longStopSeconds);

        Switch gapNudge = addSwitch(fields, "Missing GPS nudge", saved.gapNudge);
        EditText gap = addNumber(fields, "Missing GPS wait (seconds)", saved.gapSeconds);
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
                        number(stopWait), offRouteNudge.isChecked(), gapNudge.isChecked(),
                        longStopNudge.isChecked(), directionNudge.isChecked()).save(this);
                dialog.dismiss();
            } catch (NumberFormatException error) {
                feedback.setText("Enter a whole number in every field.");
            } catch (IllegalArgumentException error) {
                feedback.setText(error.getMessage());
            }
        });
    }

    private Switch addSwitch(LinearLayout parent, String label, boolean checked) {
        Switch control = new Switch(this);
        control.setText(label);
        control.setTextColor(INK);
        control.setTextSize(16);
        control.setMinHeight(dp(48));
        control.setChecked(checked);
        parent.addView(control, new LinearLayout.LayoutParams(-1, -2));
        return control;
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
            lockedTestText.setText("Could not start the test. Keep Sentinel open and try again.");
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
                channelId, "Sentinel tests", NotificationManager.IMPORTANCE_DEFAULT));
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
                    .setContentTitle("Sentinel test notification")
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
        text.setTextColor(INK);
        text.setLineSpacing(dp(2), 1f);
        if (bold && size >= 20) {
            text.setAccessibilityHeading(true);
        }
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

    private int resetDestination() {
        int version = ++shareVersion;
        if (destinationPicker != null) {
            destinationPicker.dismiss();
            destinationPicker = null;
        }
        if (pendingLink != null) {
            pendingLink.cancel(true);
        }
        endLocationRequest();
        confirmed = false;
        destination = null;
        endAutomaticStart();
        clearRouteLookup();
        mapButton.setVisibility(View.GONE);
        locationText.setText("Available after you confirm a destination.");
        return version;
    }

    private void showDestination(MapsLink.Destination selected) {
        destination = selected;
        destinationText.setText(selected.coordinates == null ? selected.label
                : selected.label + "\n" + selected.coordinates);
        mapButton.setVisibility(View.VISIBLE);
        endAutomaticStart();
    }

    private void showShare(Intent intent) {
        int version = resetDestination();
        if (!Intent.ACTION_SEND.equals(intent.getAction())) {
            destinationText.setText("Choose a destination here or share one from Google Maps.");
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
                        showDestination(result);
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
                && (tripStartPending || !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION))) {
            locationPermissionDestination = shareVersion;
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
        if ((requestCode == LIVE_LOCATION_PERMISSION || requestCode == LIVE_NOTIFICATION_PERMISSION)
                && livePermissionRoute != routeVersion) {
            return;
        }
        if (requestCode == LIVE_LOCATION_PERMISSION) {
            if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
                requestLiveMonitoring();
            } else {
                endAutomaticStart();
                monitoringFeedback.setText("Enable precise location for Sentinel in Android settings.");
            }
            return;
        }
        if (requestCode == LIVE_NOTIFICATION_PERMISSION) {
            if (hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
                requestLiveMonitoring();
            } else {
                endAutomaticStart();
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
        if (requestCode != LOCATION_PERMISSION || !confirmed || locationPermissionDestination != shareVersion
                || !screenVisible) {
            return;
        }
        if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                || (!tripStartPending && hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION))) {
            readPhoneLocation();
        } else if (hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            showLocationResult("Choose Precise location to start route monitoring.");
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
        endLocationRequest();
        locationText.setText((precise ? "" : "Approximate location\n") + coordinates + "\n" + accuracy);
        routeOrigin = location;
        if (routeButton != null) {
            routeButton.setEnabled(true);
            routeText.setText("Use this location to request possible driving routes.");
        }
        if (tripStartPending && screenVisible) {
            getDrivingRoutes();
        } else {
            endAutomaticStart();
        }
    }

    private void showLocationResult(String message) {
        endLocationRequest();
        locationText.setText(message);
        endAutomaticStart();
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
    protected void onStart() {
        super.onStart();
        screenVisible = true;
    }

    @Override
    protected void onStop() {
        screenVisible = false;
        livePermissionRoute = -1;
        locationPermissionDestination = -1;
        endAutomaticStart();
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
        if (destinationPicker != null) {
            destinationPicker.dismiss();
        }
        searchWorker.shutdownNow();
        linkWorker.shutdownNow();
        super.onDestroy();
    }
}
