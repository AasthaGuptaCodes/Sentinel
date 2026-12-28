package app.sentinel.android;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

final class CheckInClient {
    static String create(String origin, String pairing, double latitude, double longitude,
                         long capturedAt, double accuracy) throws IOException, JSONException {
        JSONObject data = new JSONObject().put("latitude", latitude).put("longitude", longitude)
                .put("captured_at_ms", capturedAt).put("accuracy_m", accuracy);
        JSONObject result = request(origin, pairing, "POST", data);
        String token = result.getString("token");
        if (!token.matches("[A-Za-z0-9_-]{43}")) {
            throw new IOException("Sentinel could not read the check-in link.");
        }
        return origin + "/check-in#" + token;
    }

    static void end(String origin, String pairing) throws IOException, JSONException {
        request(origin, pairing, "DELETE", null);
    }

    private static JSONObject request(String origin, String pairing, String method, JSONObject body)
            throws IOException, JSONException {
        String hosted = RoutesBackend.hostedOrigin(origin);
        if (hosted.isEmpty()) {
            throw new IOException("Pair with a hosted backend to share a check-in.");
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(hosted + "/check-ins").openConnection();
        try {
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(90_000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Authorization", "Bearer " + pairing);
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(bytes);
                }
            }
            int status = connection.getResponseCode();
            if (status == 204 && body == null) {
                return new JSONObject();
            }
            if (status == 404 || status == 405) {
                throw new IOException("Your hosted backend needs the check-in update.");
            }
            if (status == 401) {
                throw new IOException("Pair with your hosted backend again.");
            }
            if (status == 422) {
                throw new IOException("The location is too old. Preview a new check-in.");
            }
            if (status != 200 || body == null) {
                throw new IOException("Sentinel could not reach check-in sharing. Try again.");
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] chunk = new byte[1024];
                int count;
                while ((count = input.read(chunk)) != -1) {
                    if (bytes.size() + count > 4096) {
                        throw new IOException("Unexpected check-in response.");
                    }
                    bytes.write(chunk, 0, count);
                }
                return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }
}
