package com.example.ytdl;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.StatFs;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Fetches optional MP3 artwork without borrowing the media transfer's retry budget. */
final class CoverDownload {
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final long STORAGE_RESERVE = 32L * 1024 * 1024;
    private static final long MAX_PIXELS = 8_000_000;
    private static final Set<String> TYPES = Set.of("jpeg", "png", "webp");
    private static final OkHttpClient HTTP = Net.HTTP.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS).build();

    private CoverDownload() {}

    static boolean fetch(String url, File output, Net.Control control) throws IOException {
        return fetch(url, output, control, HTTP);
    }

    static boolean fetch(String url, File output, Net.Control control, Call.Factory calls)
            throws IOException {
        control.checkpoint();
        if (url == null || url.isEmpty()) return false;
        final File staging = new File(output.getPath() + ".tmp");
        try {
            final Request request = new Request.Builder().url(PublicUrls.requireHttps(url))
                    .header("User-Agent", Net.USER_AGENT).build();
            try (Response response = calls.newCall(request).execute()) {
                control.checkpoint();
                if (!response.isSuccessful() || response.body() == null) return false;
                final MediaType type = response.body().contentType();
                if (type == null || !"image".equals(type.type())
                        || !TYPES.contains(type.subtype())) return false;
                final long expected = response.body().contentLength();
                if (expected > MAX_BYTES) return false;
                final StatFs storage = new StatFs(output.getAbsoluteFile().getParent());
                if (storage.getAvailableBytes() < STORAGE_RESERVE + Math.max(0, expected)) return false;

                long total = 0;
                try (InputStream input = response.body().byteStream();
                     FileOutputStream file = new FileOutputStream(staging)) {
                    final byte[] buffer = new byte[32 * 1024];
                    while (true) {
                        control.checkpoint();
                        final int count = input.read(buffer);
                        if (count < 0) break;
                        total += count;
                        storage.restat(output.getAbsoluteFile().getParent());
                        if (total > MAX_BYTES
                                || storage.getAvailableBytes() < STORAGE_RESERVE + count) return false;
                        file.write(buffer, 0, count);
                    }
                }
                if (total == 0 || expected >= 0 && total != expected
                        || !validImage(staging, type.type() + "/" + type.subtype())) return false;
            }
            control.checkpoint();
            Files.move(staging.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (Net.Paused | Net.Cancelled | Net.NetworkBlocked stopped) {
            throw stopped;
        } catch (IOException | IllegalArgumentException invalidArtwork) {
            control.checkpoint();
            return false;
        } finally {
            staging.delete();
        }
    }

    static boolean validImage(File staging, String contentType) {
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(staging.getPath(), bounds);
        if (!contentType.equals(bounds.outMimeType) || bounds.outWidth <= 0 || bounds.outHeight <= 0
                || (long) bounds.outWidth * bounds.outHeight > MAX_PIXELS) return false;
        final Bitmap bitmap = BitmapFactory.decodeFile(staging.getPath());
        if (bitmap == null) return false;
        bitmap.recycle();
        return true;
    }
}
