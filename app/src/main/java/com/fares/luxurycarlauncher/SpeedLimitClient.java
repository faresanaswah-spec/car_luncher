package com.fares.luxurycarlauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Posted speed limit for the road under the car, from OpenStreetMap data
 * via the Overpass API (free, no key). Only explicit {@code maxspeed}
 * tags are reported — where OSM has no tagged limit the callback gets 0
 * and the badge stays hidden, rather than guessing a limit.
 */
public final class SpeedLimitClient {

    public interface Callback {
        /** @param limitKmh posted limit, or 0 if unknown. Background thread. */
        void onSpeedLimit(int limitKmh);
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final String ENDPOINT = "https://overpass-api.de/api/interpreter";

    private SpeedLimitClient() {}

    public static void fetch(double latitude, double longitude, Callback callback) {
        EXECUTOR.execute(() -> callback.onSpeedLimit(fetchBlocking(latitude, longitude)));
    }

    private static int fetchBlocking(double lat, double lon) {
        HttpURLConnection connection = null;
        try {
            String query = String.format(Locale.US,
                    "[out:json][timeout:10];way(around:60,%.6f,%.6f)[maxspeed];out geom;",
                    lat, lon);
            connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(12_000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("User-Agent", "LuxuryCarLauncher/2.2 (Android)");
            connection.setRequestProperty("Accept", "application/json");
            byte[] body = ("data=" + URLEncoder.encode(query, "UTF-8"))
                    .getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return 0;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
            }
            JSONArray elements = new JSONObject(sb.toString()).optJSONArray("elements");
            if (elements == null) return 0;

            int bestLimit = 0;
            double bestDistance = Double.MAX_VALUE;
            for (int i = 0; i < elements.length(); i++) {
                JSONObject way = elements.optJSONObject(i);
                if (way == null) continue;
                JSONObject tags = way.optJSONObject("tags");
                if (tags == null) continue;
                int limit = parseMaxspeed(tags.optString("maxspeed", ""));
                if (limit <= 0) continue;
                double distance = distanceToWayMeters(lat, lon, way.optJSONArray("geometry"));
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestLimit = limit;
                }
            }
            // Only trust a limit from a road we are actually on.
            return bestDistance <= 45 ? bestLimit : 0;
        } catch (Exception e) {
            return 0;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** Parses "50", "50 km/h", "30 mph"; ignores zone codes like "JO:urban". */
    static int parseMaxspeed(String raw) {
        if (raw == null) return 0;
        String value = raw.trim().toLowerCase(Locale.US);
        try {
            if (value.endsWith("mph")) {
                int mphLimit = Math.round(Float.parseFloat(
                        value.replace("mph", "").trim()) * 1.60934f);
                // Same plausibility window as km/h: a bogus "200 mph"
                // tag used to display a 322 limit badge.
                return mphLimit >= 10 && mphLimit <= 160 ? mphLimit : 0;
            }
            value = value.replace("km/h", "").replace("kmh", "").trim();
            int limit = Math.round(Float.parseFloat(value));
            return limit >= 10 && limit <= 160 ? limit : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double distanceToWayMeters(double lat, double lon, JSONArray geometry) {
        if (geometry == null || geometry.length() == 0) return Double.MAX_VALUE;
        double best = Double.MAX_VALUE;
        double prevLat = 0, prevLon = 0;
        for (int i = 0; i < geometry.length(); i++) {
            JSONObject point = geometry.optJSONObject(i);
            if (point == null) continue;
            double pLat = point.optDouble("lat", 0);
            double pLon = point.optDouble("lon", 0);
            if (i > 0) {
                best = Math.min(best, distanceToSegmentMeters(
                        lat, lon, prevLat, prevLon, pLat, pLon));
            }
            prevLat = pLat;
            prevLon = pLon;
        }
        return best;
    }

    private static double distanceToSegmentMeters(
            double lat, double lon, double aLat, double aLon, double bLat, double bLon) {
        // Equirectangular approximation — plenty for a 60 m radius.
        double kx = 111_320 * Math.cos(Math.toRadians(lat));
        double ky = 110_540;
        double px = lon * kx, py = lat * ky;
        double ax = aLon * kx, ay = aLat * ky;
        double bx = bLon * kx, by = bLat * ky;
        double dx = bx - ax, dy = by - ay;
        double lengthSq = dx * dx + dy * dy;
        double t = lengthSq == 0 ? 0
                : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / lengthSq));
        double cx = ax + t * dx, cy = ay + t * dy;
        return Math.hypot(px - cx, py - cy);
    }
}
