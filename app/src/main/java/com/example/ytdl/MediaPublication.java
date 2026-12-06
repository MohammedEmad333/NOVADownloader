package com.example.ytdl;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteFullException;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;
import android.system.ErrnoException;
import android.system.OsConstants;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Pattern;

/** Copies a completed cache file into a tracked MediaStore row and commits it. */
final class MediaPublication {
    static final long STORAGE_RESERVE = 32L * 1024 * 1024;
    static final long SPACE_CHECK_INTERVAL = 4L * 1024 * 1024;
    private static final String LOW_SPACE =
            "Not enough space to save the completed download. Free some space and resume.";
    private static final String NO_VOLUME =
            "Shared storage is unavailable. Restore access to it and resume.";
    private static final String PENDING = MediaStore.MediaColumns.IS_PENDING;
    private static final Pattern POSIX_FULL =
            Pattern.compile("(?:^|: )(?:ENOSPC(?: \\(No space left on device\\))?|No space left on device)$");

    @FunctionalInterface
    interface SpaceProbe {
        long availableBytes() throws IOException;
    }

    static final class DestinationUnavailable extends IOException {
        DestinationUnavailable(Throwable cause) {
            super(NO_VOLUME, cause);
        }
    }

    private final Context context;
    private final SpaceProbe space;

    MediaPublication(Context context) {
        this(context, () -> primaryAvailableBytes(context));
    }

    MediaPublication(Context context, SpaceProbe space) {
        this.context = context;
        this.space = space;
    }

    private static long primaryAvailableBytes(Context context) throws IOException {
        try {
            final StorageManager manager = context.getSystemService(StorageManager.class);
            final StorageVolume volume = manager == null ? null : manager.getPrimaryStorageVolume();
            if (volume == null || !volume.isPrimary()
                    || !Environment.MEDIA_MOUNTED.equals(volume.getState())) {
                throw new DestinationUnavailable(null);
            }
            // API 29 exposes the same primary shared volume through Environment.
            final File directory = Build.VERSION.SDK_INT >= 30
                    ? volume.getDirectory() : Environment.getExternalStorageDirectory();
            if (directory == null) throw new DestinationUnavailable(null);
            return new StatFs(directory.getAbsolutePath()).getAvailableBytes();
        } catch (IllegalArgumentException | SecurityException unavailable) {
            throw new DestinationUnavailable(unavailable);
        }
    }

    /** IS_PENDING hides the file from the gallery until the copy is actually complete. */
    Uri download(File source, String displayName, String mimeType, Net.Control control)
            throws IOException {
        final ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
        values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
        values.put(PENDING, 1);
        return publish(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                values, source, control);
    }

    Uri audio(File source, String displayName, Net.Control control) throws IOException {
        final ContentValues values = new ContentValues();
        values.put(MediaStore.Audio.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg");
        values.put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/YTDL");
        values.put(PENDING, 1);
        return publish(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                values, source, control);
    }

    private Uri publish(Uri collection, ContentValues values, File source, Net.Control control)
            throws IOException {
        control.checkpoint();
        if (!source.isFile() || !source.canRead()) {
            throw new IOException("Completed cache file is missing or unreadable");
        }

        final ContentResolver resolver = context.getContentResolver();
        final PendingMediaLedger ledger = new PendingMediaLedger(context);
        Uri row = null;
        try {
            // Open and validate the source before requesting a MediaStore row.
            try (FileInputStream in = new FileInputStream(source)) {
                final long expected = in.getChannel().size();
                if (expected <= 0) throw new IOException("Completed cache file is empty");
                ensureSpace(space.availableBytes(), expected);
                control.checkpoint();

                final Uri inserted = resolver.insert(collection, values);
                if (!PendingMediaLedger.isOwnedItemUri(inserted)
                        || !inserted.toString().startsWith(collection + "/")) {
                    throw new IOException("MediaStore did not return an item in the destination collection");
                }
                row = inserted;
                ledger.record(row);
                try (OutputStream out = resolver.openOutputStream(row, "w")) {
                    if (out == null) throw new IOException("Couldn't open MediaStore for writing");
                    copy(in, out, source, expected, control);
                }
                if (source.length() != expected || in.getChannel().size() != expected) {
                    throw new IOException("Completed cache file size changed during publication");
                }
            }

            control.checkpoint();
            ensureSpace(space.availableBytes(), 0);
            final ContentValues finalized = new ContentValues();
            finalized.put(PENDING, 0);
            if (resolver.update(row, finalized, null, null) != 1) {
                throw new IOException("Couldn't finalize download in MediaStore");
            }
        } catch (IOException | RuntimeException failure) {
            final IOException error = publicationError(failure);
            if (row != null) rollbackPendingMedia(resolver, ledger, row, error);
            throw error;
        }

        // The row is already finalized. Recovery reconciles any retained marker.
        try {
            ledger.forget(row);
        } catch (IOException | RuntimeException failure) {
            android.util.Log.w("MediaPublication", "Could not remove finalized ledger marker", failure);
        }
        return row;
    }

    private void copy(FileInputStream in, OutputStream out, File source, long expected,
                      Net.Control control) throws IOException {
        final byte[] buffer = new byte[64 * 1024];
        long copied = 0;
        long nextCheck = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            control.checkpoint();
            final long remaining = expected - copied;
            if (read > remaining) {
                throw new IOException("Completed cache file grew during publication");
            }
            if (copied >= nextCheck) {
                if (source.length() != expected || in.getChannel().size() != expected) {
                    throw new IOException("Completed cache file size changed during publication");
                }
                ensureSpace(space.availableBytes(), remaining);
                nextCheck = copied + Math.min(remaining, SPACE_CHECK_INTERVAL);
            }
            out.write(buffer, 0, read);
            copied += read;
        }
        if (copied != expected) {
            throw new IOException("Completed cache file ended early during publication");
        }
    }

    static void ensureSpace(long available, long remaining) throws IOException {
        if (available < 0) throw new DestinationUnavailable(null);
        if (remaining < 0) throw new IllegalArgumentException("Negative bytes remaining");
        if (available < STORAGE_RESERVE || remaining > available - STORAGE_RESERVE) {
            throw new Net.StorageShortage(LOW_SPACE);
        }
    }

    static IOException publicationError(Exception failure) {
        if (failure instanceof Net.StorageShortage) return (Net.StorageShortage) failure;
        final Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
            final String message = cause.getMessage();
            if (cause instanceof Net.StorageShortage || cause instanceof SQLiteFullException
                    || (cause instanceof ErrnoException
                        && ((ErrnoException) cause).errno == OsConstants.ENOSPC)
                    || (cause instanceof IOException && message != null
                        && POSIX_FULL.matcher(message).find())) {
                return new Net.StorageShortage(LOW_SPACE, failure);
            }
        }
        return failure instanceof IOException ? (IOException) failure
                : new IOException("Couldn't save download in MediaStore", failure);
    }

    private static void rollbackPendingMedia(ContentResolver resolver, PendingMediaLedger ledger,
                                             Uri row, IOException error) {
        try {
            // Restrict deletion to this operation's row and require it to still be pending.
            // If finalization took effect before an error was reported, keep the user's file.
            if (resolver.delete(row, PENDING + " = ?", new String[]{"1"}) == 1) {
                ledger.forget(row);
            } else {
                error.addSuppressed(new IOException("MediaStore rollback could not confirm deletion"));
            }
        } catch (IOException | RuntimeException cleanupFailure) {
            if (cleanupFailure != error) error.addSuppressed(cleanupFailure);
        }
    }
}
