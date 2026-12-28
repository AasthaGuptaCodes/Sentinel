package app.sentinel.android;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.Date;

/** A private screen opened by an individual nudge notification. */
public final class NudgeDetailActivity extends Activity {
    private static final String TITLE = "nudge_title";
    private static final String REASON = "nudge_reason";
    private static final String SENT_AT = "nudge_sent_at";
    private static final String LAST_GPS = "nudge_last_gps";
    private static final String GPS_AGE = "nudge_gps_age";
    private static final String SIMULATED = "nudge_simulated";
    private static final int INK = Color.rgb(20, 39, 53);
    private static final int SCREEN = Color.rgb(235, 243, 246);

    static PendingIntent open(Context context, int notificationId, NudgeDetails details) {
        Intent intent = new Intent(context, NudgeDetailActivity.class)
                .setIdentifier("nudge:" + notificationId + ":" + details.sentAtMillis)
                .putExtra(TITLE, details.title)
                .putExtra(REASON, details.reason)
                .putExtra(SENT_AT, details.sentAtMillis)
                .putExtra(LAST_GPS, details.lastGpsAtMillis)
                .putExtra(GPS_AGE, details.gpsAgeMillis)
                .putExtra(SIMULATED, details.simulated);
        return PendingIntent.getActivity(context, notificationId, intent,
                PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(INK);
        getWindow().setNavigationBarColor(INK);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(SCREEN);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(20), dp(16), dp(24));
        scroll.addView(body);
        setContentView(scroll);

        Intent intent = getIntent();
        String title = intent.getStringExtra(TITLE);
        String reason = intent.getStringExtra(REASON);
        long sentAt = intent.getLongExtra(SENT_AT, -1);
        if (title == null || reason == null || sentAt < 0) {
            addText(body, "Nudge details are unavailable.", 21, true);
        } else {
            addText(body, title, 27, true);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(16), dp(16), dp(16), dp(8));
            GradientDrawable surface = new GradientDrawable();
            surface.setColor(Color.WHITE);
            surface.setCornerRadius(dp(18));
            card.setBackground(surface);
            body.addView(card);

            addText(card, "Why you got this nudge", 18, true);
            addText(card, reason, 16, false);
            addText(card, "Last GPS update before the nudge", 18, true);
            addText(card, gpsText(intent), 16, false);
            addText(card, "Nudge sent", 18, true);
            addText(card, timestamp(sentAt), 16, false);
        }

        Button openApp = new Button(this);
        openApp.setText("Open Sentinel");
        openApp.setAllCaps(false);
        openApp.setMinHeight(dp(48));
        openApp.setOnClickListener(view -> {
            startActivity(new Intent(this, MainActivity.class).addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            finish();
        });
        LinearLayout.LayoutParams buttonLayout = new LinearLayout.LayoutParams(-1, -2);
        buttonLayout.topMargin = dp(12);
        body.addView(openApp, buttonLayout);
    }

    private String gpsText(Intent intent) {
        long lastGps = intent.getLongExtra(LAST_GPS, -1);
        long age = intent.getLongExtra(GPS_AGE, -1);
        if (lastGps < 0 || age < 0) {
            return "Sentinel had received no usable GPS reading for this trip.";
        }
        String source = intent.getBooleanExtra(SIMULATED, false) ? "Simulated reading\n" : "";
        String relative = age < 1000 ? "Less than a second" : NudgeDetails.duration(age / 1000);
        return source + timestamp(lastGps) + "\n" + relative + " before this nudge.";
    }

    private static String timestamp(long value) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
                .format(new Date(value));
    }

    private void addText(LinearLayout body, String value, int size, boolean heading) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(INK);
        text.setLineSpacing(dp(2), 1);
        if (heading) {
            text.setTypeface(null, Typeface.BOLD);
            text.setAccessibilityHeading(true);
        }
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(heading ? 6 : 16);
        body.addView(text, layout);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
