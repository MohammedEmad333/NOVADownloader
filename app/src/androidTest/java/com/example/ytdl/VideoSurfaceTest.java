package com.example.ytdl;

import android.app.Instrumentation;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.*;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.VideoView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class VideoSurfaceTest {
    private final Instrumentation device = InstrumentationRegistry.getInstrumentation();
    private final Context context = device.getTargetContext();

    private File asset(File dir, String name) throws IOException {
        File file = new File(dir, name);
        try (InputStream input = device.getContext().getAssets().open(name)) {
            Files.copy(input, file.toPath());
        }
        return file;
    }

    private void verify(File file, int track, String mime) throws Exception {
        MediaExtractor reader = new MediaExtractor();
        try {
            reader.setDataSource(file.getPath());
            assertEquals(2, reader.getTrackCount());
            MediaFormat format = reader.getTrackFormat(track);
            assertEquals(mime, format.getString(MediaFormat.KEY_MIME));
            assertNotNull(format.getByteBuffer("csd-0"));
            reader.selectTrack(track);
            if (track == 0) {
                assertEquals(720, format.getInteger(MediaFormat.KEY_WIDTH));
                assertEquals(1280, format.getInteger(MediaFormat.KEY_HEIGHT));
                assertTrue((reader.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0);
            }
            long last = -1;
            int samples = 0;
            do {
                // The generated AVC fixture uses no B frames.
                assertTrue(reader.getSampleTime() > last);
                assertTrue(reader.getSampleSize() > 0);
                last = reader.getSampleTime();
                samples++;
            } while (reader.advance());
            assertTrue(last > 16_000_000);
            if (track == 0) assertEquals(1020, samples);
        } finally {
            reader.release();
        }
    }

    private VideoView video(LocalMediaPlayerActivity activity) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        return (VideoView) ((ViewGroup) content.getChildAt(0)).getChildAt(0);
    }

    private void awaitFrame(ActivityScenario<LocalMediaPlayerActivity> scenario, boolean green) {
        int[] xy = new int[2];
        AtomicBoolean ready = new AtomicBoolean();
        long end = SystemClock.elapsedRealtime() + 12000;
        while (SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(200);
            scenario.onActivity(a -> {
                VideoView v = video(a);
                ready.set(v.isPlaying() && v.getCurrentPosition() > 100 && v.getHeight() > 0
                        && Math.abs(v.getWidth() * 16 - v.getHeight() * 9) <= 16);
                v.getLocationOnScreen(xy);
                xy[0] += v.getWidth() / 2;
                xy[1] += v.getHeight() / 2;
            });
            if (!ready.get()) continue;
            Bitmap screen = device.getUiAutomation().takeScreenshot();
            if (screen == null) continue;
            int pixel = screen.getPixel(xy[0], xy[1]);
            screen.recycle();
            if (green ? Color.green(pixel) > 160 && Color.red(pixel) < 80 && Color.blue(pixel) < 80
                    : Color.green(pixel) < 20 && Color.red(pixel) < 20 && Color.blue(pixel) < 20) return;
        }
        fail("Expected " + (green ? "visible green video" : "opaque black background")
                + " while playing at 9:16");
    }

    private void exerciseTransport(ActivityScenario<LocalMediaPlayerActivity> scenario) throws Exception {
        Field player = LocalMediaPlayerActivity.class.getDeclaredField("videoPlayer");
        player.setAccessible(true);
        Field toggle = LocalMediaPlayerActivity.class.getDeclaredField("toggle");
        Field speed = LocalMediaPlayerActivity.class.getDeclaredField("speedButton");
        Field forward = LocalMediaPlayerActivity.class.getDeclaredField("skipForward");
        Field back = LocalMediaPlayerActivity.class.getDeclaredField("skipBack");
        for (Field button : new Field[]{toggle, speed, forward, back}) button.setAccessible(true);
        scenario.onActivity(a -> {
            try {
                MediaPlayer mp = (MediaPlayer) player.get(a);
                assertTrue(mp.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) >= 0);
                assertTrue(mp.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO) >= 0);
                ((View) toggle.get(a)).performClick();
                assertFalse(video(a).isPlaying());
                ((View) speed.get(a)).performClick();
                assertFalse("Speed changes must preserve pause", video(a).isPlaying());
                ((View) forward.get(a)).performClick();
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        });
        AtomicBoolean sought = new AtomicBoolean();
        for (int i = 0; i < 50 && !sought.get(); i++) {
            SystemClock.sleep(100);
            scenario.onActivity(a -> sought.set(video(a).getCurrentPosition() >= 9000));
        }
        assertTrue("Seek while paused", sought.get());
        scenario.onActivity(a -> {
            try {
                ((View) back.get(a)).performClick();
                ((View) toggle.get(a)).performClick();
                assertEquals(1.25f, ((MediaPlayer) player.get(a)).getPlaybackParams().getSpeed(), 0.01f);
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        });
        awaitFrame(scenario, true);
    }

    @Test public void mergedAvcAndAacRemainVisibleThroughRecreation() throws Exception {
        File dir = Files.createTempDirectory(context.getCacheDir().toPath(), "surface").toFile();
        ContentResolver resolver = context.getContentResolver();
        Uri uri = null;
        String language = NovaPreferences.languageChoice(context);
        NovaPreferences.setLanguage(context, "en");
        int originalSpeed = PlaybackSpeed.load(context);
        PlaybackSpeed.save(context, PlaybackSpeed.DEFAULT);
        DownloadService.ensureLoaded(context);
        // Isolate the synthetic task from the persistent queue.
        Field field = DownloadService.class.getDeclaredField("TASKS");
        field.setAccessible(true);
        List<DownloadService.Task> tasks = (List<DownloadService.Task>) field.get(null);
        DownloadService.Task task = new DownloadService.Task("local-import://test", "Green",
                DownloadService.Spec.muxed(720, "720p"));
        try {
            File output = new File(dir, "merged.mp4");
            DownloadService.mux(asset(dir, "green.mp4"), asset(dir, "tone.m4a"), output, () -> {});
            verify(output, 0, "video/avc");
            verify(output, 1, "audio/mp4a-latm");
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, UUID.randomUUID() + ".mp4");
            values.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            assertNotNull(uri);
            try (OutputStream stream = resolver.openOutputStream(uri)) {
                Files.copy(output.toPath(), stream);
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            assertEquals(1, resolver.update(uri, values, null, null));
            task.outputUri = uri.toString();
            task.mimeType = "video/mp4";
            task.state = DownloadService.State.DONE;
            tasks.add(task);
            Intent intent = new Intent(context, LocalMediaPlayerActivity.class)
                    .putExtra(LocalMediaPlayerActivity.EXTRA_TASK_ID, task.id);
            try (ActivityScenario<LocalMediaPlayerActivity> scenario = ActivityScenario.launch(intent)) {
                awaitFrame(scenario, true);
                // Restore only the original background, keeping decoder and file identical.
                scenario.onActivity(a -> video(a).setBackgroundColor(Color.BLACK));
                awaitFrame(scenario, false);
                scenario.onActivity(a -> video(a).setBackground(null));
                awaitFrame(scenario, true);
                scenario.onActivity(a -> assertEquals(View.LAYOUT_DIRECTION_LTR,
                        ((View) video(a).getParent()).getLayoutDirection()));
                NovaPreferences.setLanguage(context, "ar");
                scenario.recreate();
                scenario.onActivity(a -> assertEquals(View.LAYOUT_DIRECTION_RTL,
                        ((View) video(a).getParent()).getLayoutDirection()));
                awaitFrame(scenario, true);
                exerciseTransport(scenario);
            }
        } finally {
            NovaPreferences.setLanguage(context, language);
            PlaybackSpeed.save(context, originalSpeed);
            tasks.remove(task);
            LocalMediaPlayerActivity.rememberPosition(context, task, 0, 0);
            if (uri != null) resolver.delete(uri, null, null);
            for (File file : dir.listFiles()) file.delete();
            dir.delete();
        }
    }
}
