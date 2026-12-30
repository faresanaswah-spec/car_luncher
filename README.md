# Luxury Car Launcher — Jordan Edition

A Tesla V11/V12-style minimalist **Home launcher** for Android car head
units. Landscape only, deep charcoal/obsidian theme (`#0B0D10`–`#12151A`)
with Tesla electric blue (`#3E6AE1`) accents, built for
**Android 7.1 (API 25) and higher** and low-RAM hardware.

![minSdk](https://img.shields.io/badge/minSdk-25%20(Android%207.1)-3E6AE1)
![language](https://img.shields.io/badge/language-Java-8B93A1)

## What's on the screen

| Area | Feature |
|---|---|
| Left panel (35%) | Driving visualisation: huge thin digital GPS speed (km/h), minimalist perspective road with fading lane lines that scroll with speed, shaded top-down car asset with soft shadow. Compact status row on top: GPS lock + accuracy, trip distance, drive time, reset (long-press) |
| Right panel (65%) | Full-bleed **dark OpenStreetMap** (osmdroid; OSM tiles through a dark colour matrix — no API key, no Play Services), 16dp rounded corners, follows GPS and rotates heading-up while driving |
| Floating pill | Compass heading (rotation-vector sensor when parked, GPS bearing while driving) · temperature with day/night icon synced to the clock · time + date (tap clock for 12h/24h). Weather from Open-Meteo, no API key |
| Now Playing card | Frosted-glass radio mini-card over the map: station + frequency, ★ favorite, station list, Previous / Play-Pause / Next |
| Bottom dock (64dp) | Phone · Navigation · Radio · App drawer · Volume (tap = mute, long-press = volume + brightness sliders) · Settings panel (units km/h↔mph, clock format, map follow, set default Home launcher) · battery % on the right |
| Drawers | Jordanian station list with favorites filter · full app drawer of every launchable app |

## Jordanian radio

Built-in online stations (edit `app/src/main/assets/stations.json` — no code
change needed):

- **Mazaj FM** 95.3 · **Hala FM** 102.1 · **Rotana Radio Jordan** 99.9 · **Hayat FM** 104.7
- **Bliss 104.3** · **Mood FM** 92.0 · **Jeish FM** 107.9 · **JU FM** 94.9
- **Jordan Radio · إذاعة المملكة الأردنية الهاشمية** 90.0 (JRTV HLS)
- **Radio Jordan 96.3** English programme (JRTV HLS)

Playback runs in a foreground `RadioService` with AndroidX Media3
ExoPlayer (+ HLS module for the JRTV `.m3u8` streams), so it:

- keeps playing in the background while you use other apps,
- handles audio focus (pauses/ducks for calls and navigation prompts,
  resumes after),
- responds to notification controls and steering-wheel / Bluetooth
  media buttons (MediaSession),
- retries automatically with backoff when a stream drops,
- remembers the last station and your ★ favorites.

> Stream URLs were verified against the public Radio Browser directory in
> December 2026. Stations move their streams from time to time — if one
> stops, replace its `url` in `stations.json`. Rotana Jordan only publishes
> an `http://` stream, so `network_security_config.xml` allows cleartext
> for that single host and blocks it everywhere else.

## Build & install

Requirements: Android Studio (Hedgehog or newer) with JDK 17, or the
command line:

```bash
cd LuxuryCarLauncher
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # minified release APK (sign before distributing)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`compileSdk 34`, `targetSdk 34`, **`minSdk 25`**. Release builds only ship
`armeabi-v7a` + `arm64-v8a` to keep the APK small for head units; debug
also includes x86/x86_64 for emulators.

### Set it as the default Home launcher

1. Install and open the app once; grant **Location** (GPS speed + map) and
   **Notifications** (radio controls) when asked.
2. Press the Home button — Android asks which Home app to use; choose
   **Luxury Car Launcher → Always**.
   - Or: Settings → Apps → Default apps → Home app → Luxury Car Launcher.
   - On many head units: Settings → Car settings / Factory settings →
     Default launcher.
3. To go back, pick your old launcher in the same setting. (If you get
   stuck, Settings is always one tap away on the bottom bar.)

## Project structure

```
LuxuryCarLauncher/
├── settings.gradle / build.gradle / gradle.properties
├── gradlew, gradle/wrapper/            Gradle 8.7 wrapper
└── app/
    ├── build.gradle                    minSdk 25, Media3 + osmdroid deps
    └── src/main/
        ├── AndroidManifest.xml         CATEGORY_HOME + CATEGORY_DEFAULT, landscape
        ├── assets/stations.json        Jordanian stations (editable)
        ├── java/com/fares/luxurycarlauncher/
        │   ├── MainActivity.java       cockpit UI, GPS, map, drawers, shortcuts
        │   ├── RadioService.java       background ExoPlayer + MediaSession + notification
        │   ├── SpeedometerView.java    custom Canvas gauge (no onDraw allocations)
        │   ├── CarRoadView.java        custom Canvas car + perspective road
        │   ├── Station.java / StationRepository.java
        │   └── WeatherClient.java      Open-Meteo, no API key
        └── res/
            ├── layout/activity_main.xml    cockpit layout (weights, scales 800×480 → 1920×720)
            ├── layout/item_station.xml / item_app.xml
            ├── drawable/…                  carbon tile, panels, buttons, vector icons
            ├── values/colors.xml · strings.xml · styles.xml
            └── xml/network_security_config.xml
```

## Engineering notes for API 25 head units

- **No AppCompat, no Play Services, no Kotlin runtime.** Framework
  `Activity` + Material theme, `LocationManager` instead of
  FusedLocationProvider — many head units ship without Google services.
- **Dependencies are only** Media3 ExoPlayer/HLS/Session 1.4.1 (API 21+)
  and osmdroid 6.1.18.
- Custom views pre-create every `Paint`/`Path`; nothing is allocated in
  `onDraw()`. The car view stops redrawing entirely when parked.
- ExoPlayer buffers are capped (15–50 s) and the OSM tile cache is capped
  at 60 MB, so the launcher stays light on 1–2 GB units.
- GPS fixes with accuracy worse than 60 m don't move the needle; speeds
  under 2 km/h read as 0 to hide parked jitter. Trip distance only counts
  plausible, accurate steps and survives restarts.
- Weather and map tiles need internet; offline, the clock/speedometer/
  trip/app drawer still work and the map shows cached tiles.

## Troubleshooting

| Symptom | Fix |
|---|---|
| Speed stays 0 | Grant Location permission; check the unit's GPS antenna and that Location is on. "GPS SEARCHING…" shows until the first fix. |
| Map is blank/grey | No internet for tiles yet, or tiles not cached for that area. Connect once and pan around your city to cache it. |
| A station won't play | Its stream URL probably changed — update `stations.json`. The player retries 5 times, then tells you. |
| Radio stops when screen sleeps | Exempt the app from battery optimisation (Settings → Battery). Some head-unit ROMs kill background apps aggressively. |
| Home button doesn't offer this app | Open the app once first, then check Settings → Default apps → Home app. |
| Wrong clock format | Tap the clock to toggle 24h/12h. |

## Credits & licences

- Map data © OpenStreetMap contributors, tiles via osmdroid (Apache-2.0).
- Weather by Open-Meteo (CC BY 4.0).
- AndroidX Media3 / ExoPlayer (Apache-2.0).
- Radio streams belong to their broadcasters; this app only plays the
  public stream URLs listed in `stations.json`.
