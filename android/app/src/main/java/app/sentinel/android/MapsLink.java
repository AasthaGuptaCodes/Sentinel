package app.sentinel.android;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class MapsLink {
    private static final Pattern URL = Pattern.compile("https://[^\\s<>\"\\p{Cntrl}]+");
    private static final String NUMBER = "([+-]?\\d{1,3}(?:\\.\\d+)?)";
    private static final Pattern COORDINATES = Pattern.compile(NUMBER + "\\s*,\\s*" + NUMBER);
    private static final Pattern PLACEMARK = Pattern.compile("!3d" + NUMBER + "!4d" + NUMBER + "(?=!|$)");
    private static final Set<String> MAP_HOSTS = Set.of("www.google.com", "maps.google.com");
    private static final String SHORT_HOST = "maps.app.goo.gl";

    static final class Destination {
        final String label;
        final String coordinates;
        final String placeId;

        Destination(String label, String coordinates, String placeId) {
            this.label = label;
            this.coordinates = coordinates;
            this.placeId = placeId;
        }

        String mapUrl() {
            String query = coordinates != null ? coordinates : label;
            String url = "https://www.google.com/maps/search/?api=1&query=" + encode(query);
            return placeId == null ? url : url + "&query_place_id=" + encode(placeId);
        }
    }

    static Destination fromCoordinates(String text) {
        String point = coordinates(text);
        return point == null ? null : new Destination("Destination pin", point, null);
    }

    static Destination fromSharedText(String text) throws IOException {
        URI uri = extract(text);
        for (int redirects = 0; redirects <= 3; redirects++) {
            if (!SHORT_HOST.equals(host(uri))) {
                return parse(uri);
            }
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            try {
                connection.setRequestMethod("HEAD");
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                int status = connection.getResponseCode();
                String next = connection.getHeaderField("Location");
                if (status < 300 || status >= 400 || next == null) {
                    throw new IOException("The short link did not open.");
                }
                uri = uri.resolve(next);
                requireMapsUrl(uri);
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many redirects.");
    }

    static URI extract(String text) {
        if (text == null || text.length() > 14000) {
            throw unreadable();
        }
        LinkedHashSet<URI> links = new LinkedHashSet<>();
        Matcher matcher = URL.matcher(text);
        while (matcher.find()) {
            URI uri = URI.create(matcher.group());
            if (MAP_HOSTS.contains(host(uri)) || SHORT_HOST.equals(host(uri))) {
                requireMapsUrl(uri);
                links.add(uri);
            }
        }
        if (links.size() != 1) {
            throw unreadable();
        }
        return links.iterator().next();
    }

    static Destination parse(URI uri) {
        requireMapsUrl(uri);
        String path = uri.getRawPath();

        if ("1".equals(parameter(uri, "api"))) {
            String action = path.replaceAll("/+$", "");
            if (action.equals("/maps/dir")) {
                return describe(parameter(uri, "destination"), parameter(uri, "destination_place_id"));
            }
            if (action.equals("/maps/search")) {
                return describe(parameter(uri, "query"), parameter(uri, "query_place_id"));
            }
        }

        if (path.startsWith("/maps/place/")) {
            String label = decode(path.substring("/maps/place/".length()).split("/", 2)[0]);
            return describe(label, null);
        }

        if (path.startsWith("/maps/dir/")) {
            return parseDirections(path.substring("/maps/dir/".length()));
        }
        throw unreadable();
    }

    private static Destination parseDirections(String path) {
        List<String> points = new ArrayList<>();
        String data = "";
        for (String segment : path.split("/", -1)) {
            if (segment.startsWith("data=")) {
                data = decode(segment);
                break;
            }
            if (segment.startsWith("@")) {
                continue;
            }
            points.add(decode(segment));
        }
        while (!points.isEmpty() && points.get(points.size() - 1).trim().isEmpty()) {
            points.remove(points.size() - 1);
        }
        if (points.size() < 2) {
            throw unreadable();
        }
        String finalPoint = points.get(points.size() - 1);
        String coordinates = coordinates(finalPoint);
        if (coordinates != null) {
            return new Destination("Dropped pin", coordinates, null);
        }

        long namedPoints = points.stream()
                .filter(point -> !point.trim().isEmpty() && coordinates(point) == null).count();
        List<String> pins = new ArrayList<>();
        Matcher matcher = PLACEMARK.matcher(data);
        while (matcher.find()) {
            String pin = coordinatePair(matcher.group(1), matcher.group(2));
            if (pin == null) {
                throw unreadable();
            }
            pins.add(pin);
        }
        // Only use the last pin when the named points and pin records correspond.
        if (!pins.isEmpty() && pins.size() == namedPoints) {
            return new Destination(finalPoint, pins.get(pins.size() - 1), null);
        }
        return describe(finalPoint, null);
    }

    private static Destination describe(String label, String placeId) {
        if (label == null || label.trim().isEmpty() || label.length() > 400) {
            throw unreadable();
        }
        String coordinates = coordinates(label);
        if (coordinates != null) {
            return new Destination("Dropped pin", coordinates, null);
        }
        if (placeId != null && placeId.matches("[A-Za-z0-9_-]{10,}")) {
            return new Destination(label, null, placeId);
        }
        if (label.chars().filter(character -> character == ',').count() >= 2
                && label.codePoints().anyMatch(Character::isLetter)) {
            return new Destination(label, null, null);
        }
        throw unreadable();
    }

    private static void requireMapsUrl(URI uri) {
        String host = host(uri);
        String path = uri.getRawPath();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null
                || uri.getPort() != -1 || path == null
                || !(SHORT_HOST.equals(host)
                    || (MAP_HOSTS.contains(host) && path.startsWith("/maps/")))) {
            throw unreadable();
        }
    }

    private static String host(URI uri) {
        return uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    }

    private static String parameter(URI uri, String name) {
        if (uri.getRawQuery() != null) {
            for (String item : uri.getRawQuery().split("&")) {
                String[] pair = item.split("=", 2);
                if (pair.length == 2 && pair[0].equals(name)) {
                    return decode(pair[1]);
                }
            }
        }
        return null;
    }

    private static String coordinates(String value) {
        Matcher matcher = COORDINATES.matcher(value.trim());
        return matcher.matches() ? coordinatePair(matcher.group(1), matcher.group(2)) : null;
    }

    private static String coordinatePair(String latitude, String longitude) {
        if (Math.abs(Double.parseDouble(latitude)) > 90
                || Math.abs(Double.parseDouble(longitude)) > 180) {
            return null;
        }
        return latitude + ", " + longitude;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException error) {
            throw new AssertionError(error);
        }
    }

    private static String encode(String value) {
        try {
            return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException error) {
            throw new AssertionError(error);
        }
    }

    private static IllegalArgumentException unreadable() {
        return new IllegalArgumentException("Could not identify one destination. Try Share place in Google Maps.");
    }
}
