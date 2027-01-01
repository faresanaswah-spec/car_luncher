package com.fares.luxurycarlauncher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Metadata;
import androidx.media3.extractor.metadata.icy.IcyInfo;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;

import java.util.ArrayList;
import java.util.List;

/**
 * Background Jordanian radio player.
 *
 * The ExoPlayer lives here, not in the Activity, so audio keeps playing
 * when the driver opens Spotify, the dialer or navigation. Audio focus is
 * handled by ExoPlayer (setHandleAudioFocus): a phone call or a navigation
 * prompt pauses/ducks the radio and playback resumes afterwards.
 *
 * All stations are loaded as one playlist, which gives correct
 * next/previous behaviour for the notification, the bottom bar and
 * steering-wheel / headset media buttons via the MediaSession.
 */
public class RadioService extends Service {

    public static final String ACTION_TOGGLE = "com.fares.luxurycarlauncher.TOGGLE";
    public static final String ACTION_NEXT = "com.fares.luxurycarlauncher.NEXT";
    public static final String ACTION_PREVIOUS = "com.fares.luxurycarlauncher.PREVIOUS";
    public static final String ACTION_STOP = "com.fares.luxurycarlauncher.STOP";
    public static final String ACTION_PLAY_STATION = "com.fares.luxurycarlauncher.PLAY_STATION";
    public static final String EXTRA_STATION_INDEX = "station_index";

    private static final String PREFS = "car_launcher";
    private static final String KEY_LAST_STATION = "last_station_id";
    private static final String KEY_WAS_PLAYING = "radio_was_playing";
    private static final String CHANNEL_ID = "radio_playback";
    private static final int NOTIFICATION_ID = 1001;
    // After this many quick retries the error text changes, but retrying
    // continues (capped backoff) while the driver wants playback: a tunnel
    // or dead zone longer than ~30 s used to kill the radio for good, and
    // it never resumed when the network came back.
    private static final int MAX_QUICK_RETRIES = 5;

    public interface Listener {
        void onRadioStateChanged();

        /** Playback was stopped from the notification; the next play must
         *  start the service again instead of only using the binder. */
        void onRadioServiceStopped();
    }

    public class LocalBinder extends Binder {
        public RadioService getService() {
            return RadioService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private List<Station> stations = new ArrayList<>();
    private ExoPlayer player;
    private MediaSession mediaSession;
    private Listener listener;
    private SharedPreferences prefs;

    private int currentIndex = 0;
    private boolean prepared = false;
    private boolean bound = false;
    private int retryCount = 0;
    private String lastError = null;
    private String streamTitle = null;
    private ConnectivityManager connectivityManager;
    private boolean networkCallbackRegistered = false;

    private final Runnable retryRunnable = () -> {
        if (player == null || !player.getPlayWhenReady()) return;
        player.seekTo(currentIndex, C.TIME_UNSET);
        player.prepare();
        player.play();
    };

    /** Network came back (tunnel exit, hotspot reconnect): retry now
     *  instead of waiting out the backoff. */
    private final ConnectivityManager.NetworkCallback networkCallback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    handler.post(() -> {
                        if (player == null || !player.getPlayWhenReady()) return;
                        if (player.getPlaybackState() == Player.STATE_READY
                                && player.isPlaying()) return;
                        handler.removeCallbacks(retryRunnable);
                        retryRunnable.run();
                    });
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        stations = StationRepository.load(this);
        currentIndex = indexOfStation(prefs.getString(KEY_LAST_STATION, null));

        // Small buffers: live radio on a 1-2 GB head unit should not hoard RAM.
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 1_500, 3_000)
                .build();

        player = new ExoPlayer.Builder(this)
                .setLoadControl(loadControl)
                .build();
        player.setAudioAttributes(
                new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                /* handleAudioFocus = */ true);
        player.setHandleAudioBecomingNoisy(true);
        player.setWakeMode(C.WAKE_MODE_NETWORK);
        player.setRepeatMode(Player.REPEAT_MODE_ALL);
        player.addListener(playerListener);

        // Steering-wheel / Bluetooth media buttons.
        mediaSession = new MediaSession.Builder(this, player)
                .setId("luxury_car_radio")
                .build();

        createNotificationChannel();
        connectivityManager =
                (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (connectivityManager != null) {
            try {
                connectivityManager.registerNetworkCallback(
                        new NetworkRequest.Builder()
                                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                                .build(),
                        networkCallback);
                networkCallbackRegistered = true;
            } catch (Exception ignored) {
                // Backoff retries still cover network return.
            }
        }
        // No notification yet: it appears when playback starts.
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE.equals(action)) {
            toggle();
        } else if (ACTION_NEXT.equals(action)) {
            next();
        } else if (ACTION_PREVIOUS.equals(action)) {
            previous();
        } else if (ACTION_PLAY_STATION.equals(action)) {
            playStation(intent.getIntExtra(EXTRA_STATION_INDEX, currentIndex));
        } else if (ACTION_STOP.equals(action)) {
            stopPlayback();
            // Satisfy the startForegroundService() contract, then remove
            // the notification and stop.
            updateNotification(true);
            stopForeground(true);
            if (listener != null) listener.onRadioServiceStopped();
            stopSelf();
            return START_NOT_STICKY;
        } else if (intent == null && prefs.getBoolean(KEY_WAS_PLAYING, false)) {
            // System killed us while playing (common on low-RAM units):
            // resume the last station instead of going silent.
            playStation(currentIndex);
        }
        // startForegroundService() contract: startForeground() must be
        // called promptly, even if this action paused playback. If we are
        // now paused, immediately drop back to a dismissible notification.
        updateNotification(true);
        if (!isPlayWhenReady() && !isBuffering()) {
            stopForeground(false);
            NotificationManager manager =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
        }
        return isPlaying() ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        bound = true;
        return binder;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        bound = false;
        // playWhenReady, not isPlaying: while buffering/retrying in a
        // tunnel isPlaying() is false, and stopping here killed the
        // retry loop the moment the Activity was destroyed/recreated.
        if (!isPlayWhenReady()) stopSelf();
        return false;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (!isPlayWhenReady()) stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (networkCallbackRegistered && connectivityManager != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {
            }
            networkCallbackRegistered = false;
        }
        if (mediaSession != null) mediaSession.release();
        if (player != null) player.release();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ API

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public List<Station> getStations() {
        return stations;
    }

    public int getCurrentIndex() {
        return currentIndex;
    }

    public Station getCurrentStation() {
        return stations.isEmpty() ? null : stations.get(currentIndex);
    }

    public boolean isPlaying() {
        return player != null && player.isPlaying();
    }

    public boolean isBuffering() {
        return player != null
                && player.getPlaybackState() == Player.STATE_BUFFERING
                && player.getPlayWhenReady();
    }

    public boolean isPlayWhenReady() {
        return player != null && player.getPlayWhenReady();
    }

    public String getLastError() {
        return lastError;
    }

    /** Current song/programme title from stream metadata, or null. */
    public String getStreamTitle() {
        return streamTitle;
    }

    public int getAudioSessionId() {
        return player != null ? player.getAudioSessionId() : 0;
    }

    public void playStation(int index) {
        if (stations.isEmpty()) return;
        handler.removeCallbacks(retryRunnable);
        currentIndex = wrap(index);
        lastError = null;
        streamTitle = null;
        retryCount = 0;
        ensurePrepared();
        if (player.getCurrentMediaItemIndex() != currentIndex) {
            player.seekTo(currentIndex, C.TIME_UNSET);
        }
        // After a stream error ExoPlayer sits in STATE_IDLE and seek+play
        // alone never restarts it: tapping the same station (or play after
        // pausing during "retrying") left the UI showing playing with no
        // sound and no error. prepare() is what actually retries.
        if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
        player.play();
        saveState(true);
        updateNotification(false);
        notifyListener();
    }

    public void toggle() {
        handler.removeCallbacks(retryRunnable);
        if (player.getPlayWhenReady()) {
            player.pause();
            saveState(false);
        } else {
            lastError = null;
            retryCount = 0;
            ensurePrepared();
            // Jump to the live edge instead of resuming minutes behind.
            player.seekTo(currentIndex, C.TIME_UNSET);
            if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
            player.play();
            saveState(true);
        }
        updateNotification(false);
        notifyListener();
    }

    public void next() {
        playStation(currentIndex + 1);
    }

    public void previous() {
        playStation(currentIndex - 1);
    }

    public void stopPlayback() {
        handler.removeCallbacks(retryRunnable);
        if (player != null) player.pause();
        saveState(false);
        updateNotification(false);
        notifyListener();
    }

    // -------------------------------------------------------------- internals

    private void ensurePrepared() {
        if (prepared) return;
        List<MediaItem> items = new ArrayList<>(stations.size());
        for (Station station : stations) {
            items.add(new MediaItem.Builder()
                    .setMediaId(station.id)
                    .setUri(station.url)
                    .setMediaMetadata(new MediaMetadata.Builder()
                            .setTitle(station.name)
                            .setArtist(station.frequency)
                            .setAlbumTitle(station.genre)
                            .build())
                    .build());
        }
        player.setMediaItems(items, currentIndex, C.TIME_UNSET);
        player.prepare();
        prepared = true;
    }

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onMetadata(Metadata metadata) {
            for (int i = 0; i < metadata.length(); i++) {
                Metadata.Entry entry = metadata.get(i);
                if (entry instanceof IcyInfo) {
                    String title = ((IcyInfo) entry).title;
                    if (title != null && !title.trim().isEmpty()
                            && !title.trim().equals(streamTitle)) {
                        streamTitle = title.trim();
                        notifyListener();
                    }
                }
            }
        }

        @Override
        public void onMediaItemTransition(MediaItem mediaItem, int reason) {
            currentIndex = player.getCurrentMediaItemIndex();
            retryCount = 0;
            lastError = null;
            streamTitle = null;
            saveState(player.getPlayWhenReady());
            updateNotification(false);
            notifyListener();
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            saveState(player.getPlayWhenReady());
            updateNotification(false);
            notifyListener();
        }

        @Override
        public void onPlaybackStateChanged(int playbackState) {
            if (playbackState == Player.STATE_READY) retryCount = 0;
            updateNotification(false);
            notifyListener();
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            if (!player.getPlayWhenReady()) return;
            retryCount++;
            lastError = retryCount > MAX_QUICK_RETRIES
                    ? "No connection — will resume automatically when it returns."
                    : "Stream unavailable — retrying…";
            updateNotification(false);
            notifyListener();
            // Keep retrying with capped backoff while playback is wanted;
            // the network callback also retries immediately on reconnect.
            long delayMs = Math.min(30_000L, 2_000L * retryCount);
            handler.removeCallbacks(retryRunnable); // one pending retry only
            handler.postDelayed(retryRunnable, delayMs);
        }
    };

    private int wrap(int index) {
        int size = stations.size();
        return ((index % size) + size) % size;
    }

    private int indexOfStation(String id) {
        if (id != null) {
            for (int i = 0; i < stations.size(); i++) {
                if (id.equals(stations.get(i).id)) return i;
            }
        }
        return 0;
    }

    private void saveState(boolean playing) {
        Station station = getCurrentStation();
        prefs.edit()
                .putString(KEY_LAST_STATION, station == null ? null : station.id)
                .putBoolean(KEY_WAS_PLAYING, playing)
                .apply();
    }

    private void notifyListener() {
        if (listener != null) listener.onRadioStateChanged();
    }

    // ------------------------------------------------------------ notification

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.radio_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.radio_channel_desc));
        channel.setShowBadge(false);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.createNotificationChannel(channel);
    }

    private PendingIntent serviceIntent(String action, int requestCode) {
        Intent intent = new Intent(this, RadioService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return PendingIntent.getForegroundService(this, requestCode, intent, flags);
        }
        return PendingIntent.getService(this, requestCode, intent, flags);
    }

    private Notification buildNotification() {
        Station station = getCurrentStation();
        if (station == null) return null;
        boolean playing = isPlayWhenReady();

        Intent openApp = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openApp, piFlags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        String text = lastError != null ? lastError
                : isBuffering() ? "Buffering…"
                : station.metaLine();

        Notification notification = builder
                .setSmallIcon(playing
                        ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play)
                .setContentTitle(station.name)
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setDeleteIntent(serviceIntent(ACTION_STOP, 4))
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .addAction(android.R.drawable.ic_media_previous, "Previous",
                        serviceIntent(ACTION_PREVIOUS, 1))
                .addAction(playing
                                ? android.R.drawable.ic_media_pause
                                : android.R.drawable.ic_media_play,
                        playing ? "Pause" : "Play",
                        serviceIntent(ACTION_TOGGLE, 2))
                .addAction(android.R.drawable.ic_media_next, "Next",
                        serviceIntent(ACTION_NEXT, 3))
                .build();

        return notification;
    }

    private void updateNotification(boolean forceForeground) {
        Notification notification = buildNotification();
        if (notification == null) return;
        if (forceForeground || isPlayWhenReady() || isBuffering()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } else {
            stopForeground(false);
            NotificationManager manager =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) manager.notify(NOTIFICATION_ID, notification);
        }
    }
}
