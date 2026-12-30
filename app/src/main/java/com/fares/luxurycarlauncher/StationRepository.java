package com.fares.luxurycarlauncher;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Loads the station list from assets/stations.json so stations can be
 * added or fixed without touching Java code.
 */
public final class StationRepository {

    private static List<Station> cache;

    private StationRepository() {}

    public static synchronized List<Station> load(Context context) {
        if (cache != null) return cache;
        List<Station> stations = new ArrayList<>();
        try (InputStream in = context.getAssets().open("stations.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            JSONObject root = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            JSONArray array = root.getJSONArray("stations");
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                String url = o.optString("url", "").trim();
                if (url.isEmpty()) continue;
                stations.add(new Station(
                        o.optString("id", "station_" + i),
                        o.optString("name", "Station " + (i + 1)),
                        o.optString("frequency", ""),
                        o.optString("genre", ""),
                        url));
            }
        } catch (Exception e) {
            // A broken stations.json must never crash the launcher Home screen.
            stations.clear();
        }
        if (stations.isEmpty()) {
            stations.add(new Station("mazaj", "Mazaj FM", "95.3 FM · Amman", "Arabic pop",
                    "https://mazajfm.ice.infomaniak.ch/mazajfm-192.mp3"));
        }
        cache = Collections.unmodifiableList(stations);
        return cache;
    }
}
