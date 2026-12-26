package com.firas.car;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.webkit.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.Collections;
import android.database.sqlite.SQLiteDatabase;
import org.xmlpull.v1.XmlPullParser;
import java.util.Scanner;

public class MainActivity extends Activity {
    private WebView web;
    private ExoPlayer player;
    private final android.content.BroadcastReceiver bt = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) { js("window.btConnected&&btConnected()"); }
    };
    private String backupText;
    private WebView yt;
    private android.view.View video;
    private WebChromeClient.CustomViewCallback videoDone;

    private void openYoutube(double x, double y, double w, double h) {
        closeYoutube();
        yt = new WebView(this);
        yt.getSettings().setJavaScriptEnabled(true);
        yt.getSettings().setDomStorageEnabled(true);
        yt.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return !url.startsWith("https://"); }
        });
        yt.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(android.view.View view, CustomViewCallback cb) {
                video = view; videoDone = cb;
                addContentView(video, new android.widget.FrameLayout.LayoutParams(-1, -1));
            }
            @Override public void onHideCustomView() { removeVideo(); }
        });
        int W = web.getWidth(), H = web.getHeight();
        android.widget.FrameLayout.LayoutParams p = new android.widget.FrameLayout.LayoutParams((int) (w * W), (int) (h * H));
        p.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
        p.leftMargin = (int) (x * W);
        p.topMargin = (int) (y * H);
        addContentView(yt, p);
        yt.loadUrl("https://m.youtube.com/");
    }
    private void removeVideo() {
        if (video == null) return;
        ((android.view.ViewGroup) video.getParent()).removeView(video);
        video = null;
        videoDone.onCustomViewHidden();
    }
    private void closeYoutube() {
        removeVideo();
        if (yt == null) return;
        ((android.view.ViewGroup) yt.getParent()).removeView(yt);
        yt.destroy();
        yt = null;
    }
    private android.media.session.MediaSession session;

    private void createSession() {
        session = new android.media.session.MediaSession(this, "CarLauncher");
        session.setFlags(3);
        session.setCallback(new android.media.session.MediaSession.Callback() {
            @Override public void onPlay() { if (player != null) { player.prepare(); player.play(); } }
            @Override public void onPause() { if (player != null) player.pause(); }
            @Override public void onSkipToNext() { js("step(1)"); }
            @Override public void onSkipToPrevious() { js("step(-1)"); }
        });
    }
    private void playState(boolean playing) {
        session.setPlaybackState(new android.media.session.PlaybackState.Builder()
            .setActions(1 | 2 | 4 | 16 | 32 | 512)
            .setState(playing ? 3 : 2, -1, 1f).build());
    }

    // أزرار المقود أثناء ظهور اللانشر
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        int k = e.getKeyCode();
        boolean next = k == 87, prev = k == 88, pp = k == 85 || k == 79 || k == 126 || k == 127;
        if (session == null || !session.isActive() || !(next || prev || pp)) return super.dispatchKeyEvent(e);
        if (e.getAction() == 0 && e.getRepeatCount() == 0) {
            if (next) js("step(1)");
            else if (prev) js("step(-1)");
            else if (player != null) {
                if (k == 127 || (k != 126 && player.isPlaying())) player.pause();
                else { player.prepare(); player.play(); }
            }
        }
        return true;
    }
    private long lastGps;
    private final android.location.LocationListener where = new android.location.LocationListener() {
        @Override public void onLocationChanged(android.location.Location l) {
            if ("gps".equals(l.getProvider())) lastGps = System.currentTimeMillis();
            else if (System.currentTimeMillis() - lastGps < 10000) return;
            js("window.pos&&pos(" + l.getLatitude() + "," + l.getLongitude() + "," + (l.hasSpeed() ? l.getSpeed() : 0) + "," + (l.hasBearing() ? l.getBearing() : -1) + ")");
        }
        @Override public void onStatusChanged(String p, int st, Bundle b) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    private void startLocation() {
        android.location.LocationManager m = (android.location.LocationManager) getSystemService(LOCATION_SERVICE);
        m.removeUpdates(where);
        for (String p : new String[]{"gps", "network"}) {
            try {
                m.requestLocationUpdates(p, 1000, 0, where);
                android.location.Location last = m.getLastKnownLocation(p);
                if (last != null) where.onLocationChanged(last);
            } catch (SecurityException | IllegalArgumentException ignored) { }
        }
    }
    private android.speech.tts.TextToSpeech tts;
    private ValueCallback<Uri[]> pick;

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == 5 && result == RESULT_OK && data != null) {
            java.util.ArrayList<String> said = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (said != null && !said.isEmpty()) js("command(" + JSONObject.quote(said.get(0)) + ")");
        }
        if (result == RESULT_OK && data != null && data.getData() != null) {
            final Uri u = data.getData();
            if (code == 3) new Thread(() -> {
                String msg = "تعذر استيراد الملف، لازم يكون MBTiles";
                File tmp = new File(getExternalFilesDir(null), "import.tmp");
                try (InputStream in = getContentResolver().openInputStream(u); OutputStream out = new FileOutputStream(tmp)) {
                    copy(in, out);
                    try (SQLiteDatabase db = SQLiteDatabase.openDatabase(tmp.getPath(), null, SQLiteDatabase.OPEN_READONLY);
                         Cursor c = db.rawQuery("select tile_data from tiles limit 1", null)) {
                        if (c.moveToFirst() && tmp.renameTo(new File(getExternalFilesDir(null), "jordan.mbtiles"))) msg = "تم استيراد الخريطة، أعد فتح التطبيق";
                    }
                } catch (Exception ignored) { }
                tmp.delete();
                final String m = JSONObject.quote(msg);
                runOnUiThread(() -> js("say(" + m + ")"));
            }).start();
            if (code == 4 && backupText != null) {
                try (OutputStream out = getContentResolver().openOutputStream(u)) { out.write(backupText.getBytes("UTF-8")); js("say('تم حفظ النسخة الاحتياطية')"); }
                catch (Exception e) { js("say('تعذر الحفظ')"); }
            }
        }
        if (code == 2 && pick != null) { pick.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data)); pick = null; }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        setContentView(web);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        createSession();
        registerReceiver(bt, new android.content.IntentFilter("android.bluetooth.device.action.ACL_CONNECTED"));
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setTextZoom(100);
        s.setGeolocationEnabled(true);
        s.setDomStorageEnabled(true);
        tts = new android.speech.tts.TextToSpeech(this, st -> { if (st == 0) tts.setLanguage(new java.util.Locale("ar")); });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (pick != null) pick.onReceiveValue(null);
                pick = cb;
                try { startActivityForResult(p.createIntent(), 2); } catch (Exception e) { pick = null; return false; }
                return true;
            }
            @Override public void onGeolocationPermissionsShowPrompt(String o, GeolocationPermissions.Callback c) { c.invoke(o, true, false); }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return cached(r.getUrl()); }
        });
        web.addJavascriptInterface(new Bridge(), "Car");
        String audio = Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_AUDIO" : "android.permission.READ_EXTERNAL_STORAGE";
        requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT", "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION", audio}, 1);
        load();
    }

    // يحفظ الخرائط المعروضة وملفات الواجهة لتعمل بدون إنترنت
    private WebResourceResponse cached(Uri u) {
        String h = String.valueOf(u.getHost()), p = String.valueOf(u.getPath());
        boolean tile = h.equals("tile.openstreetmap.org");
        if (!tile && !h.equals("cdnjs.cloudflare.com") && !h.startsWith("fonts.g")) return null;
        String mime = p.endsWith(".png") ? "image/png" : p.endsWith(".js") ? "application/javascript" : p.contains("css") ? "text/css" : "font/ttf";
        try {
            if (tile) { byte[] b = offline(p); if (b != null) return reply(mime, new ByteArrayInputStream(b)); }
            File f = new File(getFilesDir(), "c" + Uri.encode(u.toString()).hashCode());
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 7L * 86400000) {
                try (InputStream in = connect(u.toString())) {
                    File t = File.createTempFile("dl", null, getFilesDir());
                    try (OutputStream out = new FileOutputStream(t)) { copy(in, out); }
                    t.renameTo(f);
                } catch (IOException e) { if (!f.exists()) return null; }
            }
            return reply(mime, new FileInputStream(f));
        } catch (Exception e) { return null; }
    }
    private WebResourceResponse reply(String mime, InputStream in) {
        return new WebResourceResponse(mime, "UTF-8", 200, "OK", Collections.singletonMap("Access-Control-Allow-Origin", "*"), in);
    }
    private InputStream connect(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "FirasCarLauncher/1.0");
        c.setConnectTimeout(8000); c.setReadTimeout(8000);
        if (c.getResponseCode() != 200) throw new IOException("http");
        return c.getInputStream();
    }
    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
    }
    // ملف خرائط اختياري: jordan.mbtiles (صور PNG)
    private byte[] offline(String path) {
        File f = new File(getExternalFilesDir(null), "jordan.mbtiles");
        if (!f.exists()) return null;
        String[] s = path.replace(".png", "").split("/");
        int z = Integer.parseInt(s[1]), y = (1 << z) - 1 - Integer.parseInt(s[3]);
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor c = db.rawQuery("select tile_data from tiles where zoom_level=" + z + " and tile_column=" + Integer.parseInt(s[2]) + " and tile_row=" + y, null)) {
            return c.moveToFirst() ? c.getBlob(0) : null;
        }
    }

    private void load() {
        try (InputStream in = getAssets().open("index.html")) {
            String html = new Scanner(in, "UTF-8").useDelimiter("\\A").next();
            web.loadDataWithBaseURL("https://carlauncher.local/", html, "text/html", "UTF-8", null);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { load(); }
    @Override public void onBackPressed() { if (video != null) removeVideo(); else if (yt != null && yt.canGoBack()) yt.goBack(); }
    @Override protected void onDestroy() { ((android.location.LocationManager) getSystemService(LOCATION_SERVICE)).removeUpdates(where); unregisterReceiver(bt); closeYoutube(); release(); session.release(); if (tts != null) tts.shutdown(); super.onDestroy(); }

    private void release() { if (player != null) player.release(); player = null; }

    private void createPlayer() {
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
            .setUserAgent("FirasCarLauncher/1.0").setAllowCrossProtocolRedirects(true);
        player = new ExoPlayer.Builder(this)
            .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(new DefaultDataSource.Factory(this, http)))
            .build();
        player.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true);
        player.addListener(new Player.Listener() {
            @Override public void onIsPlayingChanged(boolean playing) { playState(playing); js("state(" + playing + ")"); }
            @Override public void onPlaybackStateChanged(int st) { if (st == Player.STATE_ENDED) js("step(1)"); }
            @Override public void onMediaMetadataChanged(androidx.media3.common.MediaMetadata md) {
                if (md.title != null) js("rds(" + JSONObject.quote(md.title.toString()) + ")");
            }
            @Override public void onPlayerError(PlaybackException e) { js("failed('" + e.getErrorCodeName() + "')"); }
        });
    }
    private void js(String code) { web.evaluateJavascript(code, null); }

    class Bridge {
        @JavascriptInterface public void play(final String url) {
            runOnUiThread(() -> {
                release();
                createPlayer();
                session.setActive(true);
                playState(true);
                player.setMediaItem(MediaItem.fromUri(url));
                player.prepare();
                player.play();
            });
        }
        @JavascriptInterface public void toggle() {
            runOnUiThread(() -> {
                if (player == null) return;
                if (player.isPlaying()) player.pause();
                else { player.prepare(); player.play(); }
            });
        }
        @JavascriptInterface public String songs() {
            JSONArray list = new JSONArray();
            Uri base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            try (Cursor c = getContentResolver().query(base, new String[]{"_id", "title"}, "is_music != 0", null, "title")) {
                while (c != null && c.moveToNext())
                    list.put(new JSONObject().put("n", c.getString(1)).put("u", base + "/" + c.getLong(0)));
            } catch (Exception ignored) { }
            return list.toString();
        }
        @JavascriptInterface public String apps() {
            JSONArray list = new JSONArray();
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : getPackageManager().queryIntentActivities(i, 0)) {
                try { list.put(new JSONObject().put("n", r.loadLabel(getPackageManager()).toString()).put("p", r.activityInfo.packageName)); }
                catch (Exception ignored) { }
            }
            return list.toString();
        }
        @JavascriptInterface public void nav(double lat, double lon) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + lat + "," + lon + "?q=" + lat + "," + lon))); }
            catch (Exception e) { runOnUiThread(() -> js("say('ثبّت تطبيق خرائط للملاحة')")); }
        }
        @JavascriptInterface public void rss(final String url) {
            new Thread(() -> {
                String result = "null";
                try (InputStream in = connect(url)) {
                    XmlPullParser x = android.util.Xml.newPullParser();
                    x.setInput(in, null);
                    JSONArray list = new JSONArray();
                    boolean item = false;
                    for (int e = x.next(); e != XmlPullParser.END_DOCUMENT && list.length() < 25; e = x.next()) {
                        if (e == XmlPullParser.START_TAG && (x.getName().equals("item") || x.getName().equals("entry"))) item = true;
                        else if (e == XmlPullParser.START_TAG && item && x.getName().equals("title")) {
                            list.put(new JSONObject().put("n", x.nextText().trim())); item = false;
                        }
                    }
                    result = list.toString();
                } catch (Exception ignored) { }
                final String r = result;
                runOnUiThread(() -> js("news(" + r + ")"));
            }).start();
        }
        @JavascriptInterface public void speak(String text) { if (tts != null) tts.speak(text, 0, null, "nav"); }
        @JavascriptInterface public void locate() { runOnUiThread(() -> startLocation()); }
        @JavascriptInterface public void gps() { safeStart(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS), 0); }
        @JavascriptInterface public void setHome() {
            try { startActivity(new Intent(android.provider.Settings.ACTION_HOME_SETTINGS)); }
            catch (Exception e) { runOnUiThread(() -> js("say('اضغط زر Home ثم اختر لانشر السيارة دائماً')")); }
        }
        @JavascriptInterface public void bluetooth() { runOnUiThread(() -> { release(); session.setActive(false); }); }
        @JavascriptInterface public void key(int code) {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(0, code));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(1, code));
        }
        @JavascriptInterface public void btSettings() { safeStart(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS), 0); }
        @JavascriptInterface public void youtube(final double x, final double y, final double w, final double h) { runOnUiThread(() -> openYoutube(x, y, w, h)); }
        @JavascriptInterface public void youtubeClose() { runOnUiThread(() -> closeYoutube()); }
        @JavascriptInterface public void youtubeMoving(final boolean moving) {
            runOnUiThread(() -> {
                if (yt == null) return;
                if (moving) removeVideo();
                yt.setVisibility(moving ? android.view.View.INVISIBLE : android.view.View.VISIBLE);
            });
        }
        @JavascriptInterface public boolean muted() {
            return ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).isStreamMute(3);
        }
        @JavascriptInterface public boolean mute() {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            boolean on = !am.isStreamMute(3);
            am.adjustStreamVolume(3, on ? -100 : 100, 0);
            if (!on) runOnUiThread(() -> { if (player != null && !player.isPlaying()) { player.prepare(); player.play(); } });
            return on;
        }
        @JavascriptInterface public void importMap() {
            safeStart(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 3);
        }
        @JavascriptInterface public void backup(String text) {
            backupText = text;
            safeStart(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "car-launcher-backup.json"), 4);
        }
        @JavascriptInterface public void duck(final boolean low) { runOnUiThread(() -> { if (player != null) player.setVolume(low ? 0.15f : 1f); }); }
        private void safeStart(Intent i, int code) {
            try { if (code > 0) startActivityForResult(i, code); else startActivity(i); }
            catch (Exception e) { runOnUiThread(() -> js("say('هذه الخاصية غير متوفرة على الشاشة')")); }
        }
        @JavascriptInterface public void voice() {
            safeStart(new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ar-JO"), 5);
        }
        @JavascriptInterface public void volume(int dir) {
            ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).adjustStreamVolume(3, dir, 0);
        }
        @JavascriptInterface public void open(String pkg) {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) startActivity(i);
        }
    }
}
