package com.example.ytdl;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.GrantPermissionRule;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class NovaDeviceTest {
    @Rule public final GrantPermissionRule notifications =
            android.os.Build.VERSION.SDK_INT >= 33
                    ? GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
                    : GrantPermissionRule.grant();

    private Context target() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    @Test public void activityResumesAndRecreatesWithAnUnsafeShareIgnored() {
        final String rejected = "https://127.0.0.1/private.mp4";
        final Intent share = new Intent(target(), MainActivity.class)
                .setAction(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, rejected);
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(share)) {
            scenario.onActivity(activity -> {
                assertNotNull(activity.getWindow().getDecorView());
                assertFalse(hasInput(activity.getWindow().getDecorView(), rejected));
            });
            scenario.moveToState(Lifecycle.State.CREATED);
            scenario.moveToState(Lifecycle.State.RESUMED);
            scenario.recreate();
            assertEquals(Lifecycle.State.RESUMED, scenario.getState());
            scenario.onActivity(activity ->
                    assertFalse(hasInput(activity.getWindow().getDecorView(), rejected)));
        }
    }

    private static boolean hasInput(View view, String text) {
        if (view instanceof EditText && text.contentEquals(((EditText) view).getText())) return true;
        if (view instanceof ViewGroup) {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasInput(group.getChildAt(i), text)) return true;
            }
        }
        return false;
    }

    @Test public void verifiesArtworkAndPropagatesPauseDuringTransfer() throws Exception {
        final ByteArrayOutputStream png = new ByteArrayOutputStream();
        final Bitmap bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        try {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png));
        } finally {
            bitmap.recycle();
        }
        final okhttp3.OkHttpClient fixture = new okhttp3.OkHttpClient.Builder()
                .addInterceptor(chain -> new okhttp3.Response.Builder()
                        .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200).message("fixture").body(okhttp3.ResponseBody.create(
                                okhttp3.MediaType.parse("image/png"), png.toByteArray())).build())
                .build();
        final File output = new File(target().getCacheDir(), "nova-cover-test-" + UUID.randomUUID());
        final File staging = new File(output.getPath() + ".tmp");
        final String url = "https://art.example.org/cover.png";
        try {
            final AtomicInteger checks = new AtomicInteger();
            try {
                CoverDownload.fetch(url, output, () -> {
                    if (checks.incrementAndGet() == 4) throw new Net.Paused();
                }, fixture);
                fail("Pause was not propagated");
            } catch (Net.Paused expected) {
                assertFalse(output.exists());
                assertFalse(staging.exists());
            }
            assertTrue(CoverDownload.fetch(url, output, () -> {}, fixture));
            assertArrayEquals(png.toByteArray(), Files.readAllBytes(output.toPath()));
            assertFalse(CoverDownload.validImage(output, "image/jpeg"));
        } finally {
            Files.deleteIfExists(staging.toPath());
            Files.deleteIfExists(output.toPath());
        }
    }

    @Test public void publishesOnlyCompleteBytesToMediaStore() throws Exception {
        final Context context = target();
        final ContentResolver resolver = context.getContentResolver();
        final File source = File.createTempFile("nova-instrumentation-", ".bin", context.getCacheDir());
        final byte[] fixture = {1, 2, 3, 4};
        Uri row = null;
        try {
            Files.write(source.toPath(), fixture);
            row = new MediaPublication(context).download(source, "nova-test-" + UUID.randomUUID() + ".bin",
                    "application/octet-stream", () -> {});
            try (Cursor result = resolver.query(row, new String[]{MediaStore.Downloads.IS_PENDING},
                    null, null, null)) {
                assertNotNull(result);
                assertTrue(result.moveToFirst());
                assertEquals(0, result.getInt(0));
            }
            try (InputStream data = resolver.openInputStream(row)) {
                assertNotNull(data);
                assertArrayEquals(fixture, Net.readLimited(data, fixture.length, "Test download"));
            }
        } finally {
            if (row != null) resolver.delete(row, null, null);
            Files.deleteIfExists(source.toPath());
        }
    }

    @Test public void storageShortageRollsBackAnOwnedPendingRowOnAndroid() throws Exception {
        final Context context = target();
        final ContentResolver resolver = context.getContentResolver();
        final PendingMediaLedger ledger = new PendingMediaLedger(context);
        final Set<String> priorEntries = ledger.snapshot().stream()
                .map(entry -> entry.uri).collect(Collectors.toSet());
        final File source = File.createTempFile("nova-rollback-", ".mp3", context.getCacheDir());
        final byte[] fixture = {4, 3, 2, 1};
        final AtomicInteger probes = new AtomicInteger();
        final AtomicReference<Uri> testRow = new AtomicReference<>();
        try {
            Files.write(source.toPath(), fixture);
            final MediaPublication publication = new MediaPublication(context, () -> {
                if (probes.incrementAndGet() == 1) return Long.MAX_VALUE;
                for (PendingMediaLedger.Entry entry : ledger.snapshot()) {
                    if (!priorEntries.contains(entry.uri)) {
                        assertNull(testRow.get());
                        testRow.set(Uri.parse(entry.uri));
                    }
                }
                assertNotNull(testRow.get());
                assertEquals(MediaStore.VOLUME_EXTERNAL_PRIMARY, MediaStore.getVolumeName(testRow.get()));
                return 0;
            });
            final Net.StorageShortage failure = assertThrows(Net.StorageShortage.class,
                    () -> publication.audio(source, "nova-test-" + UUID.randomUUID() + ".mp3",
                            () -> {}));
            assertEquals(java.util.Arrays.toString(failure.getSuppressed()),
                    0, failure.getSuppressed().length);
            final Uri collection = MediaStore.Audio.Media.getContentUri(
                    MediaStore.VOLUME_EXTERNAL_PRIMARY);
            try (Cursor row = resolver.query(MediaStore.setIncludePending(collection),
                    new String[]{MediaStore.MediaColumns._ID}, MediaStore.MediaColumns._ID + " = ?",
                    new String[]{Long.toString(ContentUris.parseId(testRow.get()))}, null)) {
                assertNotNull(row);
                assertFalse(row.moveToFirst());
            }
            assertEquals(priorEntries, ledger.snapshot().stream()
                    .map(entry -> entry.uri).collect(Collectors.toSet()));
            assertArrayEquals(fixture, Files.readAllBytes(source.toPath()));
        } finally {
            try {
                final Uri row = testRow.get();
                // A deleted audio item no longer grants access to its item URI.
                if (row != null && ledger.snapshot().stream()
                        .anyMatch(entry -> entry.uri.equals(row.toString()))) {
                    if (resolver.delete(row, MediaStore.MediaColumns.IS_PENDING + " = ?",
                            new String[]{"1"}) == 1) ledger.forget(row);
                }
            } finally {
                Files.deleteIfExists(source.toPath());
            }
        }
    }
}
