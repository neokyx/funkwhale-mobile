package io.github.neokyx.funkwhalemobile;

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Lecteur de musique. Il continue quand l'écran est éteint ou l'app fermée, et se commande
 * aussi depuis la notification, l'écran verrouillé, un casque ou une voiture (MediaSession).
 * Tout l'état est modifié sur le fil principal ; seuls le réseau et les fichiers passent par io.
 */
public final class PlayerService extends Service {

    /** Prévient l'interface à chaque changement. */
    interface Listener {
        void onPlayer(String state);
    }

    final class Local extends Binder {
        PlayerService service() {
            return PlayerService.this;
        }
    }

    private static final String ACTION_TOGGLE = "io.github.neokyx.funkwhalemobile.TOGGLE";
    private static final String ACTION_NEXT = "io.github.neokyx.funkwhalemobile.NEXT";
    private static final String ACTION_PREVIOUS = "io.github.neokyx.funkwhalemobile.PREVIOUS";
    private static final String CHANNEL = "player";
    private static final int NOTIFICATION = 1;

    private static final String IDLE = "idle";
    private static final String LOADING = "loading";
    private static final String PLAYING = "playing";
    private static final String PAUSED = "paused";

    private static final int LIGHT_BITRATE = 128;
    /** « Précédent » revient d'abord au début du morceau, comme sur une platine CD. */
    private static final int RESTART_AFTER_MS = 4000;
    /** En pause, on garde la notification ce temps-là avant de laisser Android fermer le lecteur. */
    private static final long KEEP_PAUSED_MS = 15 * 60 * 1000;
    private static final long LISTENED_MAX_MS = 4 * 60 * 1000;
    private static final long RESYNC_MS = 5000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService images = Executors.newSingleThreadExecutor();
    private final PlayQueue queue = new PlayQueue();

    private Shared shared;
    private SharedPreferences prefs;
    private AtomicFile saved;
    private AudioManager audio;
    private NotificationManager notifications;
    private MediaSession session;
    private AudioFocusRequest focus;
    private Listener listener;

    private MediaPlayer player;
    private boolean prepared;
    private String status = IDLE;
    /** Vrai si la musique doit partir dès que le morceau est prêt. */
    private boolean wanted;
    private String error;
    /** Change à chaque chargement : une réponse arrivée trop tard est ignorée. */
    private int generation;
    private long anchor;
    private long anchorTime;
    private int skipped;
    private boolean retried;
    private boolean counted;
    private boolean resumeOnFocus;
    private boolean foreground;
    private boolean busy;
    private WifiManager.WifiLock wifi;
    private int sentRevision = -1;

    private long sleepAt;
    private boolean sleepAfterTrack;

    private String artAddress;
    private Bitmap art;

    @Override
    public void onCreate() {
        super.onCreate();
        shared = Shared.get(this);
        prefs = getSharedPreferences("player", Context.MODE_PRIVATE);
        saved = new AtomicFile(new File(getFilesDir(), "queue.json"));
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        notifications = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        wifi = ((WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE))
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "FunkwhaleMobile:player");
        wifi.setReferenceCounted(false);

        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.player),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        notifications.createNotificationChannel(channel);

        session = new MediaSession(this, "FunkwhaleMobile");
        session.setCallback(new Remote());
        session.setSessionActivity(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes())
                .setOnAudioFocusChangeListener(new FocusListener(), main)
                .build();
        restore();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return new Local();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE.equals(action)) toggle();
        else if (ACTION_NEXT.equals(action)) skip(true);
        else if (ACTION_PREVIOUS.equals(action)) skip(false);
        return START_NOT_STICKY;
    }

    /** L'écran est fermé pour de bon : sans musique en cours, le lecteur n'a plus de raison d'être. */
    @Override
    public boolean onUnbind(Intent intent) {
        listener = null;
        if (!wanted && !resumeOnFocus) stopSelf();
        return true; // Sinon Android ne préviendrait plus aux fermetures suivantes.
    }

    @Override
    public void onDestroy() {
        save();
        generation++;
        main.removeCallbacksAndMessages(null);
        release();
        setBusy(false);
        audio.abandonAudioFocusRequest(focus);
        session.release();
        notifications.cancel(NOTIFICATION);
        io.shutdown();
        images.shutdown();
        super.onDestroy();
    }

    void setListener(Listener listener) {
        this.listener = listener;
        sentRevision = -1;
    }

    /** Un écran qui se ferme ne doit pas couper la parole à celui qui vient de s'ouvrir. */
    void removeListener(Listener old) {
        if (listener == old) listener = null;
    }

    // --- Commandes de l'interface -----------------------------------------------

    /** Renvoie faux si la commande est inconnue. L'état à jour part ensuite par Listener. */
    boolean handle(String cmd, JSONObject args) throws JSONException {
        if ("playerState".equals(cmd)) sentRevision = -1;
        else if ("playerPlay".equals(cmd)) {
            queue.set(args.getJSONArray("tracks"), args.optInt("index", 0), args.optBoolean("shuffle"));
            skipped = 0;
            load(true, 0);
        } else if ("playerToggle".equals(cmd)) toggle();
        else if ("playerNext".equals(cmd)) skip(true);
        else if ("playerPrevious".equals(cmd)) skip(false);
        else if ("playerSeek".equals(cmd)) seek(args.getLong("position"));
        else if ("playerJump".equals(cmd)) {
            skipped = 0;
            if (queue.jump(args.getInt("index"))) load(true, 0);
        } else if ("playerAdd".equals(cmd)) {
            boolean empty = queue.size() == 0;
            queue.add(args.getJSONArray("tracks"), args.optBoolean("next"));
            if (empty) load(true, 0);
        } else if ("playerRemove".equals(cmd)) {
            boolean playing = wanted;
            if (queue.remove(args.getInt("index"))) {
                if (queue.current() == null) stop();
                else load(playing, 0);
            }
        } else if ("playerRepeat".equals(cmd)) queue.setRepeat(args.getString("mode"));
        else if ("playerShuffle".equals(cmd)) queue.setShuffle(args.getBoolean("on"));
        else if ("playerStop".equals(cmd)) stop();
        else if ("playerQuality".equals(cmd)) prefs.edit().putString("quality", args.getString("mode")).apply();
        else if ("playerSleep".equals(cmd)) setSleep(args.optInt("minutes"), args.optBoolean("track"));
        else return false;
        save();
        changed();
        return true;
    }

    private void toggle() {
        if (wanted) pause();
        else play();
    }

    private void play() {
        if (queue.current() == null) return;
        resumeOnFocus = false;
        if (player == null) {
            skipped = 0;
            load(true, anchor);
        } else {
            wanted = true;
            if (prepared) start();
            changed();
        }
    }

    private void pause() {
        long now = position();
        wanted = false;
        resumeOnFocus = false;
        if (player != null && prepared && player.isPlaying()) player.pause();
        setAnchor(now);
        status = queue.current() == null ? IDLE : PAUSED;
        setBusy(false);
        audio.abandonAudioFocusRequest(focus);
        save();
        changed();
    }

    /** next = faux pour « Précédent ». Demandé par l'utilisateur, donc même en répétition d'un titre. */
    private void skip(boolean next) {
        skipped = 0;
        if (!next && position() > RESTART_AFTER_MS) seek(0);
        else if (next ? queue.next(false) : queue.previous()) load(true, 0);
        else if (!next) seek(0);
        else {
            // Fin de la file : on s'arrête sur le premier morceau, prêt à repartir.
            queue.jump(0);
            load(false, 0);
        }
    }

    private void seek(long position) {
        long target = Math.max(0, duration() > 0 ? Math.min(position, duration()) : position);
        setAnchor(target);
        if (player != null && prepared) player.seekTo(target, MediaPlayer.SEEK_CLOSEST);
        watchListening();
        changed();
    }

    /** Vide la file et ferme la notification. */
    void stop() {
        generation++;
        wanted = false;
        release();
        queue.clear();
        status = IDLE;
        error = null;
        setAnchor(0);
        setSleep(0, false);
        setBusy(false);
        audio.abandonAudioFocusRequest(focus);
        session.setActive(false);
        leaveForeground(true);
        stopSelf(); // Reste en vie tant que l'écran y est relié.
        save();
        changed();
    }

    // --- Chargement d'un morceau --------------------------------------------------

    /** Prépare le morceau en cours, et le lance si autoplay. */
    private void load(boolean autoplay, long position) {
        retried = false;
        counted = false;
        open(autoplay, position);
    }

    private void open(final boolean autoplay, final long position) {
        final JSONObject track = queue.current();
        release();
        final int mine = ++generation;
        error = null;
        wanted = autoplay;
        setAnchor(position);
        if (track == null) {
            status = IDLE;
            changed();
            return;
        }
        loadArt(track.optString("cover", ""));
        if (!autoplay) {
            // Rien à télécharger tant que personne n'a demandé à écouter.
            status = PAUSED;
            save();
            changed();
            return;
        }
        status = LOADING;
        changed();
        final int bitrate = bitrate();
        io.execute(new Runnable() {
            @Override
            public void run() {
                FunkwhaleApi.Stream stream = null;
                FunkwhaleApi.Failure failure = null;
                try {
                    stream = shared.api.stream(track.optString("listen", ""), bitrate);
                } catch (FunkwhaleApi.Failure e) {
                    failure = e;
                }
                final FunkwhaleApi.Stream found = stream;
                final FunkwhaleApi.Failure why = failure;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mine != generation) return;
                        if (why != null) failed(why.code);
                        else prepare(found, position, mine);
                    }
                });
            }
        });
    }

    private void prepare(FunkwhaleApi.Stream stream, final long position, final int mine) {
        MediaPlayer p = new MediaPlayer();
        player = p;
        p.setAudioAttributes(attributes());
        p.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
        p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer ready) {
                if (mine != generation) return;
                prepared = true;
                skipped = 0;
                if (anchor > 0) ready.seekTo(anchor, MediaPlayer.SEEK_CLOSEST);
                if (wanted) start();
                else status = PAUSED;
                changed();
            }
        });
        p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer done) {
                if (mine == generation) ended();
            }
        });
        p.setOnInfoListener(new MediaPlayer.OnInfoListener() {
            @Override
            public boolean onInfo(MediaPlayer which, int what, int extra) {
                if (mine != generation || !prepared || !wanted) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    setAnchor(which.getCurrentPosition());
                    status = LOADING;
                    changed();
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    setAnchor(which.getCurrentPosition());
                    status = PLAYING;
                    changed();
                }
                return false;
            }
        });
        p.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener() {
            @Override
            public void onSeekComplete(MediaPlayer which) {
                if (mine != generation || !prepared) return;
                setAnchor(which.getCurrentPosition());
                changed();
            }
        });
        p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer which, int what, int extra) {
                if (mine == generation) broken();
                return true;
            }
        });
        try {
            Map<String, String> headers = new HashMap<String, String>();
            if (stream.authorization != null) headers.put("Authorization", stream.authorization);
            p.setDataSource(this, Uri.parse(stream.url), headers);
            p.prepareAsync();
        } catch (IOException e) {
            broken();
        } catch (IllegalStateException e) {
            broken();
        }
    }

    private void start() {
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            wanted = false; // Un appel est en cours, par exemple.
            status = PAUSED;
            changed();
            return;
        }
        player.start();
        setAnchor(player.getCurrentPosition());
        status = PLAYING;
        error = null;
        session.setActive(true);
        setBusy(true);
        watchListening();
        main.removeCallbacks(resync);
        main.postDelayed(resync, RESYNC_MS);
    }

    /** Le morceau est arrivé au bout. */
    private void ended() {
        if (sleepAfterTrack) {
            setSleep(0, false);
            if (!queue.next(true)) queue.jump(0);
            load(false, 0);
            pause();
            return;
        }
        if (queue.next(true)) {
            load(true, 0);
        } else {
            queue.jump(0);
            load(false, 0);
            pause();
        }
    }

    /** Connexion coupée ou fichier illisible : un second essai au même endroit, puis on renonce. */
    private void broken() {
        long at = estimate();
        if (!retried) {
            retried = true;
            open(wanted, at);
        } else {
            failed(prepared ? "network" : "unplayable");
        }
    }

    private void failed(String code) {
        JSONObject track = queue.current();
        generation++;
        release();
        // Un morceau retiré du serveur ne doit pas arrêter toute une liste.
        if ("unplayable".equals(code) && ++skipped < Math.min(queue.size(), 6) && queue.next(false)) {
            notice(track);
            load(true, 0);
            return;
        }
        pause();
        error = code;
        changed();
    }

    private void release() {
        prepared = false;
        main.removeCallbacks(listened);
        main.removeCallbacks(resync);
        if (player == null) return;
        player.reset();
        player.release();
        player = null;
    }

    private int bitrate() {
        String quality = prefs.getString("quality", "original");
        if ("light".equals(quality)) return LIGHT_BITRATE;
        if (!"saver".equals(quality)) return 0;
        ConnectivityManager network = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        return network.isActiveNetworkMetered() ? LIGHT_BITRATE : 0;
    }

    private static AudioAttributes attributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    // --- Position et durée ----------------------------------------------------------

    private void setAnchor(long position) {
        anchor = position;
        anchorTime = SystemClock.elapsedRealtime();
    }

    private long position() {
        if (PLAYING.equals(status) && player != null && prepared) return player.getCurrentPosition();
        return estimate();
    }

    /** Position calculée à l'horloge, pour quand le lecteur ne répond plus. */
    private long estimate() {
        long at = PLAYING.equals(status) ? anchor + SystemClock.elapsedRealtime() - anchorTime : anchor;
        long end = duration();
        return end > 0 ? Math.min(at, end) : at;
    }

    /** L'écran avance à l'horloge : on le recale si le son a pris du retard. */
    private final Runnable resync = new Runnable() {
        @Override
        public void run() {
            if (!PLAYING.equals(status) || player == null || !prepared) return;
            long now = player.getCurrentPosition();
            if (Math.abs(now - estimate()) > 800) {
                setAnchor(now);
                watchListening();
                changed();
            }
            main.postDelayed(this, RESYNC_MS);
        }
    };

    private long duration() {
        if (player != null && prepared && player.getDuration() > 0) return player.getDuration();
        JSONObject track = queue.current();
        return track == null ? 0 : track.optLong("duration") * 1000;
    }

    // --- Historique -------------------------------------------------------------------

    /** Un morceau compte comme écouté à la moitié, ou après quatre minutes. */
    private final Runnable listened = new Runnable() {
        @Override
        public void run() {
            final JSONObject track = queue.current();
            if (counted || track == null || !PLAYING.equals(status)) return;
            if (position() < Math.min(duration() / 2, LISTENED_MAX_MS) - 1500) {
                watchListening(); // Le son a pris du retard sur l'horloge.
                return;
            }
            counted = true;
            io.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        shared.api.listened(track.optLong("id"));
                    } catch (Exception e) {
                        // L'historique n'est pas essentiel : on n'interrompt pas la musique pour lui.
                    }
                }
            });
        }
    };

    private void watchListening() {
        main.removeCallbacks(listened);
        if (counted || !PLAYING.equals(status) || duration() <= 0) return;
        main.postDelayed(listened, Math.max(1000, Math.min(duration() / 2, LISTENED_MAX_MS) - position()));
    }

    // --- Minuteur d'arrêt ----------------------------------------------------------------

    private final Runnable sleep = new Runnable() {
        @Override
        public void run() {
            sleepAt = 0;
            pause();
        }
    };

    private void setSleep(int minutes, boolean track) {
        main.removeCallbacks(sleep);
        sleepAfterTrack = track;
        sleepAt = minutes > 0 ? SystemClock.elapsedRealtime() + minutes * 60000L : 0;
        if (minutes > 0) main.postDelayed(sleep, minutes * 60000L);
    }

    // --- Autres sons et casque --------------------------------------------------------------

    private final class FocusListener implements AudioManager.OnAudioFocusChangeListener {
        @Override
        public void onAudioFocusChange(int change) {
            if (change == AudioManager.AUDIOFOCUS_GAIN) {
                if (resumeOnFocus) play();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS) {
                if (wanted) pause();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && wanted) {
                long now = position();
                wanted = false;
                if (player != null && prepared && player.isPlaying()) player.pause();
                setAnchor(now);
                status = PAUSED;
                // On garde la demande de priorité pour être prévenu à la fin de l'appel.
                resumeOnFocus = true;
                changed();
            }
            // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK : Android baisse lui-même le volume.
        }
    }

    /** Casque débranché : on évite de faire profiter tout le wagon. */
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (wanted) pause();
        }
    };

    /** Pendant la lecture : surveiller le casque et garder le Wi-Fi éveillé, écran éteint compris. */
    private void setBusy(boolean on) {
        if (on == busy) return;
        busy = on;
        if (on) {
            registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            wifi.acquire();
        } else {
            unregisterReceiver(noisy);
            wifi.release();
        }
    }

    private final class Remote extends MediaSession.Callback {
        @Override
        public void onPlay() {
            if (!wanted) play();
        }

        @Override
        public void onPause() {
            if (wanted) pause();
        }

        @Override
        public void onSkipToNext() {
            skip(true);
        }

        @Override
        public void onSkipToPrevious() {
            skip(false);
        }

        @Override
        public void onSeekTo(long position) {
            seek(position);
        }

        @Override
        public void onStop() {
            pause();
        }
    }

    // --- Annonce de l'état ------------------------------------------------------------------

    /** Met à jour l'écran, la notification et la session d'Android. */
    private void changed() {
        updateSession();
        updateNotification();
        if (listener == null) return;
        try {
            JSONObject out = new JSONObject();
            out.put("status", status);
            out.put("wanted", wanted);
            out.put("index", queue.index());
            out.put("revision", queue.revision());
            out.put("position", position());
            out.put("duration", duration());
            out.put("repeat", queue.repeat());
            out.put("shuffle", queue.shuffled());
            out.put("quality", prefs.getString("quality", "original"));
            out.put("error", error == null ? JSONObject.NULL : error);
            out.put("sleep", sleepAfterTrack ? (Object) "track"
                    : sleepAt > 0 ? (Object) Math.max(0, sleepAt - SystemClock.elapsedRealtime()) : JSONObject.NULL);
            if (sentRevision != queue.revision()) {
                sentRevision = queue.revision();
                out.put("queue", queue.tracks());
            }
            listener.onPlayer(out.toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void notice(JSONObject track) {
        if (listener == null || track == null) return;
        try {
            listener.onPlayer(new JSONObject().put("skippedTitle", track.optString("title")).toString());
        } catch (JSONException e) {
            // Sans conséquence.
        }
    }

    private void updateSession() {
        JSONObject track = queue.current();
        int state = PLAYING.equals(status) ? PlaybackState.STATE_PLAYING
                : LOADING.equals(status) ? PlaybackState.STATE_BUFFERING
                : track != null ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_NONE;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP)
                .setState(state, position(), PLAYING.equals(status) ? 1f : 0f)
                .build());
        if (track == null) {
            session.setMetadata(null);
            return;
        }
        MediaMetadata.Builder data = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track.optString("title"))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, track.optString("artist"))
                .putString(MediaMetadata.METADATA_KEY_ALBUM, track.optString("album"))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration());
        if (art != null) data.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(data.build());
    }

    // --- Notification ---------------------------------------------------------------------------

    private void updateNotification() {
        main.removeCallbacks(expire);
        if (wanted) {
            enterForeground();
        } else if (foreground) {
            notifications.notify(NOTIFICATION, notification());
            main.postDelayed(expire, KEEP_PAUSED_MS);
        }
    }

    /** Longue pause : on libère le téléphone. La file est enregistrée, l'app la retrouvera. */
    private final Runnable expire = new Runnable() {
        @Override
        public void run() {
            if (wanted) return;
            release();
            leaveForeground(true);
            stopSelf();
        }
    };

    private void enterForeground() {
        if (foreground) {
            notifications.notify(NOTIFICATION, notification());
            return;
        }
        try {
            startService(new Intent(this, PlayerService.class)); // Pour survivre à la fermeture de l'écran.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION, notification());
            }
            foreground = true;
        } catch (IllegalStateException e) {
            // Android refuse un démarrage en arrière-plan : la musique joue, on réessaiera au prochain changement.
        }
    }

    private void leaveForeground(boolean remove) {
        if (foreground) stopForeground(remove ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
        foreground = false;
    }

    private Notification notification() {
        JSONObject track = queue.current();
        Notification.Builder out = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(track == null ? getString(R.string.app_name) : track.optString("title"))
                .setContentText(track == null ? "" : track.optString("artist"))
                .setSubText(track == null ? null : track.optString("album"))
                .setLargeIcon(art)
                .setContentIntent(session.getController().getSessionActivity())
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setOngoing(wanted)
                .addAction(action(R.drawable.ic_previous, R.string.previous, ACTION_PREVIOUS, 1))
                .addAction(wanted ? action(R.drawable.ic_pause, R.string.pause, ACTION_TOGGLE, 2)
                        : action(R.drawable.ic_play, R.string.play, ACTION_TOGGLE, 2))
                .addAction(action(R.drawable.ic_next, R.string.next, ACTION_NEXT, 3))
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Immediate.apply(out);
        return out.build();
    }

    /** À part, pour qu'Android 11 et moins ne charge jamais cette méthode. */
    @TargetApi(Build.VERSION_CODES.S)
    private static final class Immediate {
        static void apply(Notification.Builder builder) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
    }

    private Notification.Action action(int icon, int title, String action, int code) {
        PendingIntent intent = PendingIntent.getService(this, code,
                new Intent(this, PlayerService.class).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), getString(title), intent).build();
    }

    private void loadArt(final String address) {
        if (address.equals(artAddress)) return;
        artAddress = address;
        art = null;
        if (address.length() == 0) return;
        images.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap found;
                try {
                    byte[] bytes = shared.covers.get(address);
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                    options.inSampleSize = Math.max(1, Integer.highestOneBit(
                            Math.max(1, Math.max(options.outWidth, options.outHeight) / 600)));
                    options.inJustDecodeBounds = false;
                    found = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                } catch (FunkwhaleApi.Failure e) {
                    return;
                }
                final Bitmap bitmap = found;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!address.equals(artAddress) || bitmap == null) return;
                        art = bitmap;
                        updateSession();
                        if (foreground) notifications.notify(NOTIFICATION, notification());
                    }
                });
            }
        });
    }

    // --- File enregistrée ---------------------------------------------------------------------------

    private void save() {
        final byte[] bytes;
        try {
            bytes = queue.size() == 0 ? null
                    : queue.save().put("position", position()).toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException e) {
            return;
        }
        if (io.isShutdown()) return;
        io.execute(new Runnable() {
            @Override
            public void run() {
                if (bytes == null) {
                    saved.delete();
                    return;
                }
                FileOutputStream out = null;
                try {
                    out = saved.startWrite();
                    out.write(bytes);
                    saved.finishWrite(out);
                } catch (IOException e) {
                    if (out != null) saved.failWrite(out);
                }
            }
        });
    }

    private void restore() {
        try {
            JSONObject last = new JSONObject(new String(saved.readFully(), StandardCharsets.UTF_8));
            queue.restore(last);
            if (queue.current() == null) return;
            status = PAUSED;
            setAnchor(last.optLong("position"));
            loadArt(queue.current().optString("cover", ""));
        } catch (IOException e) {
            // Première utilisation.
        } catch (JSONException e) {
            saved.delete();
        }
    }
}
