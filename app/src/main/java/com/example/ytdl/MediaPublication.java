package com.example.ytdl;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Copies a completed cache file into a tracked MediaStore row and commits it. */
final class MediaPublication {
    private final Context context;

    MediaPublication(Context context) {
        this.context = context;
    }

    /** IS_PENDING hides the file from the gallery until the copy is actually complete. */
    Uri download(final File source, final String displayName, final String mimeType,
                        final Net.Control control) throws IOException {
        control.checkpoint();
        final ContentResolver resolver = context.getContentResolver();
        final ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
        values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
        values.put(MediaStore.Downloads.IS_PENDING, 1);

        return publish(resolver, MediaStore.Downloads.EXTERNAL_CONTENT_URI, values, source, control);
    }

    Uri audio(File source, String displayName, Net.Control control) throws IOException {
        control.checkpoint();
        final ContentValues values = new ContentValues();
        values.put(MediaStore.Audio.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg");
        values.put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/YTDL");
        values.put(MediaStore.Audio.Media.IS_PENDING, 1);
        return publish(context.getContentResolver(), MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                values, source, control);
    }

    private Uri publish(ContentResolver resolver, Uri collection, ContentValues values,
                        File source, Net.Control control) throws IOException {
        final Uri uri = resolver.insert(collection, values);
        if (uri == null) throw new IOException("MediaStore wouldn't accept the file");
        recordPendingOrRollback(resolver, uri);
        try {
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) {
                    throw new IOException("couldn't open the destination for writing");
                }
                final byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    control.checkpoint();
                    out.write(buffer, 0, read);
                }
            }
            control.checkpoint();
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            if (resolver.update(uri, values, null, null) <= 0) {
                throw new IOException("Couldn't finalize download in MediaStore");
            }
            forgetFinalizedMedia(uri);
            return uri;
        } catch (final Exception e) {
            rollbackPendingMedia(resolver, uri, e);
            throw e instanceof IOException ? (IOException) e
                    : new IOException("Couldn't save download in MediaStore", e);
        }
    }
    /** Record the exact new row before copying anything to it. */
    private void recordPendingOrRollback(final ContentResolver resolver, final Uri uri)
            throws IOException {
        try {
            new PendingMediaLedger(context).record(uri);
        } catch (final IOException failure) {
            // A non-tracked row must not be written to: undo insertion first.
            try {
                if (resolver.delete(uri, null, null) != 1) {
                    failure.addSuppressed(new IOException("Could not undo untracked MediaStore insert"));
                }
            } catch (final RuntimeException rollbackError) {
                failure.addSuppressed(rollbackError);
            }
            throw failure;
        }
    }

    private void forgetFinalizedMedia(final Uri uri) {
        // MediaStore already committed IS_PENDING=0. A stale ledger marker is
        // harmless: the recovery scan verifies the row before deleting.
        try {
            new PendingMediaLedger(context).forget(uri);
        } catch (final IOException failure) {
            android.util.Log.w("MediaPublication",
                    "Could not remove completed media ledger marker", failure);
        }
    }

    private void rollbackPendingMedia(final ContentResolver resolver, final Uri uri,
                                     final Exception error) {
        try {
            if (resolver.delete(uri, null, null) == 1) {
                new PendingMediaLedger(context).forget(uri);
            } else {
                // Keep ledger evidence for a later, confirmed recovery.
                error.addSuppressed(new IOException("MediaStore rollback did not delete the row"));
            }
        } catch (final IOException | RuntimeException cleanupFailure) {
            error.addSuppressed(cleanupFailure);
        }
    }

}
