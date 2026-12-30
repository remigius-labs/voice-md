package local.voicemd;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Records, transcribes and saves; a foreground service, so it goes on with the screen off. */
public final class RecService extends Service {
    interface Listener {
        /** full: the whole note; solid: how much of it is final (the rest is a guess). */
        void onText(String full, int solid);
        void onPaused();
        void onEnd(Uri note, String error);
    }

    static final String STOP = "stop", PAUSE = "pause";
    private static final int RATE = 16000;
    private static final float[] END = new float[0];
    private static final Handler ui = new Handler(Looper.getMainLooper());

    // Written on the main thread
    static Listener listener;
    static boolean active;          // from start until everything is saved
    static volatile boolean recording;
    static volatile boolean paused;
    static long since;              // start, moved on by every pause
    private static long pausedAt;
    private static volatile boolean discard;
    // Set before starting; changed on the IO thread while recording
    static volatile Uri target;              // null: the note called `name`, made if it isn't there
    static volatile String name = "";
    static volatile String base = "";
    // The latest text, for a screen that opens later
    static String lastFull = "";
    static int lastSolid;

    private final LinkedBlockingQueue<float[]> queue = new LinkedBlockingQueue<>();
    private PowerManager.WakeLock wake;
    private volatile String error;

    static void begin(Context c, Uri target, String name, String base) {
        if (active) return;
        active = true;
        recording = true;
        paused = false;
        discard = false;
        since = SystemClock.elapsedRealtime();
        WaveView.reset();
        RecService.target = target;
        RecService.name = name;
        RecService.base = base;
        lastFull = base;
        lastSolid = base.length();
        try {
            c.startForegroundService(new Intent(c, RecService.class));
        } catch (RuntimeException e) {
            active = recording = false;
            if (listener != null) listener.onEnd(target, "Could not start recording: " + e.getMessage());
        }
    }

    static void end() { recording = false; }

    /** Stops and deletes the note. */
    static void discard() { discard = true; recording = false; }

    /** On the IO thread, where the note is saved too: later text goes to the new name. Returns the note, null if not made yet. */
    static Uri rename(Context c, String to) throws Exception {
        if (target != null) target = Notes.rename(c, target, to);
        name = to;
        return target;
    }

    /** Pauses, or goes on. */
    static void pause(Context c) { c.startService(new Intent(c, RecService.class).setAction(PAUSE)); }

    static long elapsed() { return (paused ? pausedAt : SystemClock.elapsedRealtime()) - since; }

    private void togglePause() {
        if (!recording) return;
        long now = SystemClock.elapsedRealtime();
        if (paused) since += now - pausedAt;
        else pausedAt = now;
        paused = !paused;
        getSystemService(NotificationManager.class).notify(1, notification());
        if (listener != null) listener.onPaused();
    }

    /** Obsidian's default name for a daily note. */
    static String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && STOP.equals(i.getAction())) {
            end();
            if (!active) stopSelf();
            return START_NOT_STICKY;
        }
        if (i != null && PAUSE.equals(i.getAction())) {
            if (active) togglePause(); else stopSelf();
            return START_NOT_STICKY;
        }
        if (wake != null) return START_NOT_STICKY;
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(1, notification());
        } catch (RuntimeException e) {
            error = "Could not start recording: " + e.getMessage();
            done();
            return START_NOT_STICKY;
        }
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "voicemd:rec");
        wake.acquire();
        new Thread(this::listen, "mic").start();
        new Thread(this::transcribe, "engine").start();
        return START_NOT_STICKY;
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RecService.class).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause = PendingIntent.getService(this, 2, new Intent(this, RecService.class).setAction(PAUSE),
                PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, "rec").setSmallIcon(R.drawable.mic)
                .setContentTitle(paused ? "Paused" : "Recording").setContentIntent(open).setOngoing(true)
                .setUsesChronometer(!paused).setShowWhen(!paused).setWhen(System.currentTimeMillis() - elapsed()).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(null, paused ? "Resume" : "Pause", pause).build())
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build());
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    /** Mic thread: only reads audio, so a slow moment in the engine never loses any. */
    @SuppressLint("MissingPermission")
    private void listen() {
        AudioRecord r = null;
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE * 2 * 2));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("the mic is not available");
            r.startRecording();
            short[] s = new short[RATE * WaveView.STEP_MS / 1000];
            while (recording) {
                if (paused) {
                    r.stop();
                    queue.add(new float[RATE / 2]);  // a short silence, so words on both sides stay apart
                    while (paused && recording) SystemClock.sleep(30);
                    if (!recording) break;
                    r.startRecording();
                }
                int n = r.read(s, 0, s.length);
                if (n < 0) throw new IllegalStateException("the mic stopped (" + n + ")");
                if (n == 0) continue;
                float[] f = new float[n];
                for (int k = 0; k < n; k++) f[k] = s[k] / 32768f;
                queue.add(f);
                WaveView.add(Transcript.level(f));
            }
        } catch (Exception e) {
            error = "Recording problem: " + e.getMessage();
            recording = false;
        } finally {
            if (r != null) r.release();
            queue.add(END);
        }
    }

    private String model(String name) throws Exception {
        File f = new File(getNoBackupFilesDir(), name);
        if (!f.exists()) {
            File t = new File(getNoBackupFilesDir(), name + ".part");
            try (InputStream in = new GZIPInputStream(getAssets().open(name + ".bin")); OutputStream o = new FileOutputStream(t)) {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            }
            if (!t.renameTo(f)) throw new IllegalStateException("could not unpack " + name);
        }
        return f.getPath();
    }

    private void transcribe() {
        Transcript t = new Transcript();
        String saved = "";
        try {
            if (target == null) Notes.IO.submit(() -> {  // after any edit still being saved
                target = Notes.find(this, name);
                if (target != null) base = Notes.read(this, target);
                return null;
            }).get();
            show(t);
            String e = Engine.load(model("asr1"), model("vad1"), model("par1"));
            if (e == null) e = Engine.start();
            if (e != null) throw new IllegalStateException(e);
            long last = 0;
            for (float[] x; (x = queue.take()) != END && !discard; ) {
                if (!apply(t, Engine.push(x, x.length))) continue;
                show(t);
                long now = SystemClock.elapsedRealtime();
                if (now - last > 1500) { saved = save(t.text(), saved); last = now; }
            }
            if (!discard) {
                apply(t, Engine.finish());
                t.guess("");
                show(t);
            }
        } catch (Throwable e) {
            recording = false;
            error = "Problem: " + e.getMessage();
        }
        String text = t.text();
        saved = save(text, saved);
        ui.post(this::done);
    }

    private static boolean apply(Transcript t, byte[] json) throws Exception {
        JSONArray ev = new JSONArray(new String(json, StandardCharsets.UTF_8));
        boolean changed = false;
        for (int i = 0; i < ev.length(); i++) {
            JSONObject o = ev.getJSONObject(i);
            String type = o.getString("type");
            if (type.equals("eou")) continue;
            changed = true;
            if (type.equals("partial")) {
                StringBuilder g = new StringBuilder();
                for (String k : new String[] {"open", "tail"}) {
                    JSONArray w = o.getJSONArray(k);
                    for (int j = 0; j < w.length(); j++) Transcript.add(g, w.getJSONObject(j).getString("text"), w.getJSONObject(j).optBoolean("join"));
                }
                t.guess(g.toString());
            } else {
                if (type.equals("replace")) t.clear();
                JSONArray w = o.getJSONArray("words");
                for (int j = 0; j < w.length(); j++) t.commit(w.getJSONObject(j).getString("text"), w.getJSONObject(j).optBoolean("join"));
                t.guess("");  // a new guess follows if there is one
            }
        }
        return changed;
    }

    private void show(Transcript t) {
        String full = Transcript.append(base, t.text());
        int solid = Math.min(full.length(), Transcript.append(base, t.finalText()).length());
        ui.post(() -> {
            lastFull = full;
            lastSolid = solid;
            if (listener != null) listener.onText(full, solid);
        });
    }

    /** Puts the text in the note, keeping whatever else changed there meanwhile. Returns the text now on disk. */
    private String save(String text, String saved) {
        if (discard || text.isEmpty() || text.equals(saved)) return saved;
        try {
            return Notes.IO.submit(() -> {
                String now = "";
                if (target == null) target = Notes.create(this, name);
                else now = Notes.read(this, target);
                Notes.write(this, target, Transcript.merge(now, saved, text));
                return text;
            }).get();
        } catch (Exception e) {
            error = "Could not save: " + e.getMessage();
            return saved;
        }
    }

    private void done() {
        if (discard) {
            discard = false;
            Notes.IO.execute(() -> {
                try {
                    if (target != null) Notes.delete(this, target);
                    target = null;
                    error = null;
                } catch (Exception e) { error = "Could not delete: " + e.getMessage(); }
                ui.post(this::done);
            });
            return;
        }
        active = recording = false;
        if (wake != null && wake.isHeld()) wake.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if (listener != null) listener.onEnd(target, error);
    }
}
