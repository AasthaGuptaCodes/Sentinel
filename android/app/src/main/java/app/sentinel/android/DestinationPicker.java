package app.sentinel.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.location.Address;
import android.location.Geocoder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

final class DestinationPicker {
    private static final String NO_MATCH = "No match found. Add a city or enter latitude, longitude.";

    static AlertDialog show(Activity activity, Executor worker, Consumer<MapsLink.Destination> selected) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        content.setPadding(padding, 0, padding, padding);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);

        EditText query = new EditText(activity);
        query.setHint("Place and city, address, or coordinates");
        query.setSingleLine(true);
        query.setFilters(new InputFilter[] {new InputFilter.LengthFilter(200)});
        content.addView(query);
        TextView status = new TextView(activity);
        content.addView(status);
        LinearLayout results = new LinearLayout(activity);
        results.setOrientation(LinearLayout.VERTICAL);
        content.addView(results);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Choose destination")
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Search", null)
                .create();
        Handler clock = new Handler(Looper.getMainLooper());
        dialog.show();
        Button search = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        dialog.setOnDismissListener(ignored -> clock.removeCallbacksAndMessages(null));
        search.setOnClickListener(view -> {
            String text = query.getText().toString().trim();
            if (text.isEmpty()) {
                query.setError("Enter a place, address, or coordinates.");
                return;
            }
            results.removeAllViews();
            MapsLink.Destination pin = MapsLink.fromCoordinates(text);
            if (pin != null) {
                dialog.dismiss();
                selected.accept(pin);
                return;
            }
            if (!Geocoder.isPresent()) {
                status.setText("Address search is unavailable on this phone. Enter coordinates or share from Maps.");
                return;
            }

            search.setEnabled(false);
            query.setEnabled(false);
            status.setText("Searching…");
            Runnable timeout = () -> {
                search.setEnabled(true);
                query.setEnabled(true);
                status.setText("Search timed out. Try again or enter coordinates.");
            };
            clock.postDelayed(timeout, 12_000);
            Consumer<List<Address>> receive = matches -> activity.runOnUiThread(() -> {
                if (!dialog.isShowing() || !clock.hasCallbacks(timeout)) {
                    return;
                }
                clock.removeCallbacks(timeout);
                search.setEnabled(true);
                query.setEnabled(true);
                results.removeAllViews();
                for (Address address : matches) {
                    if (!address.hasLatitude() || !address.hasLongitude()) {
                        continue;
                    }
                    String coordinates = String.format(Locale.ROOT, "%.6f, %.6f",
                            address.getLatitude(), address.getLongitude());
                    if (MapsLink.fromCoordinates(coordinates) == null) {
                        continue;
                    }
                    String line = address.getAddressLine(0);
                    String label = line == null || line.trim().isEmpty() ? "Destination pin" : line;
                    MapsLink.Destination destination = new MapsLink.Destination(label, coordinates, null);
                    Button match = new Button(activity);
                    match.setAllCaps(false);
                    match.setText(label + "\n" + coordinates);
                    results.addView(match, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    match.setOnClickListener(ignored -> {
                        dialog.dismiss();
                        selected.accept(destination);
                    });
                }
                status.setText(results.getChildCount() == 0 ? NO_MATCH : "Choose the correct match.");
            });
            search(activity, worker, text, receive);
        });
        return dialog;
    }

    @SuppressWarnings("deprecation")
    private static void search(Activity activity, Executor worker, String text,
                               Consumer<List<Address>> receive) {
        Geocoder geocoder = new Geocoder(activity, Locale.getDefault());
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                geocoder.getFromLocationName(text, 5, new Geocoder.GeocodeListener() {
                    @Override
                    public void onGeocode(List<Address> matches) {
                        receive.accept(matches);
                    }

                    @Override
                    public void onError(String message) {
                        receive.accept(List.of());
                    }
                });
            } catch (RuntimeException error) {
                receive.accept(List.of());
            }
        } else {
            worker.execute(() -> {
                try {
                    List<Address> matches = geocoder.getFromLocationName(text, 5);
                    receive.accept(matches == null ? List.of() : matches);
                } catch (IOException | RuntimeException error) {
                    receive.accept(List.of());
                }
            });
        }
    }
}
