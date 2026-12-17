package com.example.ytdl;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs the download queue.
 *
 * A foreground service rather than an executor in the activity, because a queue that dies
 * with the screen isn't a queue and a notification needs something alive to belong to.
 * Everything goes through here, including single-file downloads that once went to
 * DownloadManager — two mechanisms meant two progress models and two backgrounding
 * behaviours, which is worse than either alone.
 */
public class DownloadService extends Service {

    public static final String EXTRA_ACTION = "action";
    public static final String EXTRA_TASK_ID = "taskId";
    public static final String ACTION_PAUSE = "pause";
    public static final String ACTION_RESUME = "resume";
    public static final String ACTION_CANCEL = "cancel";
    private static final String PREFS = "downloader_prefs";
    private static final String PREF_WIFI_ONLY = "wifi_only";
    private static final String PREF_PAUSE_AFTER_CURRENT = "pause_after_current";
    private static final String PREF_FGS_RESUME_REQUIRED = "fgs_resume_required";
    private static final int TIMEOUT_NOTIFICATION_ID = 67;

    /** What kind of file was asked for. */
    public enum Kind {
        HLS,      // a public, unencrypted HLS VOD manifest
        MERGE,    // video-only stream + a chosen audio track, muxed together
        MUXED,    // a progressive stream that already has audio
        DIRECT,   // an HTTP(S) public video file or HTML5 page source
        MEGA,     // a public MEGA file, decrypt + verify before MediaStore
        AUDIO,    // audio track on its own
        MP3,      // audio encoded to MP3 with metadata / optional cover
        SUBTITLE  // caption file on its own
    }

    /**
     * What the user asked for, in terms that survive the stream URLs expiring.
     *
     * This is the point of the whole redesign. A Task used to *be* two URLs; now it's a page
     * plus an intention, and the URLs are a cache. That's what lets a playlist item exist
     * before it's ever been extracted, and lets a task paused overnight re-derive itself
     * rather than fail.
     */
    public static final class Spec {
        public final Kind kind;
        /** Target height for MERGE/MUXED. Nearest at or below wins — see Streams.pickHeight. */
        public final int height;
        /** Explicitly chosen track, or null for whatever ranks best on the day. */
        public final String audioTrackId;
        /** Language tag for SUBTITLE. */
        public final String subtitleTag;
        /** Target MP3 bitrate in kbps. */
        public final int bitrateKbps;
        public final String label;

        private Spec(final Kind kind, final int height, final String audioTrackId,
                     final String subtitleTag, final int bitrateKbps, final String label) {
            this.kind = kind;
            this.height = height;
            this.audioTrackId = audioTrackId;
            this.subtitleTag = subtitleTag;
            this.bitrateKbps = bitrateKbps;
            this.label = label;
        }

        // Factories rather than one wide constructor: most fields are meaningless for most
        // kinds, and a call site passing three nulls says nothing about which kind it is.
        public static Spec hls() {
            return new Spec(Kind.HLS, 0, null, null, 0, "HLS");
        }

        public static Spec merge(final int height, final String audioTrackId,
                                 final String label) {
            return new Spec(Kind.MERGE, height, audioTrackId, null, 0, label);
        }

        public static Spec muxed(final int height, final String label) {
            return new Spec(Kind.MUXED, height, null, null, 0, label);
        }

        public static Spec direct(final int videoIndex, final String label) {
            if (videoIndex < 0 || videoIndex >= 12) {
                throw new IllegalArgumentException("Invalid public video source index");
            }
            // height holds the stable discovered source index for DIRECT only.
            return new Spec(Kind.DIRECT, videoIndex, null, null, 0, label);
        }

        public static Spec mega() {
            return new Spec(Kind.MEGA, 0, null, null, 0, "MEGA");
        }

        public static Spec audio(final String audioTrackId, final String label) {
            return new Spec(Kind.AUDIO, 0, audioTrackId, null, 0, label);
        }

        public static Spec mp3(final int bitrateKbps) {
            final int bitrate = bitrateKbps >= 256 ? 320 : bitrateKbps <= 160 ? 128 : 192;
            return new Spec(Kind.MP3, 0, null, null, bitrate, "MP3 " + bitrate);
        }

        public static Spec subtitle(final String tag, final String label) {
            return new Spec(Kind.SUBTITLE, 0, null, tag, 0, label);
        }

        JSONObject toJson() throws JSONException {
            final JSONObject o = new JSONObject();
            o.put("kind", kind.name());
            o.put("height", height);
            o.putOpt("audioTrackId", audioTrackId);
            o.putOpt("subtitleTag", subtitleTag);
            o.put("bitrateKbps", bitrateKbps);
            o.put("label", label);
            return o;
        }

        static Spec fromJson(final JSONObject o) throws JSONException {
            return new Spec(Kind.valueOf(o.getString("kind")), o.getInt("height"),
                    o.isNull("audioTrackId") ? null : o.getString("audioTrackId"),
                    o.isNull("subtitleTag") ? null : o.getString("subtitleTag"),
                    o.optInt("bitrateKbps", 0), o.getString("label"));
        }
    }

    public enum State {
        QUEUED("Queued"),
        RESOLVING("Resolving"),
        VIDEO("Video"),
        AUDIO("Audio"),
        MERGING("Merging"),
        ENCODING("Encoding"),
        CONVERTING("Converting"),
        SAVING("Saving"),
        PAUSED("Paused"),
        DONE("Saved"),
        FAILED("Failed"),
        CANCELLED("Cancelled");

        public final String label;

        State(final String label) {
            this.label = label;
        }

        public boolean finished() {
            return this == DONE || this == FAILED || this == CANCELLED;
        }

        /** A worker thread is inside this task right now. */
        public boolean active() {
            return this == RESOLVING || this == VIDEO || this == AUDIO
                    || this == MERGING || this == ENCODING || this == CONVERTING
                    || this == SAVING;
        }

        /** Transferring bytes, so a byte count and a rate mean something. */
        public boolean transferring() {
            return this == VIDEO || this == AUDIO;
        }
    }

    enum PublicationSource {
        VIDEO, MERGED, PUBLIC_HLS, MP3, SUBTITLE;

        File file(Context context, Task task) {
            switch (this) {
                case VIDEO: return videoTemp(context, task);
                case MERGED: return mergedTemp(context, task);
                case PUBLIC_HLS: return PublicHls.outputFile(context, task.id);
                case MP3: return mp3Temp(context, task);
                case SUBTITLE: return subtitleTemp(context, task);
                default: throw new AssertionError(this);
            }
        }
    }

    private static final class CompletedOutput {
        final PublicationSource source;
        final long bytes;
        final long modifiedAt;

        CompletedOutput(PublicationSource source, long bytes, long modifiedAt) {
            this.source = source;
            this.bytes = bytes;
            this.modifiedAt = modifiedAt;
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("source", source.name())
                    .put("bytes", bytes).put("modifiedAt", modifiedAt);
        }

        static CompletedOutput fromJson(JSONObject json) {
            if (json == null || json.optLong("bytes", 0) <= 0) return null;
            try {
                return new CompletedOutput(PublicationSource.valueOf(json.optString("source")),
                        json.optLong("bytes"), json.optLong("modifiedAt", -1));
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }

        boolean matches(File file) {
            return file.isFile() && file.canRead() && file.length() == bytes
                    && file.lastModified() == modifiedAt;
        }
    }

    /** A queued download. Mutable fields are volatile: the worker writes, the UI polls. */
    public static final class Task {
        public final long id;
        /** The durable identity. Everything else can be re-derived from this. */
        public final String pageUrl;
        public final Spec spec;

        /** Provisional for playlist items until the worker resolves them. */
        public volatile String title;

        // Cache, not identity. Null means "not resolved yet"; stale means "resolve again".
        volatile String videoUrl;
        volatile String audioUrl;
        volatile String extension = "mp4";
        volatile String mimeType = "video/mp4";
        public volatile String outputUri;
        public volatile String artist = "";
        public volatile String coverUrl = "";

        /**
         * Byte lengths from the first successful attempt, so a re-derived URL that serves
         * something different fails loudly instead of corrupting the partial on disk.
         */
        volatile long expectedVideoBytes = -1;
        volatile long expectedAudioBytes = -1;
        private volatile CompletedOutput completedOutput;

        public volatile State state = State.QUEUED;
        public volatile long done;
        volatile String hlsCheckpoint;
        long hlsSavedAt;
        volatile String interruptedStage;
        private int previousPid;
        private long previousSave;
        private String exitHint;

        static String describeExit(int reason) {
            switch (reason) {
                case android.app.ApplicationExitInfo.REASON_LOW_MEMORY: return "Low memory";
                case android.app.ApplicationExitInfo.REASON_CRASH: return "App crash";
                case android.app.ApplicationExitInfo.REASON_CRASH_NATIVE: return "Native crash";
                case android.app.ApplicationExitInfo.REASON_ANR: return "App unresponsive";
                case android.app.ApplicationExitInfo.REASON_USER_REQUESTED: return "Stopped by user or system";
                default: return null;
            }
        }

        void readExitHint(Context context) {
            if (Build.VERSION.SDK_INT < 30 || previousPid <= 0 || previousSave <= 0) return;
            try {
                android.app.ActivityManager manager = context.getSystemService(android.app.ActivityManager.class);
                if (manager == null) return;
                for (android.app.ApplicationExitInfo info :
                        manager.getHistoricalProcessExitReasons(null, previousPid, 1)) {
                    if (info.getTimestamp() >= previousSave && info.getPid() == previousPid
                            && context.getPackageName().equals(info.getProcessName()))
                        exitHint = describeExit(info.getReason());
                }
            } catch (RuntimeException unavailable) {
                // Exit history is optional. Never block queue recovery on it.
            }
        }

        String recoveryDetail() {
            if (state != State.PAUSED) return null;
            String prefix = exitHint == null ? "" : exitHint + " · ";
            if (completedOutput != null && completedOutput.source == PublicationSource.PUBLIC_HLS)
                return prefix + "Saving interrupted · Resume checks the MP4";
            if (hlsCheckpoint != null) return prefix + "Resume checks saved segments before MP4 conversion";
            if (hlsCount > 0) return prefix + hlsCompleted + "/" + hlsCount + " segments at last save";
            return interruptedStage == null ? null : prefix + interruptedStage;
        }
        volatile int hlsCompleted, hlsCount;
        volatile long hlsActivity;
        long hlsNotifyAt;

        void recordHls(long bytes, long network, int complete, int count, long now) {
            if (bytes != done || complete != hlsCompleted || count != hlsCount) hlsActivity = now;
            done = bytes;
            hlsCount = count;
            hlsCompleted = complete;
            if (rateAt == 0 || now - rateAt >= 1000) {
                if (rateAt != 0) bytesPerSecond = Math.max(0, network - rateBytes) * 1000 / (now - rateAt);
                rateAt = now;
                rateBytes = network;
            }
        }

        String hlsStatus(long now) {
            String detail = hlsCount == 0 ? "Loading playlist" :
                    percent() + "% · " + hlsCompleted + "/" + hlsCount + " segments · " + Ui.bytes(done);
            if (now - hlsActivity >= 15000) return detail + " · Waiting for data";
            return bytesPerSecond > 0 ? detail + " · " + Ui.bytes(bytesPerSecond) + "/s" : detail;
        }
        public volatile long total = -1;
        public volatile long bytesPerSecond;
        public volatile String error;
        public volatile boolean cancelled;
        public volatile boolean pauseRequested;

        long rateAt;
        long rateBytes;

        public Task(final String pageUrl, final String title, final Spec spec) {
            this(NEXT_ID.getAndIncrement(), pageUrl, title, spec);
        }

        private Task(final long id, final String pageUrl, final String title, final Spec spec) {
            this.id = id;
            this.pageUrl = pageUrl;
            this.title = title;
            this.spec = spec;
        }

        JSONObject toJson() throws JSONException {
            final JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("pageUrl", pageUrl);
            o.put("title", title);
            o.put("spec", spec.toJson());
            // Kept even though they may be stale: if they still work, a restored task saves
            // a request; if they don't, the 403 path re-derives them anyway.
            if (!Pornhub.isPornhubUrl(pageUrl)) o.putOpt("videoUrl", videoUrl);
            o.putOpt("audioUrl", audioUrl);
            o.put("extension", extension);
            o.put("mimeType", mimeType);
            o.putOpt("outputUri", outputUri);
            o.put("artist", artist);
            o.put("coverUrl", coverUrl);
            o.put("expectedVideoBytes", expectedVideoBytes);
            o.put("expectedAudioBytes", expectedAudioBytes);
            final CompletedOutput completed = completedOutput;
            if (completed != null) o.put("completedOutput", completed.toJson());
            if (state.active()) {
                o.put("workerPid", android.os.Process.myPid());
                o.put("workerSavedAt", System.currentTimeMillis());
            }
            o.putOpt("exitHint", exitHint);
            o.putOpt("interruptedStage", interruptedStage);
            o.put("state", state.name());
            o.putOpt("hlsCheckpoint", hlsCheckpoint);
            o.put("hlsCompleted", hlsCompleted);
            o.put("hlsCount", hlsCount);
            o.put("done", done);
            o.put("total", total);
            o.putOpt("error", error);
            return o;
        }

        static Task fromJson(final JSONObject o) throws JSONException {
            final Task t = new Task(o.getLong("id"), o.getString("pageUrl"),
                    o.getString("title"), Spec.fromJson(o.getJSONObject("spec")));
            t.videoUrl = o.isNull("videoUrl") ? null : o.getString("videoUrl");
            t.audioUrl = o.isNull("audioUrl") ? null : o.getString("audioUrl");
            t.extension = o.optString("extension", "mp4");
            t.mimeType = o.optString("mimeType", "video/mp4");
            t.outputUri = o.isNull("outputUri") ? null : o.optString("outputUri", null);
            t.artist = o.optString("artist", "");
            t.coverUrl = o.optString("coverUrl", "");
            t.expectedVideoBytes = o.optLong("expectedVideoBytes", -1);
            t.expectedAudioBytes = o.optLong("expectedAudioBytes", -1);
            t.completedOutput = CompletedOutput.fromJson(o.optJSONObject("completedOutput"));
            t.hlsCheckpoint = o.optString("hlsCheckpoint", null);
            t.hlsCompleted = o.optInt("hlsCompleted", 0);
            t.hlsCount = o.optInt("hlsCount", 0);
            t.done = o.optLong("done", 0);
            t.total = o.optLong("total", -1);
            t.error = o.isNull("error") ? null : o.getString("error");

            final State saved = State.valueOf(o.getString("state"));
            // A task that was mid-transfer when the process died has a valid partial on
            // disk — the file is append-only and is only deleted on cancel or failure. That
            // is exactly the pause invariant, so a killed transfer and a paused one are the
            // same situation and restore identically. Crash recovery comes free.
            t.state = saved.active() ? State.PAUSED : saved;
            if (saved.active()) {
                t.previousPid = o.optInt("workerPid", 0);
                t.previousSave = o.optLong("workerSavedAt", 0);
            } else {
                t.exitHint = o.optString("exitHint", null);
            }
            t.interruptedStage = saved.active() ? "Interrupted during " + saved.label
                    : o.optString("interruptedStage", null);
            return t;
        }

        /** Pre-resolved by the activity, which already extracted to show you the list. */
        public Task metadata(final String artist, final String coverUrl) {
            this.artist = artist == null ? "" : artist;
            this.coverUrl = coverUrl == null ? "" : coverUrl;
            return this;
        }

        public void preResolve(final String videoUrl, final String audioUrl,
                               final String extension, final String mimeType) {
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.extension = extension;
            this.mimeType = mimeType;
        }

        public String formatLabel() {
            return spec.label;
        }

        int displayedPercent() {
            if (state == State.DONE) return 100;
            return hlsCount > 0 ? Math.min(99, percent()) : percent();
        }

        public int percent() {
            int count = hlsCount;
            if (total <= 0 && count > 0) return Math.min(100, hlsCompleted * 100 / count);
            if (total <= 0) {
                return 0;
            }
            return (int) Math.min(100, done * 100 / total);
        }
    }

    private static final AtomicLong NEXT_ID = new AtomicLong(1);
    private static final String CHANNEL_ID = "downloads";
    private static final int NOTIFICATION_ID = 1;

    private static final List<Task> TASKS = Collections.synchronizedList(new ArrayList<>());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    /** Maintenance must not delete task files while transfers can start or run. */
    static final java.util.concurrent.locks.ReentrantLock CACHE_MAINTENANCE_LOCK =
            new java.util.concurrent.locks.ReentrantLock();
    static boolean isWorkerRunning() { return RUNNING.get(); }
    private static final AtomicBoolean PAUSE_AFTER_CURRENT = new AtomicBoolean(false);

    // ---------------------------------------------------------------- persistence

    private static final String QUEUE_FILE = "queue.json";
    private static final Object IO_LOCK = new Object();
    private static boolean loaded;
    private ConnectivityManager.NetworkCallback networkCallback;
    private volatile boolean foregroundReady;
    private volatile boolean serviceStopping;
    /** Set by the Android 15+ dataSync time-budget callback, visible to worker checkpoints. */
    private volatile boolean timeoutRequested;
    private volatile Task processingTask;

    /**
     * Reads the queue back from disk. Called from both the activity and the service, since
     * either can be the first thing alive in a fresh process.
     *
     * Without this, expiry-proof resume was a claim rather than a feature: the queue lived
     * in a static list, so swiping the app away or letting Android reclaim the process took
     * every paused task with it and left its partial files orphaned in cache forever. Pausing
     * overnight is precisely the case where the process won't survive.
     */
    /**
     * Decode records independently so one corrupt item cannot discard healthy downloads.
     * Reserve IDs even for malformed records, protecting their partial cache files from
     * being reused after recovery.
     */
    static final class RestoredQueue {
        final List<Task> tasks;
        final long nextId;

        RestoredQueue(final List<Task> tasks, final long nextId) {
            this.tasks = tasks;
            this.nextId = nextId;
        }
    }

    static RestoredQueue decodeQueue(final JSONArray array) {
        final List<Task> restored = new ArrayList<>();
        final Set<Long> seen = new HashSet<>();
        long highestId = 0;
        for (int i = 0; i < array.length(); i++) {
            try {
                final JSONObject record = array.getJSONObject(i);
                final long id = record.getLong("id");
                if (id <= 0 || id == Long.MAX_VALUE) {
                    throw new JSONException("Invalid task ID");
                }
                highestId = Math.max(highestId, id);
                final Task task = Task.fromJson(record);
                if (!seen.add(id)) {
                    throw new JSONException("Duplicate task ID");
                }
                restored.add(task);
            } catch (final Exception e) {
                android.util.Log.w("DownloadService",
                        "Skipping invalid queue item " + i, e);
            }
        }
        return new RestoredQueue(restored, highestId + 1);
    }

    public static synchronized void ensureLoaded(final Context context) {
        if (loaded) {
            return;
        }
        loaded = true;

        synchronized (IO_LOCK) {
            try {
                final String contents = new QueueFileStore(
                        new File(context.getFilesDir(), QUEUE_FILE)).read();
                final RestoredQueue restored = decodeQueue(new JSONArray(contents));
                for (Task item : restored.tasks) item.readExitHint(context);
                synchronized (TASKS) {
                    TASKS.clear();
                    TASKS.addAll(restored.tasks);
                }
                NEXT_ID.updateAndGet(current -> Math.max(current, restored.nextId));
            } catch (final java.io.FileNotFoundException missing) {
                // First launch: no queue to restore.
                return;
            } catch (final Exception e) {
                // Preserve the original bytes in noBackupFilesDir before a future save
                // replaces queue.json. Do not silently erase evidence of corruption.
                try {
                    QueueFileStore.preserveUnreadable(
                            new File(context.getFilesDir(), QUEUE_FILE),
                            context.getNoBackupFilesDir());
                } catch (final IOException copyError) {
                    e.addSuppressed(copyError);
                }
                TASKS.clear();
                android.util.Log.w("DownloadService", "Unable to restore queue", e);
            }
        }
    }

    static void save(final Context context) {
        persistQueue(context);
    }

    private static boolean persistQueue(final Context context) {
        synchronized (IO_LOCK) {
            try {
                final JSONArray array = new JSONArray();
                for (final Task task : snapshot()) {
                    array.put(task.toJson());
                }
                new QueueFileStore(new File(context.getFilesDir(), QUEUE_FILE))
                        .write(array.toString());
                return true;
            } catch (final Exception e) {
                // The last committed queue remains readable if a write fails.
                android.util.Log.w("DownloadService", "Unable to save queue", e);
                return false;
            }
        }
    }

    // ---------------------------------------------------------------- api

    /** Copy for the UI to read without holding the lock while it draws. */
    public static List<Task> snapshot() {
        synchronized (TASKS) {
            return new ArrayList<>(TASKS);
        }
    }

    /**
     * Register an already-imported, finished local video in the existing Library.
     * Write the queue atomically and roll back the in-memory entry on failure.
     * A local import never enters the downloader worker or its retry mechanism.
     */
    static Task registerImported(final Context context, final LocalVideoImport.Imported media)
            throws IOException {
        if (media == null || media.uri == null || media.bytes <= 0
                || !LocalVideoImport.supportedMime(media.mime)) {
            throw new IOException("Invalid imported video");
        }
        ensureLoaded(context);
        final Task task = new Task("local-import://video/" + NEXT_ID.get(),
                media.name, Spec.muxed(0, "Imported video"));
        task.mimeType = media.mime;
        task.extension = media.name.substring(media.name.lastIndexOf('.') + 1);
        task.outputUri = media.uri.toString();
        task.state = State.DONE;
        task.done = media.bytes;
        task.total = media.bytes;
        synchronized (IO_LOCK) {
            synchronized (TASKS) {
                TASKS.add(task);
            }
            try {
                final JSONArray array = new JSONArray();
                for (final Task entry : snapshot()) array.put(entry.toJson());
                new QueueFileStore(new File(context.getFilesDir(), QUEUE_FILE))
                        .write(array.toString());
            } catch (final Exception e) {
                synchronized (TASKS) {
                    TASKS.remove(task);
                }
                throw new IOException("Could not save imported video in Library", e);
            }
        }
        return task;
    }

    public static Task byId(final long id) {
        for (final Task t : snapshot()) {
            if (t.id == id) {
                return t;
            }
        }
        return null;
    }

    public static boolean wifiOnly(final Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(PREF_WIFI_ONLY, false);
    }

    public static void setWifiOnly(final Context context, final boolean enabled) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit().putBoolean(PREF_WIFI_ONLY, enabled).apply();
        DownloadSchedule.refreshReminder(context);
        pokeIfReady(context);
    }

    /** Start queued work only when the current foreground interaction may start a service. */
    public static void pokeIfReady(final Context context) {
        // An Android budget timeout is not permission for an automatic
        // background or on-resume restart. Require an explicit user command.
        if (requiresForegroundResume(context)
                || DownloadSchedule.blockedReason(context) != null
                || !DownloadConnectivity.canTransfer(
                        DownloadConnectivity.connected(context),
                        wifiOnly(context), isWifiConnected(context))) return;
        for (final Task task : snapshot()) {
            if (task.state == State.QUEUED && !task.cancelled && !task.pauseRequested) {
                wake(context, null, 0);
                return;
            }
        }
    }

    public static boolean isWifiConnectedForUi(final Context context) {
        return isWifiConnected(context);
    }

    public static boolean isInternetConnectedForUi(final Context context) {
        return DownloadConnectivity.connected(context);
    }

    /** A device-local notice; cleared only when the service reaches foreground again. */
    public static boolean requiresForegroundResume(final Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(PREF_FGS_RESUME_REQUIRED, false);
    }

    private static boolean isWifiConnected(final Context context) {
        final ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        final Network network = cm.getActiveNetwork();
        if (network == null) return false;
        final NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    public static boolean enqueue(final Context context, final Task task) {
        synchronized (TASKS) {
            for (final Task existing : TASKS) {
                if (!existing.state.finished() && sameRequest(existing, task)) {
                    return false;
                }
            }
            TASKS.add(task);
        }
        save(context);
        wake(context, null, 0);
        return true;
    }

    private static boolean sameRequest(final Task a, final Task b) {
        return eq(a.pageUrl, b.pageUrl)
                && a.spec.kind == b.spec.kind
                && a.spec.height == b.spec.height
                && a.spec.bitrateKbps == b.spec.bitrateKbps
                && eq(a.spec.audioTrackId, b.spec.audioTrackId)
                && eq(a.spec.subtitleTag, b.spec.subtitleTag);
    }

    private static boolean eq(final String a, final String b) {
        return a == null ? b == null : a.equals(b);
    }

    public static boolean pauseAfterCurrent(final Context context) {
        boolean active = false;
        for (final Task task : snapshot()) {
            if (task.state.active()) {
                active = true;
                break;
            }
        }
        if (!active) {
            boolean changed = false;
            for (final Task task : snapshot()) {
                if (task.state == State.QUEUED) {
                    task.pauseRequested = true;
                    task.state = State.PAUSED;
                    changed = true;
                }
            }
            if (changed) save(context);
            return changed;
        }
        PAUSE_AFTER_CURRENT.set(true);
        context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit().putBoolean(PREF_PAUSE_AFTER_CURRENT, true).apply();
        return true;
    }

    public static boolean isPauseAfterCurrentPending() {
        return PAUSE_AFTER_CURRENT.get();
    }

    public static void cancelPauseAfterCurrent(final Context context) {
        PAUSE_AFTER_CURRENT.set(false);
        context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit().putBoolean(PREF_PAUSE_AFTER_CURRENT, false).apply();
    }

    public static boolean moveUp(final Context context, final Task task) {
        return move(context, task, -1);
    }

    public static boolean moveDown(final Context context, final Task task) {
        return move(context, task, 1);
    }

    public static boolean moveToTop(final Context context, final Task task) {
        if (task == null || task.state.active() || task.state.finished()) return false;
        synchronized (TASKS) {
            final int from = TASKS.indexOf(task);
            if (from <= 0) return false;
            int to = 0;
            while (to < from && TASKS.get(to).state.active()) {
                to++;
            }
            if (to >= from) return false;
            TASKS.remove(from);
            TASKS.add(to, task);
        }
        save(context);
        return true;
    }

    private static boolean move(final Context context, final Task task, final int delta) {
        if (task == null || task.state.active() || task.state.finished()) return false;
        synchronized (TASKS) {
            final int from = TASKS.indexOf(task);
            if (from < 0) return false;
            final int to = from + delta;
            if (to < 0 || to >= TASKS.size()) return false;
            final Task other = TASKS.get(to);
            if (other.state.active()) return false;
            Collections.swap(TASKS, from, to);
        }
        save(context);
        return true;
    }

    public static void pause(final Context context, final Task task) {
        if (task == null || task.state.finished()) return;
        task.pauseRequested = true;
        // A queued task has no worker inside it to notice the flag, so move it directly.
        if (task.state == State.QUEUED) {
            task.state = State.PAUSED;
        }
        save(context);
    }

    /**
     * A pause can be requested while the worker is still transferring. Resuming
     * during that window cancels the pause flag without queuing the same task twice.
     * Finished tasks must go through retry() instead of resume().
     */
    static boolean applyResumeRequest(final Task task) {
        if (task == null || task.state.finished()) return false;
        if (task.state == State.PAUSED) {
            task.pauseRequested = false;
            task.exitHint = null;
            task.state = State.QUEUED;
            return true;
        }
        if (task.state.active() && task.pauseRequested) {
            task.pauseRequested = false;
        }
        return false;
    }

    public static void resume(final Context context, final Task task) {
        final boolean shouldWake = applyResumeRequest(task);
        if (task == null || task.state.finished()) return;
        save(context);
        if (shouldWake) wake(context, null, 0);
    }

    /**
     * A failed task already knows its page URL and what was asked for, so retrying is just
     * putting it back in the queue. The cached URLs go, though — whatever failed may well
     * have been a stale one, and re-deriving is the point of keeping the spec.
     */
    public static void retry(final Context context, final Task task) {
        if (task == null || (task.state != State.FAILED
                && task.state != State.CANCELLED)) return;
        // A fresh retry must not reuse a partial or its strong ETag when the
        // stream identity is unknown or was rejected.
        deleteTemps(context, task);
        task.error = null;
        task.outputUri = null;
        task.cancelled = false;
        task.pauseRequested = false;
        task.videoUrl = null;
        task.hlsCompleted = task.hlsCount = 0;
        task.audioUrl = null;
        task.expectedVideoBytes = -1;
        task.expectedAudioBytes = -1;
        task.done = 0;
        task.total = -1;
        task.state = State.QUEUED;
        save(context);
        wake(context, null, 0);
    }

    /**
     * Partial files survive a pause and are discarded on cancel — resume trusts the file's
     * length as its offset, so a stale partial left behind by a cancelled task would corrupt
     * a later download of the same id. Hence the cleanup here for tasks nothing is running.
     */
    public static void cancel(final Context context, final Task task) {
        if (task == null || task.state.finished()) return;
        task.cancelled = true;
        final State current = task.state;
        if (!current.active()) {
            deleteTemps(context, task);
            task.state = State.CANCELLED;
        }
        // If it is active, the worker's next checkpoint throws and cleans up there.
        save(context);
    }

    public static void clearFinished() {
        synchronized (TASKS) {
            final List<Task> keep = new ArrayList<>();
            for (final Task t : TASKS) {
                if (!t.state.finished()) {
                    keep.add(t);
                }
            }
            TASKS.clear();
            TASKS.addAll(keep);
        }
    }

    public static void clearFinished(final Context context) {
        clearFinished();
        save(context);
    }

    private static void wake(final Context context, final String action, final long taskId) {
        final Intent intent = new Intent(context, DownloadService.class);
        if (action != null) {
            intent.putExtra(EXTRA_ACTION, action);
            intent.putExtra(EXTRA_TASK_ID, taskId);
        }
        try {
            context.startForegroundService(intent);
        } catch (final IllegalStateException | SecurityException notAllowed) {
            // Android may reject a background FGS start after the dataSync budget
            // is exhausted. The queue was already persisted; no task is lost.
            android.util.Log.w("DownloadService",
                    "Android refused to start the transfer foreground service", notAllowed);
            context.getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(PREF_FGS_RESUME_REQUIRED, true).apply();
        }
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        ensureLoaded(this);
        // After process death the previously active task restores as PAUSED. Do not
        // silently start a different queued task if pause-after-current was armed.
        restorePauseAfterCurrent(this);
        final ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm != null) {
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(final Network network) {
                    drainWhenNetworkReady();
                }
                @Override public void onCapabilitiesChanged(final Network network,
                                                            final NetworkCapabilities caps) {
                    drainWhenNetworkReady();
                }
            };
            cm.registerDefaultNetworkCallback(networkCallback);
        }
        final NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    /**
     * Connectivity callbacks can arrive while this service is already foreground.
     * Resume work here, without trying to start a new data-sync FGS from background.
     */
    private void drainWhenNetworkReady() {
        if (!foregroundReady || serviceStopping || timeoutRequested
                || DownloadSchedule.blockedReason(this) != null
                || !DownloadConnectivity.canTransfer(
                        DownloadConnectivity.connected(this), wifiOnly(this),
                        isWifiConnected(this))
                || nextQueuedIgnoringWifi() == null) return;
        if (RUNNING.compareAndSet(false, true)) {
            WORKER.execute(this::drainQueue);
        }
    }

    @Override
    public int onStartCommand(final Intent intent, final int flags, final int startId) {
        // A timeout can race with a notification action. Never resurrect a
        // time-expired service or start an additional worker on this instance.
        if (timeoutRequested) {
            stopSelf();
            return START_NOT_STICKY;
        }
        // Start foreground before any blocking work. Android may reject a new
        // dataSync FGS when its shared six-hour quota is already exhausted.
        try {
            startForegroundCompat(buildNotification("Downloads", "Starting…", 0, true, null));
        } catch (final IllegalStateException | SecurityException restricted) {
            serviceStopping = true;
            foregroundReady = false;
            android.util.Log.w("DownloadService", "Foreground transfer start not allowed",
                    restricted);
            stopSelf();
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(PREF_FGS_RESUME_REQUIRED, true).apply();
            showTimeoutNotification();
            return START_NOT_STICKY;
        }
        foregroundReady = true;
        serviceStopping = false;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .remove(PREF_FGS_RESUME_REQUIRED).apply();

        if (intent != null && intent.hasExtra(EXTRA_ACTION)) {
            final Task task = byId(intent.getLongExtra(EXTRA_TASK_ID, -1));
            if (task != null) {
                final String action = intent.getStringExtra(EXTRA_ACTION);
                if (ACTION_PAUSE.equals(action)) {
                    pause(this, task);
                } else if (ACTION_CANCEL.equals(action)) {
                    cancel(this, task);
                } else if (ACTION_RESUME.equals(action)) {
                    if (applyResumeRequest(task)) save(this);
                }
            }
        }

        if (RUNNING.compareAndSet(false, true)) {
            WORKER.execute(this::drainQueue);
        }
        return START_NOT_STICKY;
    }

    /**
     * Android 15+ gives only a few seconds to stop a dataSync FGS on timeout.
     * Never wait for network, disk, FFmpeg or the worker here. Partial files
     * stay in cache; on process death, active queue states restore as PAUSED.
     */
    @Override
    public void onTimeout(final int startId, final int fgsType) {
        timeoutRequested = true;
        foregroundReady = false;
        serviceStopping = true;
        DownloadTimeoutPolicy.requestPause(processingTask);
        stopSelf(); // Must happen immediately, before SharedPreferences or notifications.

        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_FGS_RESUME_REQUIRED, true).apply();
        showTimeoutNotification();
    }

    /** Tap only opens Transfers, it never starts a forbidden background FGS. */
    private void showTimeoutNotification() {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) return;
            final NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager == null) return;
            final Intent open = NovaNavigation.mainIntent(this, NovaNavigation.TRANSFERS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            final PendingIntent tap = PendingIntent.getActivity(this, TIMEOUT_NOTIFICATION_ID,
                    open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            final Notification reminder = new Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(NovaPreferences.text(this,
                            "Downloads paused by Android", "أوقف Android التنزيلات مؤقتًا"))
                    .setContentText(NovaPreferences.text(this,
                            "Background time limit reached. Open NOVA to resume.",
                            "انتهت مهلة التنزيل بالخلفية. افتح نوفا للاستئناف."))
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .build();
            manager.notify(TIMEOUT_NOTIFICATION_ID, reminder);
        } catch (final RuntimeException notificationError) {
            // The shutdown must succeed even if notifications are disabled or
            // the Android notification service refuses to accept this reminder.
            android.util.Log.w("DownloadService",
                    "Unable to display timeout reminder", notificationError);
        }
    }

    @Override
    public void onDestroy() {
        foregroundReady = false;
        serviceStopping = true;
        final ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm != null && networkCallback != null) {
            try { cm.unregisterNetworkCallback(networkCallback); } catch (final Exception ignored) {}
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(final Intent intent) {
        return null;
    }

    private void startForegroundCompat(final Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14 requires the type at start, and it must match the manifest.
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    // ---------------------------------------------------------------- queue

    private void drainQueue() {
        try {
            Task task;
            while (!timeoutRequested && (task = nextQueued()) != null) {
                // The maintenance lock covers selecting a transfer and processing it.
                // A manual cleanup cannot overlap any write to a task temp file.
                CACHE_MAINTENANCE_LOCK.lock();
                try {
                    if (timeoutRequested) break;
                    processingTask = task;
                    try {
                        process(task);
                    } finally {
                        processingTask = null;
                    }
                } finally {
                    CACHE_MAINTENANCE_LOCK.unlock();
                }
                if (timeoutRequested) break;
                if (PAUSE_AFTER_CURRENT.getAndSet(false)) {
                    getSharedPreferences(PREFS, MODE_PRIVATE)
                            .edit().putBoolean(PREF_PAUSE_AFTER_CURRENT, false).apply();
                    pauseQueuedTasks();
                    break;
                }
            }
        } finally {
            serviceStopping = true;
            RUNNING.set(false);
            // The framework has already demoted/stopped a timed-out service.
            // Do not detach its foreground notification or overwrite the
            // separate tap-to-open timeout reminder from a stale worker.
            if (!timeoutRequested) finish();
        }
    }

    private void pauseQueuedTasks() {
        pauseQueuedTasks(this);
    }

    private static void pauseQueuedTasks(final Context context) {
        for (final Task task : snapshot()) {
            if (task.state == State.QUEUED) {
                task.pauseRequested = true;
                task.state = State.PAUSED;
            }
        }
        save(context);
    }

    static boolean restorePauseAfterCurrent(final Context context) {
        final boolean armed = context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(PREF_PAUSE_AFTER_CURRENT, false);
        PAUSE_AFTER_CURRENT.set(false);
        if (!armed) return false;
        // Consume the one-shot request before starting the service worker.
        context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit().putBoolean(PREF_PAUSE_AFTER_CURRENT, false).commit();
        pauseQueuedTasks(context);
        return true;
    }

    private Task nextQueued() {
        if (timeoutRequested || serviceStopping
                || DownloadSchedule.blockedReason(this) != null
                || !DownloadConnectivity.canTransfer(
                        DownloadConnectivity.connected(this), wifiOnly(this),
                        isWifiConnected(this))) return null;
        return nextQueuedIgnoringWifi();
    }

    private Task nextQueuedIgnoringWifi() {
        synchronized (TASKS) {
            for (final Task t : TASKS) {
                if (t.state == State.QUEUED && !t.cancelled && !t.pauseRequested) {
                    return t;
                }
            }
        }
        return null;
    }

    private void finish() {
        if (timeoutRequested) return;
        int saved = 0;
        int failed = 0;
        int paused = 0;
        for (final Task t : snapshot()) {
            if (t.state == State.DONE) {
                saved++;
            } else if (t.state == State.FAILED) {
                failed++;
            } else if (t.state == State.PAUSED) {
                paused++;
            }
        }

        final boolean hasQueued = nextQueuedIgnoringWifi() != null;
        final boolean waitingForInternet = hasQueued && !DownloadConnectivity.connected(this);
        final boolean waitingForWifi = hasQueued && wifiOnly(this) && !isWifiConnected(this);
        final StringBuilder summary = new StringBuilder();
        final String scheduleBlock = DownloadSchedule.blockedReason(this);
        if (scheduleBlock != null && hasQueued) {
            summary.append(scheduleBlock);
        } else if (waitingForInternet) {
            summary.append("Waiting for internet");
        } else if (waitingForWifi) {
            summary.append("Waiting for Wi-Fi");
        } else {
            summary.append(saved).append(saved == 1 ? " file saved" : " files saved");
        }
        if (failed > 0) {
            summary.append(" · ").append(failed).append(" failed");
        }
        if (paused > 0) {
            summary.append(" · ").append(paused).append(" paused");
        }

        // Reconnection is a user-visible reminder, not an Android-restricted
        // background start of the download foreground service.
        if (waitingForInternet || waitingForWifi) {
            NetworkRecoveryWorker.schedule(this);
        }

        // DETACH leaves the notification behind as a plain, dismissible summary rather than
        // yanking it the moment the last file lands.
        stopForeground(STOP_FOREGROUND_DETACH);
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID,
                buildNotification(paused > 0 ? "Downloads paused"
                                : (waitingForInternet || waitingForWifi)
                                ? "Downloads waiting" : "Downloads finished",
                        summary.toString(), 0, false, null));
        stopSelf();
    }

    // ---------------------------------------------------------------- one task

    /** A rejected representation remains available until explicit Retry/Cancel. */
    static boolean keepTempFilesAfter(final State state, final boolean unsafeResume) {
        return state == State.PAUSED || state == State.QUEUED || unsafeResume;
    }

    private void process(final Task task) {
        final Net.Control control = () -> {
            // A user cancel/pause must win over a simultaneous network loss.
            if (task.cancelled) throw new Net.Cancelled();
            if (task.pauseRequested || timeoutRequested) throw new Net.Paused();
            if (DownloadSchedule.blockedReason(this) != null
                    || !DownloadConnectivity.canTransfer(
                            DownloadConnectivity.connected(this), wifiOnly(this),
                            isWifiConnected(this))) {
                throw new Net.NetworkBlocked();
            }
        };
        process(task, control, new MediaPublication(this));
    }

    void process(Task task, Net.Control control, MediaPublication publication) {
        boolean preserveUnsafePartial = false;
        try {
            control.checkpoint();
            final CompletedOutput cached = task.completedOutput;
            if (cached == null || !cached.matches(cached.source.file(this, task))) {
                task.completedOutput = null;
                if (task.hlsCheckpoint != null) {
                    if (!PublicHls.ready(this, task.id, task.hlsCheckpoint))
                        throw new Net.UnsafeResume("Incomplete HLS checkpoint");
                    finishPublicHls(task, control);
                } else {
                    task.hlsCheckpoint = null;
                    // Playlist items arrive with nothing but a page URL and an intention.
                    if (task.videoUrl == null || Pornhub.isPornhubUrl(task.pageUrl)) resolve(task);
                    try {
                        transfer(task, control);
                    } catch (IOException failure) {
                        // Re-resolve expired URLs only while transferring.
                        if (!Net.isStale(failure) || task.cancelled || task.pauseRequested) {
                            throw failure;
                        }
                        resolve(task);
                        transfer(task, control);
                    }
                }
            }

            control.checkpoint();
            final CompletedOutput output = task.completedOutput;
            if (output == null) throw new IOException("Completed cache file is unavailable");
            final File source = output.source.file(this, task);
            if (!output.matches(source)) throw new IOException("Completed cache file changed");
            task.state = State.SAVING;
            save(this);
            update(task);
            final Uri row = output.source == PublicationSource.MP3
                    ? publication.audio(source, task.title + ".mp3", control)
                    : publication.download(source, task.title + "." + task.extension,
                            task.mimeType, control);
            task.outputUri = row.toString();
            task.error = null;
            task.completedOutput = null;

            // A late Android timeout may land between publishing and the last
            // task state update. Completed media still wins: no false PAUSED
            // state for a successfully published MediaStore row.
            task.state = State.DONE;
        } catch (final Net.NetworkBlocked e) {
            task.state = State.QUEUED;
            task.error = null;
        } catch (ConversionInterrupted failure) {
            task.state = task.cancelled ? State.CANCELLED : State.PAUSED;
            task.error = task.cancelled ? null : "MP4 conversion stopped. Check free space and resume to retry conversion.";
        } catch (final Net.Paused e) {
            task.state = State.PAUSED;
            task.error = timeoutRequested
                    ? "Android background time limit reached. Open NOVA to resume."
                    : null;
        } catch (final Net.Cancelled e) {
            task.state = State.CANCELLED;
        } catch (final Net.StorageShortage e) {
            task.state = task.cancelled ? State.CANCELLED : State.PAUSED;
            task.error = task.cancelled ? null : NovaPreferences.text(this,
                    e.getMessage(), "مساحة التخزين غير كافية. حرّر بعض المساحة ثم استأنف التنزيل.");
        } catch (final MediaPublication.DestinationUnavailable e) {
            task.state = task.cancelled ? State.CANCELLED : State.PAUSED;
            task.error = task.cancelled ? null : e.getMessage();
        } catch (final Net.UnsafeResume e) {
            // Do not append a different HTTP representation or discard the
            // original partial. Explicit Retry will clear it and start fresh.
            preserveUnsafePartial = !task.cancelled;
            task.state = task.cancelled ? State.CANCELLED : State.FAILED;
            task.error = task.cancelled ? null
                    : "Saved partial cannot safely resume. Use Retry download to restart.";
        } catch (final Exception e) {
            final boolean recoverable = Net.isRecoverableInterruption(e);
            task.state = timeoutRequested && !task.cancelled ? State.PAUSED
                    : recoverable && !task.cancelled && !task.pauseRequested ? State.PAUSED
                    : stateAfterUnexpectedFailure(task, DownloadConnectivity.connected(this));
            // A dropped connection or exhausted bounded retry should keep
            // the bytes and wait for an explicit user Resume, not spin forever.
            task.error = task.state == State.FAILED
                    ? (e.getMessage() == null ? e.toString() : e.getMessage())
                    : recoverable && task.state == State.PAUSED
                    ? "Transfer interrupted. Tap Resume to try again." : null;
        } finally {
            // Preserve a rejected partial or completed source until the user
            // explicitly chooses Retry. Cancel always retains deletion semantics.
            final boolean retainCompleted = task.state == State.FAILED && (task.completedOutput != null
                    || task.hlsCheckpoint != null || PublicHls.hasParts(PublicHls.directory(this, task.id)));
            final boolean clean = !retainCompleted && !keepTempFilesAfter(task.state, preserveUnsafePartial);
            if (clean) task.completedOutput = null;
            save(this);
            if (clean) deleteTemps(this, task);
            update(task);
        }
    }

    /** Classify an unexpected I/O or extraction failure at the moment it occurs. */
    static State stateAfterUnexpectedFailure(final Task task, boolean internetAvailable) {
        if (task != null && task.cancelled) return State.CANCELLED;
        if (task != null && task.pauseRequested) return State.PAUSED;
        return internetAvailable ? State.FAILED : State.QUEUED;
    }

    /**
     * Turns the page URL and the spec back into stream URLs.
     *
     * Runs in two situations that look unrelated but aren't: a playlist item that was queued
     * without ever being extracted, and a task whose URLs expired while it sat paused. Both
     * are the same question — "what should this be, today?" — which is why the Task carries
     * an intention rather than a pair of URLs.
     */
    private static StreamingService serviceFor(final String url) throws IOException {
        for (final StreamingService service : ServiceList.all()) {
            try {
                if (service.getLinkTypeByUrl(url) != StreamingService.LinkType.NONE) {
                    return service;
                }
            } catch (final Exception ignored) {}
        }
        throw new IOException("No supported video-page extractor for this URL");
    }

    private void resolve(final Task task) throws Exception {
        task.state = State.RESOLVING;
        update(task);

        if (task.spec.kind == Kind.HLS) {
            Net.ensureExtractor();
            final StreamInfo info = StreamInfo.getInfo(serviceFor(task.pageUrl), task.pageUrl);
            if (info.getHlsUrl() == null || info.getHlsUrl().isEmpty()) {
                throw new IOException("This page no longer exposes an HLS video");
            }
            task.title = Streams.sanitize(info.getName());
            task.preResolve(info.getHlsUrl(), null, "m3u8",
                    "application/vnd.apple.mpegurl");
            return;
        }

        if (task.spec.kind == Kind.MEGA) {
            final MegaPublicFile.Info file = MegaPublicFile.inspect(task.pageUrl);
            task.title = file.title;
            task.preResolve(file.downloadUrl, null, file.extension, file.mime);
            task.expectedVideoBytes = file.size;
            return;
        }

        if (task.spec.kind == Kind.DIRECT) {
            final PublicVideoLinks.Result page = PublicVideoLinks.inspect(task.pageUrl);
            if (task.spec.height >= page.videos.size()) {
                throw new IOException("Selected public video is no longer available");
            }
            final PublicVideoLinks.Video video = page.videos.get(task.spec.height);
            task.title = Streams.sanitize(page.title);
            task.preResolve(video.url, null, video.extension, video.mime);
            return;
        }

        if (Pornhub.isPornhubUrl(task.pageUrl)) {
            final Pornhub.Video video = Pornhub.fetch(task.pageUrl);
            final Pornhub.Quality selected = video.select(task.pageUrl);
            task.title = video.title;
            task.preResolve(selected.url, null, selected.progressive ? "mp4" : "m3u8",
                    selected.progressive ? "video/mp4" : "application/vnd.apple.mpegurl");
            return;
        }

        if (TwitterVideo.isPostUrl(task.pageUrl)) {
            final TwitterVideo.Post post = TwitterVideo.fetch(task.pageUrl);
            final int index = TwitterVideo.selectedIndex(task.pageUrl);
            final TwitterVideo.Video video =
                    TwitterVideo.selectedVideo(post, task.pageUrl);
            task.preResolve(video.url, null, "mp4", "video/mp4");
            task.title = Streams.sanitize(post.title
                    + (post.videos.size() > 1 ? " - Video " + (index + 1) : ""));
            return;
        }

        Net.ensureExtractor();
        final StreamInfo info = StreamInfo.getInfo(serviceFor(task.pageUrl), task.pageUrl);
        if (task.spec.kind != Kind.MP3 || task.title == null || task.title.trim().isEmpty()) {
            task.title = Streams.sanitize(info.getName());
        }
        if (task.spec.kind == Kind.MP3) {
            if (task.artist.isEmpty() && info.getUploaderName() != null) {
                task.artist = info.getUploaderName();
            }
            if (task.coverUrl.isEmpty() && info.getThumbnails() != null
                    && !info.getThumbnails().isEmpty()) {
                task.coverUrl = info.getThumbnails().get(0).getUrl();
            }
        }

        switch (task.spec.kind) {
            case SUBTITLE: {
                SubtitlesStream chosen = null;
                for (final SubtitlesStream sub : Streams.subtitles(info)) {
                    if (sub.getLanguageTag() != null
                            && sub.getLanguageTag().equals(task.spec.subtitleTag)) {
                        chosen = sub;
                        break;
                    }
                }
                if (chosen == null) {
                    throw new IOException("that subtitle track is gone");
                }
                // The language rides in the extension so the file lands as
                // "Title.en.ttml" without publish() needing to know about subtitles.
                task.preResolve(chosen.getContent(), null,
                        chosen.getLanguageTag() + "." + Streams.suffix(chosen.getFormat(), "ttml"),
                        chosen.getFormat() == null
                                ? "text/plain" : chosen.getFormat().getMimeType());
                break;
            }
            case AUDIO:
            case MP3: {
                final AudioStream a = Streams.pickAudio(
                        Streams.allAudio(info), task.spec.audioTrackId);
                if (a == null) {
                    throw new IOException("no audio stream available");
                }
                task.preResolve(a.getContent(), null,
                        task.spec.kind == Kind.MP3 ? "mp3" : Streams.suffix(a.getFormat(), "m4a"),
                        task.spec.kind == Kind.MP3 ? "audio/mpeg" : "audio/mp4");
                break;
            }
            case MUXED: {
                final VideoStream v = Streams.pickHeight(Streams.muxed(info), task.spec.height);
                if (v == null) {
                    throw new IOException("no muxed stream available");
                }
                task.preResolve(v.getContent(), null,
                        Streams.suffix(v.getFormat(), "mp4"), "video/mp4");
                break;
            }
            default: {
                final VideoStream v = Streams.pickHeight(
                        Streams.videoOnly(info), task.spec.height);
                final AudioStream a = Streams.pickAudio(
                        Streams.mergeAudio(info), task.spec.audioTrackId);
                if (v == null) {
                    throw new IOException("no muxable video at that quality");
                }
                if (a == null) {
                    throw new IOException("no AAC track to merge with");
                }
                task.preResolve(v.getContent(), a.getContent(), "mp4", "video/mp4");
                break;
            }
        }
    }

    private void transfer(final Task task, final Net.Control control) throws Exception {
        if (task.spec.kind == Kind.HLS || PublicVideoLinks.isManifestUrl(task.videoUrl)) {
            transferPublicHls(task, control);
            return;
        }
        if (task.spec.kind == Kind.MEGA) {
            transferMega(task, control);
            return;
        }
        if (TwitterVideo.isPostUrl(task.pageUrl) && TwitterVideo.isHlsUrl(task.videoUrl)) {
            transferTwitterHls(task, control);
            return;
        }
        final File video = videoTemp(this, task);
        final File audio = audioTemp(this, task);
        final File merged = mergedTemp(this, task);

        // Both stages re-run from the top on resume. A completed stage costs one request that
        // comes back 416, which fetchToFile reads as "already have it all".
        stage(task, State.VIDEO);
        Net.fetchToFile(task.videoUrl, video, task.expectedVideoBytes, (done, total) -> {
            if (total > 0) {
                task.expectedVideoBytes = total;
            }
            report(task, done, total);
        }, control, TwitterVideo.isPostUrl(task.pageUrl)
                ? TwitterVideo.VIDEO_HTTP
                : Pornhub.isPornhubUrl(task.pageUrl) ? Pornhub.VIDEO_HTTP : Net.HTTP);

        if (task.spec.kind == Kind.MP3) {
            control.checkpoint();
            encodeMp3(task, video, control);
        } else if (task.spec.kind == Kind.SUBTITLE) {
            control.checkpoint();
            convertSubtitleToSrt(task, video, control);
        } else if (task.audioUrl != null) {
            stage(task, State.AUDIO);
            Net.fetchToFile(task.audioUrl, audio, task.expectedAudioBytes, (done, total) -> {
                if (total > 0) {
                    task.expectedAudioBytes = total;
                }
                report(task, done, total);
            }, control);

            control.checkpoint();
            task.state = State.MERGING;
            update(task);
            mux(video, audio, merged, control);
            control.checkpoint();

            task.extension = "mp4";
            task.mimeType = "video/mp4";
            preparePublication(task, PublicationSource.MERGED);
        } else {
            preparePublication(task, PublicationSource.VIDEO);
        }
    }

    private void transferPublicHls(final Task task, final Net.Control control) throws Exception {
        stage(task, State.VIDEO);
        task.hlsActivity = SystemClock.elapsedRealtime();
        final File manifest = PublicHls.downloadChecked(this, task.id, task.videoUrl,
                (bytes, network, complete, count) -> {
                    long now = SystemClock.elapsedRealtime();
                    // The last worker can finish before local.m3u8 exists.
                    // Publish the last count only once the queue is durable.
                    if (count > 0 && complete == count) return;
                    task.recordHls(bytes, network, complete, count, now);
                    if (complete > 0 && now - task.hlsSavedAt >= 10000) {
                        task.hlsSavedAt = now;
                        save(this);
                    }
                    if (now - task.hlsNotifyAt >= 1000) {
                        task.hlsNotifyAt = now;
                        update(task);
                    }
                }, control, Pornhub.isPornhubUrl(task.pageUrl));
        task.hlsCheckpoint = PublicHls.checkpoint(manifest);
        if (task.hlsCheckpoint == null) throw new IOException("Incomplete local HLS playlist");
        finishPublicHls(task, control);
    }

    private static final class ConversionInterrupted extends IOException {}

    private void finishPublicHls(Task task, Net.Control control) throws Exception {
        task.state = State.MERGING;
        task.hlsCompleted = task.hlsCount;
        task.bytesPerSecond = 0;
        if (!persistQueue(this)) throw new ConversionInterrupted();
        update(task);
        control.checkpoint();
        try {
            HlsRemuxService.convert(this, task.id);
        } catch (IOException | RuntimeException failure) {
            control.checkpoint();
            throw new ConversionInterrupted();
        }
        control.checkpoint();
        task.extension = "mp4";
        task.mimeType = "video/mp4";
        preparePublication(task, PublicationSource.PUBLIC_HLS);
    }

    /**
     * MEGA chunks are encrypted at rest until Meta-MAC verification passes.
     * Re-inspect the public share when more transfer or verification work is needed.
     */
    private void transferMega(final Task task, final Net.Control control) throws Exception {
        stage(task, State.RESOLVING);
        final MegaPublicFile.Info info = MegaPublicFile.inspect(task.pageUrl);
        task.title = info.title;
        task.extension = info.extension;
        task.mimeType = info.mime;
        task.videoUrl = null; // transient MEGA API URL is not a durable share identity
        task.expectedVideoBytes = info.size;

        final File ciphertext = videoTemp(this, task);
        final File plaintext = mergedTemp(this, task);
        if (ciphertext.exists() && ciphertext.length() > info.size) {
            throw new Net.UnsafeResume("Encrypted MEGA partial is larger than source");
        }
        stage(task, State.VIDEO);
        MegaPublicFile.downloadEncrypted(info.downloadUrl, ciphertext, info.size,
                (done, total) -> report(task, done, total), control);

        control.checkpoint();
        task.state = State.CONVERTING;
        update(task);
        MegaPublicFile.decryptAndVerify(ciphertext, plaintext, task.pageUrl, info.size, control);

        preparePublication(task, PublicationSource.MERGED);
    }

    /** A public X HLS playlist is cached segment-by-segment and remuxed entirely offline. */
    private void transferTwitterHls(final Task task, final Net.Control control)
            throws Exception {
        stage(task, State.VIDEO);
        final File manifest = TwitterHls.download(this, task.id, task.videoUrl, control);
        control.checkpoint();
        task.state = State.MERGING;
        update(task);
        TwitterHls.remux(this, task.id, manifest, control);
        task.mimeType = "video/mp4";
        task.extension = "mp4";
        preparePublication(task, PublicationSource.MERGED);
    }

    private void stage(final Task task, final State state) {
        task.state = state;
        task.done = 0;
        task.total = -1;
        task.bytesPerSecond = 0;
        task.hlsCount = task.hlsCompleted = 0;
        task.hlsActivity = task.hlsNotifyAt = task.hlsSavedAt = 0;
        task.interruptedStage = null;
        task.rateAt = 0;
        task.rateBytes = 0;
        update(task);
        save(this);
    }

    private static File videoTemp(final Context c, final Task t) {
        return new File(c.getCacheDir(), "v-" + t.id + ".part");
    }

    private static File audioTemp(final Context c, final Task t) {
        return new File(c.getCacheDir(), "a-" + t.id + ".part");
    }

    private static File mergedTemp(final Context c, final Task t) {
        return new File(c.getCacheDir(), "m-" + t.id + ".mp4");
    }

    private static File mp3Temp(final Context c, final Task t) {
        return new File(c.getCacheDir(), "e-" + t.id + ".mp3");
    }

    private static File subtitleTemp(final Context c, final Task t) {
        return new File(c.getCacheDir(), "s-" + t.id + ".srt");
    }

    private static File coverTemp(final Context c, final Task t) {
        return new File(c.getCacheDir(), "c-" + t.id + ".jpg");
    }

    private static void deleteTemps(final Context c, final Task t) {
        t.completedOutput = null;
        Net.ResumeIdentity.delete(videoTemp(c, t));
        Net.ResumeIdentity.delete(audioTemp(c, t));
        videoTemp(c, t).delete();
        audioTemp(c, t).delete();
        mergedTemp(c, t).delete();
        mp3Temp(c, t).delete();
        subtitleTemp(c, t).delete();
        coverTemp(c, t).delete();
        TwitterHls.removeDirectory(c, t.id);
        t.hlsCheckpoint = null;
        t.interruptedStage = null;
        PublicHls.removeDirectory(c, t.id);
    }

    private void convertSubtitleToSrt(final Task task, final File source,
                                      final Net.Control control) throws Exception {
        final File output = subtitleTemp(this, task);
        control.checkpoint();
        task.state = State.CONVERTING;
        task.done = 0;
        task.total = -1;
        update(task);
        save(this);

        final String command = "-y -i " + q(source.getAbsolutePath()) + " "
                + q(output.getAbsolutePath());
        final FFmpegSession session = FFmpegKit.execute(command);
        if (!ReturnCode.isSuccess(session.getReturnCode()) || !output.exists()
                || output.length() == 0) {
            throw new IOException("subtitle conversion to SRT failed");
        }

        final String language = task.spec.subtitleTag == null || task.spec.subtitleTag.isEmpty()
                ? "subtitles" : task.spec.subtitleTag;
        task.extension = language + ".srt";
        task.mimeType = "application/x-subrip";
        preparePublication(task, PublicationSource.SUBTITLE);
    }

    private void encodeMp3(final Task task, final File source, final Net.Control control)
            throws Exception {
        final File output = mp3Temp(this, task);
        final File cover = coverTemp(this, task);

        control.checkpoint();
        task.state = State.ENCODING;
        task.done = 0;
        task.total = -1;
        update(task);
        save(this);

        final boolean hasCover = CoverDownload.fetch(task.coverUrl, cover, control);
        control.checkpoint();
        final String audioInput = "-y -protocol_whitelist file -i " + q(source.getAbsolutePath()) + " ";
        final StringBuilder command = new StringBuilder(audioInput);
        if (hasCover) {
            command.append("-protocol_whitelist file -i ").append(q(cover.getAbsolutePath())).append(' ')
                    .append("-map 0:a:0 -map 1:v:0 -c:v mjpeg -disposition:v attached_pic ");
        } else {
            command.append("-map 0:a:0 -vn ");
        }
        final StringBuilder outputOptions = new StringBuilder("-c:a libmp3lame -b:a ")
                .append(task.spec.bitrateKbps)
                .append("k -id3v2_version 3 ")
                .append("-metadata title=").append(q(meta(task.title))).append(' ')
                .append("-metadata artist=").append(q(meta(task.artist))).append(' ')
                .append(q(output.getAbsolutePath()));

        FFmpegSession session = FFmpegKit.execute(command.append(outputOptions).toString());
        if (hasCover && (!ReturnCode.isSuccess(session.getReturnCode()) || output.length() == 0)) {
            control.checkpoint();
            session = FFmpegKit.execute(audioInput + "-map 0:a:0 -vn " + outputOptions);
        }
        if (!ReturnCode.isSuccess(session.getReturnCode()) || output.length() == 0) {
            throw new IOException("MP3 conversion failed");
        }

        preparePublication(task, PublicationSource.MP3);
    }

    private static String q(final String value) {
        return "'" + (value == null ? "" : value.replace("'", "")) + "'";
    }

    private static String meta(final String value) {
        return value == null ? "" : value.replace("\n", " ").replace("\r", " ");
    }

    // ---------------------------------------------------------------- notification

    private void report(final Task task, final long done, final long total) {
        task.done = done;
        task.total = total;

        // A one-second window: long enough not to jitter, short enough to react. The whole
        // app is a transfer monitor that until now couldn't report a transfer rate.
        final long now = SystemClock.elapsedRealtime();
        if (task.rateAt == 0) {
            task.rateAt = now;
            task.rateBytes = done;
        } else {
            final long elapsed = now - task.rateAt;
            if (elapsed >= 1000) {
                task.bytesPerSecond = (done - task.rateBytes) * 1000 / elapsed;
                task.rateAt = now;
                task.rateBytes = done;
            }
        }

        // The system rate-limits notifications if they're hammered, and the UI polls anyway.
        if (task.percent() % 2 == 0) {
            update(task);
        }
    }

    private void update(final Task task) {
        if (timeoutRequested) return;
        int waiting = 0;
        for (final Task t : snapshot()) {
            if (t.state == State.QUEUED) {
                waiting++;
            }
        }

        final StringBuilder text = new StringBuilder(task.state.label);
        if (task.state == State.VIDEO && task.hlsActivity > 0) {
            text.append(" · ").append(task.hlsStatus(SystemClock.elapsedRealtime()));
        } else if (task.state.transferring() && task.total > 0) {
            text.append(' ').append(Ui.bytes(task.done))
                    .append(" / ").append(Ui.bytes(task.total));
            if (task.bytesPerSecond > 0) {
                text.append(" · ").append(Ui.bytes(task.bytesPerSecond)).append("/s");
                if (task.done < task.total) {
                    final long eta = (task.total - task.done + task.bytesPerSecond - 1)
                            / task.bytesPerSecond;
                    text.append(" · ETA ").append(formatEta(eta));
                }
            }
        }
        if (waiting > 0) {
            text.append(" · ").append(waiting).append(" waiting");
        }

        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID,
                buildNotification(task.title, text.toString(), task.displayedPercent(), true, task));
    }

    private static String formatEta(final long seconds) {
        final long h = seconds / 3600;
        final long m = (seconds % 3600) / 60;
        final long s = seconds % 60;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(java.util.Locale.US, "%d:%02d", m, s);
    }

    private Notification buildNotification(final String title, final String text,
                                           final int percent, final boolean ongoing,
                                           final Task task) {
        final PendingIntent tap = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        final Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                // A framework icon: a custom one would need a drawable, and the vector
                // launcher icon isn't legible at status-bar size anyway.
                .setSmallIcon(ongoing
                        ? android.R.drawable.stat_sys_download
                        : android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(tap)
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing);

        if (ongoing) {
            builder.setProgress(100, percent, percent <= 0);
        }

        // Pausing matters most when you're not in the app, which is exactly when the
        // notification is the only surface you have.
        if (task != null && !task.state.finished()) {
            final boolean paused = task.state == State.PAUSED;
            final Intent action = new Intent(this, DownloadService.class)
                    .putExtra(EXTRA_ACTION, paused ? ACTION_RESUME : ACTION_PAUSE)
                    .putExtra(EXTRA_TASK_ID, task.id);
            // Request code varies per task, or the system reuses one PendingIntent for all.
            final PendingIntent pi = PendingIntent.getService(this, (int) task.id, action,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            builder.addAction(new Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this,
                            paused ? android.R.drawable.ic_media_play
                                    : android.R.drawable.ic_media_pause),
                    paused ? "Resume" : "Pause", pi).build());

            final Intent cancelIntent = new Intent(this, DownloadService.class)
                    .putExtra(EXTRA_ACTION, ACTION_CANCEL)
                    .putExtra(EXTRA_TASK_ID, task.id);
            final PendingIntent cancelPi = PendingIntent.getService(this,
                    (int) (task.id ^ 0x5a5a5a5aL), cancelIntent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            builder.addAction(new Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this,
                            android.R.drawable.ic_menu_close_clear_cancel),
                    "Cancel", cancelPi).build());
        }

        return builder.build();
    }

    // ---------------------------------------------------------------- muxing

    /**
     * Copies the compressed video and audio samples into one MP4. No decoding, no
     * re-encoding — the bytes are lifted straight across, so a 1080p merge takes a second
     * or two and loses nothing. This is why ffmpeg isn't needed.
     */
    static void mux(final File videoFile, final File audioFile, final File output,
                            final Net.Control control) throws IOException {
        control.checkpoint();

        final MediaExtractor videoExtractor = new MediaExtractor();
        final MediaExtractor audioExtractor = new MediaExtractor();
        MediaMuxer muxer = null;

        try {
            videoExtractor.setDataSource(videoFile.getAbsolutePath());
            audioExtractor.setDataSource(audioFile.getAbsolutePath());

            final int videoTrack = firstTrack(videoExtractor, "video/");
            final int audioTrack = firstTrack(audioExtractor, "audio/");
            if (videoTrack < 0 || audioTrack < 0) {
                throw new IOException("couldn't find both a video and an audio track");
            }

            videoExtractor.selectTrack(videoTrack);
            audioExtractor.selectTrack(audioTrack);

            final MediaFormat videoFormat = videoExtractor.getTrackFormat(videoTrack);
            final MediaFormat audioFormat = audioExtractor.getTrackFormat(audioTrack);

            muxer = new MediaMuxer(output.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            // Throws if the codec can't live in an MP4 — surface that rather than writing
            // a broken file.
            final int outVideo = muxer.addTrack(videoFormat);
            final int outAudio = muxer.addTrack(audioFormat);

            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION));
            }

            muxer.start();

            final ByteBuffer buffer = ByteBuffer.allocate(
                    Math.max(bufferSizeFor(videoFormat), bufferSizeFor(audioFormat)));
            final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            copyInterleaved(videoExtractor, audioExtractor, muxer, outVideo, outAudio,
                    buffer, info, control);

            control.checkpoint();
            muxer.stop();
        } finally {
            if (muxer != null) {
                try {
                    muxer.release();
                } catch (final Exception ignored) {
                    // release() after a failed stop() throws; the real error matters more.
                }
            }
            videoExtractor.release();
            audioExtractor.release();
        }
    }

    /**
     * Writes both tracks in timestamp order, alternating between them.
     *
     * The obvious version — copy the whole video track, then the whole audio track — produces
     * a valid MP4 that plays badly. MediaMuxer writes samples into the file in the order it
     * receives them, so that layout puts every video sample in the first half of the file and
     * every audio sample in the second. Playing it means seeking across the whole file and
     * back for every 20ms of audio, which defeats the player's read-ahead entirely.
     *
     * It only shows up at high resolutions, which is what makes it easy to miss: a 360p file
     * is small enough to sit in cache, so the thrashing costs nothing. A 1080p60 file is
     * 150MB and it doesn't.
     */
    private static void copyInterleaved(final MediaExtractor video, final MediaExtractor audio,
                                        final MediaMuxer muxer, final int videoTrack,
                                        final int audioTrack, final ByteBuffer buffer,
                                        final MediaCodec.BufferInfo info,
                                        final Net.Control control) throws IOException {
        // An edit list can put the first sample before zero (e.g. AAC
        // encoder priming). Only the track index reliably identifies EOS.
        // Shift both tracks together to keep sync and retain the first keyframe.
        if (video.getSampleTrackIndex() < 0 || audio.getSampleTrackIndex() < 0) {
            throw new IOException("Missing input samples");
        }
        final long origin = Math.min(0L, Math.min(video.getSampleTime(), audio.getSampleTime()));
        while (true) {
            control.checkpoint();
            final boolean hasVideo = video.getSampleTrackIndex() >= 0;
            final boolean hasAudio = audio.getSampleTrackIndex() >= 0;
            if (!hasVideo && !hasAudio) break;

            final boolean takeVideo = !hasAudio
                    || (hasVideo && video.getSampleTime() <= audio.getSampleTime());
            final MediaExtractor source = takeVideo ? video : audio;
            final int track = takeVideo ? videoTrack : audioTrack;

            final int size = source.readSampleData(buffer, 0);
            if (size < 0) {
                // Exhausted between the time check and the read; advance so getSampleTime
                // reports -1 next time round rather than spinning here.
                source.advance();
                continue;
            }

            info.offset = 0;
            info.size = size;
            info.presentationTimeUs = Math.subtractExact(source.getSampleTime(), origin);
            // MediaExtractor and MediaCodec use different flag constants for the same idea,
            // so translate rather than passing the raw value through.
            info.flags = (source.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;

            muxer.writeSampleData(track, buffer, info);
            source.advance();
        }
    }

    private static int firstTrack(final MediaExtractor extractor, final String prefix) {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            final String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }

    /** readSampleData throws if the buffer can't hold a whole sample — 4K keyframes are big. */
    private static int bufferSizeFor(final MediaFormat format) {
        final int floor = 1024 * 1024;
        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            return Math.max(floor, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
        }
        return floor;
    }

    // ---------------------------------------------------------------- saving

    /** Record completion only after the source-specific transfer or conversion succeeds. */
    void preparePublication(Task task, PublicationSource source) throws IOException {
        final File file = source.file(this, task);
        final long bytes = file.length();
        if (bytes <= 0 || !file.isFile() || !file.canRead()) {
            throw new IOException("Completed cache file is missing, empty or unreadable");
        }
        task.completedOutput = new CompletedOutput(source, bytes, file.lastModified());
    }
}
