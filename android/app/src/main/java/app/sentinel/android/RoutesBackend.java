package app.sentinel.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class RoutesBackend {
    private static final String USB_ORIGIN = "http://127.0.0.1:8765";
    private static final int MAX_RESPONSE_BYTES = 1_048_576;

    static String hostedOrigin(String input) {
        String value = input.trim();
        if (value.isEmpty()) {
            return "";
        }
        URI uri = URI.create(value);
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null
                || uri.getPort() != -1 || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) {
            throw new IllegalArgumentException("Use the hosted service's HTTPS origin.");
        }
        host = host.toLowerCase(Locale.ROOT);
        boolean cloudRun = host.endsWith(".run.app") && !host.equals("run.app");
        boolean render = host.endsWith(".onrender.com") && !host.equals("onrender.com");
        if (!cloudRun && !render) {
            throw new IllegalArgumentException("Use the HTTPS address from Render or Cloud Run.");
        }
        return "https://" + host;
    }

    static Result find(String hostedOrigin, String pairingCode, double latitude, double longitude,
                       MapsLink.Destination destination) throws IOException, JSONException {
        String verifiedOrigin = hostedOrigin(hostedOrigin);
        boolean usb = verifiedOrigin.isEmpty();
        URL url = new URL((usb ? USB_ORIGIN : verifiedOrigin) + "/routes");
        HttpURLConnection connection = (HttpURLConnection)
                (usb ? url.openConnection(Proxy.NO_PROXY) : url.openConnection());
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(usb ? 20000 : 90000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Authorization", "Bearer " + pairingCode);
            byte[] body = request(latitude, longitude, destination).toString()
                    .getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }

            int status = connection.getResponseCode();
            if (status != 200) {
                // Finish the small error response before disconnecting from the local server.
                try (InputStream error = connection.getErrorStream()) {
                    if (error != null) {
                        byte[] discard = new byte[1024];
                        for (int remaining = 4096; remaining > 0; ) {
                            int count = error.read(discard, 0, Math.min(discard.length, remaining));
                            if (count == -1) {
                                break;
                            }
                            remaining -= count;
                        }
                    }
                } catch (IOException ignored) {
                    // The HTTP status is enough to show the appropriate message.
                }
            }
            if (status == 401) {
                throw new RequestFailure("Pairing code was rejected. Tap Pair routing backend to update it.");
            }
            if (status == 429) {
                throw new RequestFailure("Too many route lookups. Wait a minute and try again.");
            }
            if (!usb && (status == 502 || status == 503 || status == 504)) {
                throw new RequestFailure("The hosted backend or Google Maps is unavailable. Try again shortly.");
            }
            if (status == 422) {
                throw new RequestFailure("The backend could not use these locations. Check the destination.");
            }
            if (status != 200) {
                throw new RequestFailure("Routes unavailable (HTTP " + status + "). Check the backend on your PC.");
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream result = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (result.size() + count > MAX_RESPONSE_BYTES) {
                        throw new IOException("Unexpectedly large route response.");
                    }
                    result.write(buffer, 0, count);
                }
                return parse(new JSONObject(new String(result.toByteArray(), StandardCharsets.UTF_8)));
            }
        } finally {
            connection.disconnect();
        }
    }

    static JSONObject request(double latitude, double longitude, MapsLink.Destination destination)
            throws JSONException {
        JSONObject endpoint;
        if (destination.placeId != null) {
            endpoint = new JSONObject().put("kind", "place_id").put("place_id", destination.placeId);
        } else if (destination.coordinates != null) {
            String[] point = destination.coordinates.split(",\\s*", 2);
            endpoint = coordinates(Double.parseDouble(point[0]), Double.parseDouble(point[1]))
                    .put("kind", "coordinates");
        } else {
            endpoint = new JSONObject().put("kind", "address").put("address", destination.label);
        }
        return new JSONObject().put("origin", coordinates(latitude, longitude))
                .put("destination", endpoint);
    }

    private static JSONObject coordinates(double latitude, double longitude) throws JSONException {
        return new JSONObject().put("latitude", latitude).put("longitude", longitude);
    }

    static Result parse(JSONObject result) throws JSONException {
        JSONArray routes = result.getJSONArray("routes");
        if (routes.length() == 0) {
            return new Result("Google Maps returned no driving route for these locations.", List.of());
        }
        if (routes.length() > 4) {
            throw new JSONException("Unexpected number of routes.");
        }

        List<RouteLine> lines = new ArrayList<>();
        StringBuilder text = new StringBuilder("Google Maps");
        int alternate = 0;
        for (int index = 0; index < routes.length(); index++) {
            JSONObject route = routes.getJSONObject(index);
            lines.add(RouteLine.decode(route.getString("encoded_polyline")));
            String name = "alternate".equals(route.getString("kind"))
                    ? "Alternate " + ++alternate : "Suggested route";
            long minutes = Math.max(1, Math.round(route.getDouble("duration_seconds") / 60));
            text.append(String.format(Locale.getDefault(), "\n%s · %.2f km · about %d min",
                    name, route.getInt("distance_meters") / 1000.0, minutes));
        }
        return new Result(text.toString(), lines);
    }

    static final class Result {
        final String summary;
        final List<RouteLine> lines;

        Result(String summary, List<RouteLine> lines) {
            this.summary = summary;
            this.lines = List.copyOf(lines);
        }
    }

    static final class RequestFailure extends IOException {
        RequestFailure(String message) {
            super(message);
        }
    }
}
