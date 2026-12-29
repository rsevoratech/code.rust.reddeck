package com.rsevora.reddeck;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.VolumeProvider;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import java.util.Objects;

/**
 * What plays on the PC, on the phone's lock screen and among its messages, with the phone's own media keys. Android wants
 * a service for that; all it does is show what the app says and hand back what is pressed. It only listens to this app
 * and to the system.
 */
public final class OnAir extends Service {
    /** What to show. Without a length there is no line, and nothing to skip in. */
    static final class Show {
        String title, by;
        boolean on, skips;
        long at, dur;
        /** How loud it is, and the most it can be; less than 0 when that is not known. */
        int vol = -1, most = 100;
        Bitmap art;
    }

    interface Controls {
        void toggle(boolean on);
        void skip(int ms);
        void seek(long to);
        void volume(int n);
    }

    private static final String CHANNEL = "playing", TOGGLE = "toggle", BACK = "back", ON = "on";
    private static final int STEP = 5, SKIP = 10000;
    private static OnAir now;
    private static Show show;
    private static Controls to;
    /** Asked for, but not here yet. */
    private static boolean comes;

    private MediaSession session;
    private VolumeProvider loud;
    private PowerManager.WakeLock wake;
    private Show was;
    /** The picture of what is shown, small enough to be handed to the system. */
    private Bitmap art;

    /** Shows this from now on. It has to begin while the app can be seen. */
    static void show(Context c, Show s, Controls controls) {
        show = s;
        to = controls;
        if (now != null) now.update();
        else if (!comes) {
            comes = true;
            c.startForegroundService(new Intent(c, OnAir.class));
        }
    }

    static void end() {
        show = null;
        to = null;
        if (now != null) now.leave();
    }

    static boolean here() {
        return now != null || comes;
    }

    /** While the app is not seen the phone may sleep, and with it the link; this keeps both awake. */
    static void awake(boolean on) {
        if (now == null || now.wake == null || on == now.wake.isHeld()) return;
        if (on) now.wake.acquire(6 * 3600_000L);
        else now.wake.release();
    }

    @Override
    public void onCreate() {
        now = this;
        comes = false;
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "What plays on the PC", NotificationManager.IMPORTANCE_LOW));
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RedDeck:playing");
        wake.setReferenceCounted(false);
        session = new MediaSession(this, "Red Deck");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (to != null) to.toggle(true);
            }

            @Override
            public void onPause() {
                if (to != null) to.toggle(false);
            }

            @Override
            public void onStop() {
                onPause();
            }

            @Override
            public void onSeekTo(long at) {
                if (to != null) to.seek(at);
            }

            @Override
            public void onRewind() {
                if (to != null) to.skip(-SKIP);
            }

            @Override
            public void onFastForward() {
                if (to != null) to.skip(SKIP);
            }
        });
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if (a == null) {
            // Android insists that something is shown once it was started, even if it is over already.
            startForeground(1, note(show == null ? new Show() : show));
            if (show == null) leave();
            else update();
        } else if (to != null) {
            if (a.equals(TOGGLE)) to.toggle(show != null && !show.on);
            else to.skip(a.equals(BACK) ? -SKIP : SKIP);
        } else leave();
        return START_NOT_STICKY;
    }

    private void leave() {
        if (wake.isHeld()) wake.release();
        if (now == this) now = null; // what comes next needs a new one
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (wake.isHeld()) wake.release();
        session.release();
        if (now == this) now = null;
    }

    private void update() {
        Show s = show, o = was;
        was = s;
        boolean same = o != null && Objects.equals(s.title, o.title) && Objects.equals(s.by, o.by) && s.art == o.art && s.dur == o.dur && s.skips == o.skips;
        if (!same) {
            if (o == null || s.art != o.art) art = small(s.art);
            MediaMetadata.Builder m = new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, s.title).putString(MediaMetadata.METADATA_KEY_ARTIST, s.by)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, s.dur > 0 ? s.dur : -1);
            if (art != null) m.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
            session.setMetadata(m.build());
        }
        long can = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE;
        if (s.skips) can |= PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD;
        session.setPlaybackState(new PlaybackState.Builder().setActions(can)
                .setState(s.on ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, s.dur > 0 ? s.at : PlaybackState.PLAYBACK_POSITION_UNKNOWN, s.on ? 1 : 0, SystemClock.elapsedRealtime()).build());
        volume(s);
        if (!same || s.on != o.on) getSystemService(NotificationManager.class).notify(1, note(s));
    }

    private static Bitmap small(Bitmap b) {
        float k = b == null ? 1 : 512f / Math.max(b.getWidth(), b.getHeight());
        return k >= 1 ? b : Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true);
    }

    /** The phone's volume keys turn the PC up and down, not the phone. */
    private void volume(Show s) {
        if (s.vol < 0) {
            if (loud != null) session.setPlaybackToLocal(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build());
            loud = null;
            return;
        }
        int at = Math.round(s.vol / (float) STEP), most = s.most / STEP;
        if (loud != null && loud.getMaxVolume() == most) {
            if (loud.getCurrentVolume() != at) loud.setCurrentVolume(at);
            return;
        }
        loud = new VolumeProvider(VolumeProvider.VOLUME_CONTROL_ABSOLUTE, most, at) {
            @Override
            public void onAdjustVolume(int by) {
                if (by != 0) onSetVolumeTo(getCurrentVolume() + by);
            }

            @Override
            public void onSetVolumeTo(int n) {
                n = Math.max(0, Math.min(getMaxVolume(), n));
                setCurrentVolume(n);
                if (to != null) to.volume(n * STEP);
            }
        };
        session.setPlaybackToRemote(loud);
    }

    private Notification note(Show s) {
        PendingIntent app = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.MediaStyle style = new Notification.MediaStyle().setMediaSession(session.getSessionToken());
        Notification.Builder b = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_tv).setContentTitle(s.title).setContentText(s.by).setLargeIcon(art)
                .setContentIntent(app).setVisibility(Notification.VISIBILITY_PUBLIC).setShowWhen(false).setOngoing(true).setColor(Ui.RED).setCategory(Notification.CATEGORY_TRANSPORT);
        if (s.skips) b.addAction(act(R.drawable.ic_back10, "Back 10 seconds", BACK));
        b.addAction(act(s.on ? R.drawable.ic_pause : R.drawable.ic_play, s.on ? "Pause" : "Play", TOGGLE));
        if (s.skips) b.addAction(act(R.drawable.ic_skip10, "Forward 10 seconds", ON));
        return b.setStyle(s.skips ? style.setShowActionsInCompactView(0, 1, 2) : style.setShowActionsInCompactView(0)).build();
    }

    private Notification.Action act(int icon, String name, String what) {
        PendingIntent p = PendingIntent.getService(this, 0, new Intent(this, OnAir.class).setAction(what), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), name, p).build();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
