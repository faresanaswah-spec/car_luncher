package com.fares.luxurycarlauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Current weather from Open-Meteo: free, no API key, no account.
 * Falls back silently (callback with null) when the head unit is offline.
 */
public final class WeatherClient {

    public interface DetailsCallback {
        /** Formatted lines for the weather panel, or null if unavailable. */
        void onDetails(List<String> lines);
    }

    public interface Callback {
        /** @param summary e.g. "24°C", or null if unavailable. Called on a background thread. */
        void onWeather(String summary);
    }

    // Amman, used until the first GPS fix arrives.
    public static final double DEFAULT_LAT = 31.9539;
    public static final double DEFAULT_LON = 35.9106;

    public static volatile int lastWeatherCode = -1;
    /** Today's prayer times as "HH:mm|arabic name", for the in-app alert. */
    public static volatile java.util.List<String> prayerTimesToday =
            new java.util.ArrayList<>();

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    private WeatherClient() {}

    public static void fetch(double latitude, double longitude, Callback callback) {
        EXECUTOR.execute(() -> callback.onWeather(fetchBlocking(latitude, longitude)));
    }

    public static void fetchDetails(double latitude, double longitude,
                                    DetailsCallback callback) {
        EXECUTOR.execute(() -> callback.onDetails(fetchDetailsBlocking(latitude, longitude)));
    }

    private static List<String> fetchDetailsBlocking(double latitude, double longitude) {
        HttpURLConnection connection = null;
        try {
            String url = String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,relative_humidity_2m,weather_code,"
                            + "wind_speed_10m"
                            + "&hourly=temperature_2m,weather_code"
                            + "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset"
                            + "&forecast_days=4&timezone=auto",
                    latitude, longitude);
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(8_000);
            connection.setRequestProperty("User-Agent", "LuxuryCarLauncher/2.4 (Android)");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return null;

            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            JSONObject root = new JSONObject(body.toString());
            JSONObject current = root.getJSONObject("current");
            List<String> lines = new ArrayList<>();
            lines.add("Now  " + Math.round(current.getDouble("temperature_2m")) + "°C · "
                    + describe(current.optInt("weather_code", -1)));
            lines.add("Humidity  " + current.optInt("relative_humidity_2m", 0) + "%"
                    + "      Wind  " + Math.round(current.optDouble("wind_speed_10m", 0))
                    + " km/h");

            JSONObject hourly = root.optJSONObject("hourly");
            if (hourly != null) {
                JSONArray times = hourly.optJSONArray("time");
                JSONArray temps = hourly.optJSONArray("temperature_2m");
                JSONArray hCodes = hourly.optJSONArray("weather_code");
                String nowHour = new SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US)
                        .format(new Date());
                StringBuilder nextHours = new StringBuilder();
                int shown = 0;
                for (int i = 0; times != null && i < times.length() && shown < 6; i++) {
                    String time = times.optString(i);
                    if (time.compareTo(nowHour) <= 0) continue;
                    if (nextHours.length() > 0) nextHours.append("    ");
                    nextHours.append(time.length() >= 16 ? time.substring(11, 16) : time).append(" ")
                            .append(Math.round(temps != null ? temps.optDouble(i) : 0))
                            .append("°");
                    shown++;
                }
                if (shown > 0) lines.add("🕐 " + nextHours);
            }
            JSONObject daily = root.optJSONObject("daily");
            if (daily != null) {
                JSONArray dates = daily.optJSONArray("time");
                JSONArray codes = daily.optJSONArray("weather_code");
                JSONArray maxs = daily.optJSONArray("temperature_2m_max");
                JSONArray mins = daily.optJSONArray("temperature_2m_min");
                SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                SimpleDateFormat out = new SimpleDateFormat("EEE d MMM", Locale.US);
                for (int i = 1; dates != null && i < dates.length(); i++) {
                    Date date = in.parse(dates.optString(i));
                    lines.add((date != null ? out.format(date) : dates.optString(i))
                            + "   " + Math.round(mins != null ? mins.optDouble(i) : 0) + "° – "
                            + Math.round(maxs != null ? maxs.optDouble(i) : 0) + "°C · "
                            + describe(codes != null ? codes.optInt(i, -1) : -1));
                }
            }
            JSONArray sunrise = daily != null ? daily.optJSONArray("sunrise") : null;
            JSONArray sunset = daily != null ? daily.optJSONArray("sunset") : null;
            if (sunrise != null && sunset != null && sunrise.length() > 0
                    && sunset.length() > 0) {
                String rise = sunrise.optString(0);
                String set = sunset.optString(0);
                lines.add("🌅 " + (rise.length() > 11 ? rise.substring(11) : rise)
                        + "      🌇 " + (set.length() > 11 ? set.substring(11) : set));
            }
            appendPrayerTimes(lines, latitude, longitude);
            return lines;
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** Fetch and store today's prayer times (for the alert), no UI lines. */
    public static void fetchPrayerTimes(double lat, double lon) {
        EXECUTOR.execute(() -> appendPrayerTimes(new ArrayList<>(), lat, lon));
    }

    /** Prayer times, Jordan Ministry of Awqaf method (Aladhan method 23). */
    private static void appendPrayerTimes(List<String> lines, double lat, double lon) {
        HttpURLConnection connection = null;
        try {
            String date = new SimpleDateFormat("dd-MM-yyyy", Locale.US).format(new Date());
            String url = String.format(Locale.US,
                    "https://api.aladhan.com/v1/timings/%s?latitude=%.4f&longitude=%.4f"
                            + "&method=23", date, lat, lon);
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(8_000);
            connection.setRequestProperty("User-Agent", "LuxuryCarLauncher/2.8 (Android)");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return;
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            JSONObject timings = new JSONObject(body.toString())
                    .getJSONObject("data").getJSONObject("timings");
            String[] names = {"Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"};
            String[] arabic = {"الفجر", "الظهر", "العصر", "المغرب", "العشاء"};
            String now = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
            String next = null;
            StringBuilder all = new StringBuilder();
            for (int i = 0; i < names.length; i++) {
                String raw = timings.optString(names[i], "");
                String time = raw.length() >= 5 ? raw.substring(0, 5) : raw;
                if (all.length() > 0) all.append("   ");
                all.append(arabic[i]).append(" ").append(time);
                if (next == null && time.compareTo(now) > 0) {
                    next = arabic[i] + " " + time;
                }
            }
            java.util.List<String> stored = new java.util.ArrayList<>();
            for (int i = 0; i < names.length; i++) {
                String raw = timings.optString(names[i], "");
                stored.add((raw.length() >= 5 ? raw.substring(0, 5) : raw)
                        + "|" + arabic[i]);
            }
            prayerTimesToday = stored;
            lines.add("🕌 " + (next != null ? "الصلاة القادمة: " + next : "انتهت صلوات اليوم"));
            lines.add(all.toString());
            double kaabaLat = Math.toRadians(21.4225);
            double kaabaLon = Math.toRadians(39.8262);
            double phi = Math.toRadians(lat);
            double deltaLon = kaabaLon - Math.toRadians(lon);
            double y = Math.sin(deltaLon);
            double x = Math.cos(phi) * Math.tan(kaabaLat)
                    - Math.sin(phi) * Math.cos(deltaLon);
            double qibla = (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
            lines.add("🧭 اتجاه القبلة: " + Math.round(qibla) + "°");
        } catch (Exception ignored) {
            // Prayer times are a bonus; weather lines still show.
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** WMO weather-code description, short enough for a glance. */
    static String describe(int code) {
        switch (code) {
            case 0: return "Clear sky";
            case 1: case 2: return "Partly cloudy";
            case 3: return "Overcast";
            case 45: case 48: return "Fog";
            case 51: case 53: case 55: return "Drizzle";
            case 56: case 57: return "Freezing drizzle";
            case 61: return "Light rain";
            case 63: return "Rain";
            case 65: return "Heavy rain";
            case 66: case 67: return "Freezing rain";
            case 71: case 73: case 75: case 77: return "Snow";
            case 80: case 81: case 82: return "Rain showers";
            case 85: case 86: return "Snow showers";
            case 95: return "Thunderstorm";
            case 96: case 99: return "Thunderstorm, hail";
            default: return "—";
        }
    }

    private static String fetchBlocking(double latitude, double longitude) {
        HttpURLConnection connection = null;
        try {
            String url = String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,weather_code&timezone=auto",
                    latitude, longitude);
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(8_000);
            connection.setRequestProperty("User-Agent", "LuxuryCarLauncher/1.0 (Android)");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return null;

            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            JSONObject current = new JSONObject(body.toString()).getJSONObject("current");
            lastWeatherCode = current.optInt("weather_code", -1);
            double temp = current.getDouble("temperature_2m");
            return Math.round(temp) + "°C";
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

}
