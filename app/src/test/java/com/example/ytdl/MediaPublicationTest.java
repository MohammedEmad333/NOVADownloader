package com.example.ytdl;

import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteFullException;
import android.net.Uri;
import android.provider.MediaStore;
import android.system.ErrnoException;
import android.system.OsConstants;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.example.ytdl.MediaPublication.SPACE_CHECK_INTERVAL;
import static com.example.ytdl.MediaPublication.STORAGE_RESERVE;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public final class MediaPublicationTest {
    private static final String PENDING = MediaStore.MediaColumns.IS_PENDING;
    private static final Uri DOWNLOADS =
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private static final Uri AUDIO =
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private static final Uri OTHER_FILE = ContentUris.withAppendedId(DOWNLOADS, 123);
    private static final Net.Control CONTINUE = () -> {};
    private static final byte[] MEDIA = {1, 2, 3, 4, 5};

    private Context context;
    private FakeMediaProvider provider;
    private PendingMediaLedger ledger;

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        ledger = new PendingMediaLedger(context);
        provider = new FakeMediaProvider();
        provider.rows.put(OTHER_FILE, 0);
        ShadowContentResolver.registerProviderInternal("media", provider);
    }

    @After public void existingMediaSurvives() {
        assertEquals(Integer.valueOf(0), provider.rows.get(OTHER_FILE));
    }

    private final class FakeMediaProvider extends ContentProvider {
        final Map<Uri, Integer> rows = new HashMap<>();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Uri inserted;
        int inserts;
        int deletes;
        boolean failDelete;
        boolean finalizeBeforeThrow;
        RuntimeException insertFailure;
        RuntimeException openFailure;
        IOException writeFailure;
        IOException closeFailure;
        RuntimeException updateFailure;

        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return null; }
        @Override public Cursor query(Uri uri, String[] columns, String selection,
                                      String[] selectionArgs, String orderBy) { return null; }

        @Override public Uri insert(Uri collection, ContentValues values) {
            inserts++;
            if (insertFailure != null) throw insertFailure;
            inserted = ContentUris.withAppendedId(collection, inserts);
            rows.put(inserted, values.getAsInteger(PENDING));
            bytes.reset();
            Shadows.shadowOf(context.getContentResolver()).registerOutputStreamSupplier(inserted, () -> {
                if (openFailure != null) throw openFailure;
                return new OutputStream() {
                    @Override public void write(int value) throws IOException {
                        if (writeFailure != null) throw writeFailure;
                        bytes.write(value);
                    }

                    @Override public void write(byte[] buffer, int offset, int length)
                            throws IOException {
                        if (writeFailure != null) throw writeFailure;
                        bytes.write(buffer, offset, length);
                    }

                    @Override public void close() throws IOException {
                        if (closeFailure != null) throw closeFailure;
                    }
                };
            });
            return inserted;
        }

        @Override public int update(Uri row, ContentValues values, String selection,
                                    String[] selectionArgs) {
            assertEquals(inserted, row);
            if (updateFailure != null && !finalizeBeforeThrow) throw updateFailure;
            rows.put(row, values.getAsInteger(PENDING));
            if (updateFailure != null) throw updateFailure;
            return 1;
        }

        @Override public int delete(Uri row, String selection, String[] selectionArgs) {
            assertEquals(inserted, row);
            assertEquals(PENDING + " = ?", selection);
            assertArrayEquals(new String[]{"1"}, selectionArgs);
            deletes++;
            if (failDelete) throw new SecurityException("Rollback denied");
            return rows.remove(row, 1) ? 1 : 0;
        }
    }

    private File source(byte[] bytes) throws IOException {
        final File file = File.createTempFile("publication-", ".bin", context.getCacheDir());
        Files.write(file.toPath(), bytes);
        return file;
    }

    private Uri publish(File file, MediaPublication.SpaceProbe space) throws IOException {
        return new MediaPublication(context, space).download(
                file, "Test.mp4", "video/mp4", CONTINUE);
    }

    private void assertRolledBack(File source, byte[] original) throws IOException {
        assertEquals(1, provider.deletes);
        assertFalse(provider.rows.containsKey(provider.inserted));
        assertTrue(ledger.snapshot().isEmpty());
        assertArrayEquals(original, Files.readAllBytes(source.toPath()));
    }

    @Test public void storageCalculationIncludesTheExactReserveAndHandlesLargeSizes()
            throws IOException {
        MediaPublication.ensureSpace(STORAGE_RESERVE, 0);
        MediaPublication.ensureSpace(STORAGE_RESERVE + 12, 12);
        MediaPublication.ensureSpace(STORAGE_RESERVE + 13, 12);
        MediaPublication.ensureSpace(STORAGE_RESERVE + (1L << 35), 1L << 35);
        MediaPublication.ensureSpace(Long.MAX_VALUE, Long.MAX_VALUE - STORAGE_RESERVE);
        assertThrows(Net.StorageShortage.class,
                () -> MediaPublication.ensureSpace(STORAGE_RESERVE + 11, 12));
        assertThrows(Net.StorageShortage.class,
                () -> MediaPublication.ensureSpace(Long.MAX_VALUE, Long.MAX_VALUE));
    }

    @Test public void missingEmptyUnavailableAndInsufficientSourcesNeverInsert() throws Exception {
        final File empty = source(new byte[0]);
        final File complete = source(MEDIA);
        final File missing = new File(empty.getPath() + ".missing");
        assertThrows(IOException.class, () -> publish(missing, () -> Long.MAX_VALUE));
        assertThrows(IOException.class, () -> publish(empty, () -> Long.MAX_VALUE));
        assertThrows(MediaPublication.DestinationUnavailable.class, () -> publish(complete, () -> -1));
        assertThrows(Net.StorageShortage.class,
                () -> publish(complete, () -> STORAGE_RESERVE + MEDIA.length - 1));
        assertEquals(0, provider.inserts);
        assertTrue(ledger.snapshot().isEmpty());
        assertArrayEquals(MEDIA, Files.readAllBytes(complete.toPath()));
    }

    @Test public void successfulPublicationCommitsOnlyCompleteBytesToPrimaryDownloads()
            throws Exception {
        final File complete = source(MEDIA);
        final Uri row = publish(complete,
                () -> STORAGE_RESERVE + MEDIA.length - provider.bytes.size());
        assertEquals(DOWNLOADS, row.buildUpon().path(DOWNLOADS.getPath()).build());
        assertEquals(Integer.valueOf(0), provider.rows.get(row));
        assertArrayEquals(MEDIA, provider.bytes.toByteArray());
        assertArrayEquals(MEDIA, Files.readAllBytes(complete.toPath()));
        assertTrue(ledger.snapshot().isEmpty());
    }

    @Test public void periodicCheckRequiresSpaceForAllRemainingBytes() throws Exception {
        final byte[] original = new byte[(int) (SPACE_CHECK_INTERVAL + 2 * 64 * 1024)];
        original[0] = 42;
        final File complete = source(original);
        final AtomicInteger probes = new AtomicInteger();
        assertThrows(Net.StorageShortage.class, () -> publish(complete,
                () -> probes.incrementAndGet() < 3
                        ? STORAGE_RESERVE + original.length : STORAGE_RESERVE + 64 * 1024));
        assertEquals(3, probes.get());
        assertEquals(SPACE_CHECK_INTERVAL, provider.bytes.size());
        assertRolledBack(complete, original);
    }

    @Test public void sourceGrowthDuringCopyRollsBackInsteadOfPublishing() throws Exception {
        final File complete = source(MEDIA);
        final AtomicInteger probes = new AtomicInteger();
        assertThrows(IOException.class, () -> publish(complete, () -> {
            if (probes.incrementAndGet() == 2) {
                Files.write(complete.toPath(), new byte[]{1, 2, 3, 4, 5, 6});
            }
            return Long.MAX_VALUE;
        }));
        assertRolledBack(complete, new byte[]{1, 2, 3, 4, 5, 6});
    }

    @Test public void sourceTruncationDuringCopyRollsBackInsteadOfPublishing() throws Exception {
        final File complete = source(new byte[128 * 1024]);
        final AtomicInteger probes = new AtomicInteger();
        assertThrows(IOException.class, () -> publish(complete, () -> {
            if (probes.incrementAndGet() == 2) Files.write(complete.toPath(), MEDIA);
            return Long.MAX_VALUE;
        }));
        assertRolledBack(complete, MEDIA);
    }

    @Test public void identifiesWrappedEnospcAndSqliteFullWithoutTreatingOtherErrorsAsFull() {
        final IOException unrelated = new IOException("Provider I/O error");
        assertSame(unrelated, MediaPublication.publicationError(unrelated));
        assertFalse(MediaPublication.publicationError(new SecurityException("No space left on device"))
                instanceof Net.StorageShortage);
        assertFalse(MediaPublication.publicationError(new IOException(
                new ErrnoException("open", OsConstants.EACCES))) instanceof Net.StorageShortage);
        for (Exception failure : List.of(new IOException(new ErrnoException("write", OsConstants.ENOSPC)),
                new IllegalStateException(new SQLiteFullException("Database full")),
                new IOException("write failed: ENOSPC (No space left on device)"),
                new java.io.FileNotFoundException("/some/path: No space left on device"))) {
            final IOException result = MediaPublication.publicationError(failure);
            assertTrue(result instanceof Net.StorageShortage);
            assertSame(failure, result.getCause());
        }
    }

    @Test public void storageFailureDuringInsertDoesNotTryToDeleteAnyRow() throws Exception {
        final File complete = source(MEDIA);
        provider.insertFailure = new SQLiteFullException("Database full");
        assertThrows(Net.StorageShortage.class, () -> publish(complete, () -> Long.MAX_VALUE));
        assertEquals(0, provider.deletes);
        assertTrue(ledger.snapshot().isEmpty());
        assertArrayEquals(MEDIA, Files.readAllBytes(complete.toPath()));
    }

    @Test public void storageFailureDuringOpenRollsBackOnlyThePendingRow() throws Exception {
        final File complete = source(MEDIA);
        provider.openFailure = new IllegalStateException(new ErrnoException("open", OsConstants.ENOSPC));
        assertThrows(Net.StorageShortage.class, () -> publish(complete, () -> Long.MAX_VALUE));
        assertRolledBack(complete, MEDIA);
    }

    @Test public void storageFailureDuringWriteRollsBackOnlyThePendingRow() throws Exception {
        final File complete = source(MEDIA);
        provider.writeFailure = new IOException(new ErrnoException("write", OsConstants.ENOSPC));
        assertThrows(Net.StorageShortage.class, () -> publish(complete, () -> Long.MAX_VALUE));
        assertRolledBack(complete, MEDIA);
    }

    @Test public void storageFailureDuringCloseRollsBackOnlyThePendingRow() throws Exception {
        final File complete = source(MEDIA);
        provider.closeFailure = new IOException(new ErrnoException("close", OsConstants.ENOSPC));
        assertThrows(Net.StorageShortage.class, () -> publish(complete, () -> Long.MAX_VALUE));
        assertRolledBack(complete, MEDIA);
    }

    @Test public void storageFailureDuringFinalizationRollsBackOnlyThePendingRow() throws Exception {
        final File complete = source(MEDIA);
        provider.updateFailure = new SQLiteFullException("Database full");
        assertThrows(Net.StorageShortage.class, () -> publish(complete, () -> Long.MAX_VALUE));
        assertRolledBack(complete, MEDIA);
    }

    @Test public void failedRollbackRetainsLedgerAndPreservesBothErrors() throws Exception {
        final File complete = source(MEDIA);
        provider.closeFailure = new IOException("No space left on device");
        provider.failDelete = true;
        final Net.StorageShortage failure = assertThrows(Net.StorageShortage.class,
                () -> publish(complete, () -> Long.MAX_VALUE));
        assertSame(provider.closeFailure, failure.getCause());
        assertEquals(1, failure.getSuppressed().length);
        assertTrue(failure.getSuppressed()[0] instanceof SecurityException);
        assertEquals(provider.inserted.toString(), ledger.snapshot().get(0).uri);
        assertArrayEquals(MEDIA, Files.readAllBytes(complete.toPath()));
    }

    @Test public void ambiguousFinalizationKeepsTheAlreadyPublishedRow() throws Exception {
        final File complete = source(MEDIA);
        provider.updateFailure = new IllegalStateException("Provider disconnected after commit");
        provider.finalizeBeforeThrow = true;
        final IOException failure = assertThrows(IOException.class,
                () -> publish(complete, () -> Long.MAX_VALUE));
        assertFalse(failure instanceof Net.StorageShortage);
        assertEquals(Integer.valueOf(0), provider.rows.get(provider.inserted));
        assertEquals(provider.inserted.toString(), ledger.snapshot().get(0).uri);
        assertArrayEquals(MEDIA, Files.readAllBytes(complete.toPath()));
    }

    @Test public void normalVideoPauseRestoresAndRetriesTheCompletedBytes() throws Exception {
        assertQueueRecovery(DownloadService.Spec.muxed(720, "720p"),
                DownloadService.PublicationSource.VIDEO, DOWNLOADS);
    }

    @Test public void megaPauseKeepsCiphertextAndRetriesVerifiedPlaintext() throws Exception {
        assertQueueRecovery(DownloadService.Spec.mega(),
                DownloadService.PublicationSource.MERGED, DOWNLOADS);
    }

    @Test public void publicHlsPauseRestoresAndRetriesTheRemuxedOutput() throws Exception {
        assertQueueRecovery(DownloadService.Spec.hls(),
                DownloadService.PublicationSource.PUBLIC_HLS, DOWNLOADS);
    }

    @Test public void mp3PauseRestoresAndRetriesTheEncodedAudio() throws Exception {
        assertQueueRecovery(DownloadService.Spec.mp3(128),
                DownloadService.PublicationSource.MP3, AUDIO);
    }

    @SuppressWarnings("unchecked")
    private static List<DownloadService.Task> queue() throws ReflectiveOperationException {
        final Field field = DownloadService.class.getDeclaredField("TASKS");
        field.setAccessible(true);
        return (List<DownloadService.Task>) field.get(null);
    }

    private void assertQueueRecovery(DownloadService.Spec spec,
                                     DownloadService.PublicationSource output, Uri collection)
            throws Exception {
        final ServiceController<DownloadService> controller =
                Robolectric.buildService(DownloadService.class).create();
        final DownloadService service = controller.get();
        final String url = "https://example.invalid/do-not-resolve";
        final DownloadService.Task task = new DownloadService.Task(url, "Fixture", spec);
        final File completed = output.file(context, task);
        final File ciphertext = DownloadService.PublicationSource.VIDEO.file(context, task);
        final byte[] encrypted = {8, 7, 6, 5, 4};
        final boolean mega = spec.kind == DownloadService.Kind.MEGA;
        final List<DownloadService.Task> tasks = queue();
        tasks.clear();
        tasks.add(task);
        try {
            Files.write(completed.toPath(), MEDIA);
            if (mega) Files.write(ciphertext.toPath(), encrypted);
            service.preparePublication(task, output);
            provider.closeFailure = new IOException("No space left on device");
            service.process(task, CONTINUE, new MediaPublication(context, () -> Long.MAX_VALUE));
            assertEquals(DownloadService.State.PAUSED, task.state);
            assertNotNull(task.error);
            assertNull(task.outputUri);
            assertRolledBack(completed, MEDIA);
            if (mega) assertArrayEquals(encrypted, Files.readAllBytes(ciphertext.toPath()));

            final String saved = new QueueFileStore(new File(context.getFilesDir(), "queue.json")).read();
            final DownloadService.Task restored = DownloadService.decodeQueue(
                    new org.json.JSONArray(saved)).tasks.get(0);
            assertEquals(task.id, restored.id);
            assertEquals(url, restored.pageUrl);
            assertEquals(spec.kind, restored.spec.kind);
            assertEquals(DownloadService.State.PAUSED, restored.state);
            assertNull(restored.videoUrl);
            tasks.set(0, restored);
            assertTrue(DownloadService.applyResumeRequest(restored));
            provider.closeFailure = null;

            // The task has no resolved URL. The only successful route is republishing the cache.
            service.process(restored, CONTINUE, new MediaPublication(context, () -> Long.MAX_VALUE));
            assertEquals(DownloadService.State.DONE, restored.state);
            assertNull(restored.error);
            assertEquals(provider.inserted.toString(), restored.outputUri);
            assertEquals(collection, provider.inserted.buildUpon().path(collection.getPath()).build());
            assertArrayEquals(MEDIA, provider.bytes.toByteArray());
            assertFalse(completed.exists());
            if (mega) assertFalse(ciphertext.exists());
        } finally {
            tasks.clear();
            controller.destroy();
        }
    }

    @Test public void cancelExplicitlyRemovesPausedMegaCacheFiles() throws Exception {
        final ServiceController<DownloadService> controller =
                Robolectric.buildService(DownloadService.class).create();
        final DownloadService service = controller.get();
        final DownloadService.Task task = new DownloadService.Task(
                "https://example.invalid/do-not-resolve", "Fixture", DownloadService.Spec.mega());
        final File plain = DownloadService.PublicationSource.MERGED.file(context, task);
        final File encrypted = DownloadService.PublicationSource.VIDEO.file(context, task);
        try {
            Files.write(plain.toPath(), MEDIA);
            Files.write(encrypted.toPath(), MEDIA);
            service.preparePublication(task, DownloadService.PublicationSource.MERGED);
            service.process(task, CONTINUE, new MediaPublication(context, () -> STORAGE_RESERVE));
            assertEquals(DownloadService.State.PAUSED, task.state);
            DownloadService.cancel(context, task);
            assertEquals(DownloadService.State.CANCELLED, task.state);
            assertFalse(plain.exists());
            assertFalse(encrypted.exists());
            assertFalse(task.toJson().has("completedOutput"));
        } finally {
            controller.destroy();
        }
    }
}
