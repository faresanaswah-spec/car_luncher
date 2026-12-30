package com.fares.luxurycarlauncher;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Street-by-street location guide: reverse-geocodes the GPS position to
 * the current road and area using OpenStreetMap Nominatim (free, no key,
 * Arabic names). Callers must throttle (Nominatim policy: max 1 req/s;
 * this app asks at most every ~20 s and only after moving).
 */
public final class RoadNameClient {

    public interface Callback {
        /** e.g. "شارع زهران · منطقة زهران، عمان", or null. Background thread. */
        void onRoadName(String label);
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    private RoadNameClient() {}

    public static void fetch(double latitude, double longitude, Callback callback) {
        EXECUTOR.execute(() -> callback.onRoadName(fetchBlocking(latitude, longitude)));
    }

    private static String fetchBlocking(double lat, double lon) {
        HttpURLConnection connection = null;
        try {
            String url = String.format(Locale.US,
                    "https://nominatim.openstreetmap.org/reverse?format=jsonv2"
                            + "&lat=%.6f&lon=%.6f&zoom=18&addressdetails=1"
                            + "&accept-language=ar",
                    lat, lon);
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(8_000);
            connection.setRequestProperty("User-Agent",
                    "LuxuryCarLauncher/2.6 (Android car launcher)");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return null;

            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            JSONObject root = new JSONObject(body.toString());
            JSONObject address = root.optJSONObject("address");
            if (address == null) return null;

            String road = firstNonEmpty(address, "road", "pedestrian", "footway", "path");
            if (road.isEmpty()) road = root.optString("name", "");
            String area = firstNonEmpty(address,
                    "neighbourhood", "suburb", "quarter", "village", "town");
            String city = firstNonEmpty(address, "city", "county", "state");

            StringBuilder label = new StringBuilder();
            if (!road.isEmpty()) label.append(road);
            String place = area.isEmpty() ? city
                    : (city.isEmpty() || city.equals(area) ? area : area + "، " + city);
            if (!place.isEmpty()) {
                if (label.length() > 0) label.append("  ·  ");
                label.append(place);
            }
            return label.length() > 0 ? label.toString() : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String firstNonEmpty(JSONObject object, String... keys) {
        for (String key : keys) {
            String value = object.optString(key, "").trim();
            if (!value.isEmpty()) return value;
        }
        return "";
    }
}
