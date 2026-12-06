package com.example.ytdl;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import android.os.StatFs;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;

/** HTTP shared between the extractor and the download service. */
public final class Net {

    public static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0";

    /**
     * YouTube throttles a single long-lived GET on a stream URL to about playback speed —
     * the point is to stop a player buffering a whole video, and a downloader eats the same
     * limit. Each new ranged request gets a fresh budget, so never ask for much at once.
     *
     * That workaround turned out to buy pause/resume almost for free: the transfer is already
     * a sequence of ranged requests, so stopping between them and later restarting from the
     * partial file's length costs nothing extra.
     */
    private static final long CHUNK_BYTES = 4L * 1024 * 1024;
    private static final int CHUNK_RETRIES = 3;
    private static final long MAX_RETRY_AFTER_MS = 30_000L;
    private static final long STORAGE_RESERVE_BYTES = 32L * 1024 * 1024;

    public static final OkHttpClient HTTP = PublicUrls.client(true, host -> true)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build();

    static final OkHttpClient NO_REDIRECT_HTTP = PublicUrls.client(false, host -> true)
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build();

    private Net() {
    }

    private static boolean extractorReady;

    /**
     * NewPipe.init sets static state and must run once before any extraction. Both the
     * activity and the service extract now — the service resolves playlist items and
     * re-derives expired URLs — so neither can assume the other got here first.
     */
    public static synchronized void ensureExtractor() {
        if (!extractorReady) {
            org.schabi.newpipe.extractor.NewPipe.init(new OkHttpDownloader(),
                    new org.schabi.newpipe.extractor.localization.Localization("en", "US"));
            extractorReady = true;
        }
    }

    /** Thrown to unwind a transfer cleanly. Partial files are kept for resuming. */
    public static final class Paused extends IOException {
        public Paused() {
            super("paused");
        }
    }

    /** Thrown when Wi-Fi-only mode is enabled and Wi-Fi is unavailable. */
    public static final class NetworkBlocked extends IOException {
        public NetworkBlocked() {
            super("waiting for Wi-Fi");
        }
    }

    /** A resumed response that cannot be safely appended to the existing partial file. */
    static final class UnsafeResume extends IOException {
        UnsafeResume(final String message) {
            super(message);
        }
    }

    /** Thrown to unwind a transfer for good. Partial files are discarded. */
    public static final class Cancelled extends IOException {
        public Cancelled() {
            super("cancelled");
        }
    }

    /** Bytes so far and total, or -1 total while it's still unknown. */
    public interface Progress {
        void onProgress(long done, long total);
    }

    /** Checked between chunks and between buffer reads. Throws to stop. */
    public interface Control {
        void checkpoint() throws Paused, Cancelled, NetworkBlocked;
    }

    /**
     * A stream URL that's no longer valid. YouTube's expire after a few hours, so this is
     * what a download paused overnight hits on resume — the URL is stale, not the file.
     */
    public static boolean isStale(final IOException e) {
        final String message = e.getMessage();
        return message != null && (message.contains("HTTP 403") || message.contains("HTTP 401"));
    }

    /**
     * Downloads to dest, resuming automatically if a partial file is already there.
     *
     * Resume works by trusting the file on disk: whatever length it has is the offset to ask
     * for next. That holds only because the file is append-only and is deleted outright on
     * cancel or failure — it's never left in a state where its length lies about what's in it.
     *
     * expectedTotal is the other half of that guarantee, and it matters once URLs can be
     * re-derived after expiry. A fresh URL is supposed to serve identical bytes for the same
     * itag, and in practice does — but if it ever didn't, appending to the old partial would
     * produce a corrupt file with no error anywhere. Pass the length recorded on the first
     * attempt and a mismatch becomes a loud failure instead of a broken video. Pass -1 when
     * nothing is known yet.
     */
    public static void fetchToFile(final String url, final File dest, final long expectedTotal,
                                   final Progress progress, final Control control)
            throws IOException {
        fetchToFile(url, dest, expectedTotal, progress, control, HTTP);
    }

    /** Public-link transfers use an isolated DNS-validated client. */
    static void fetchToFile(final String url, final File dest, final long expectedTotal,
                            final Progress progress, final Control control,
                            final OkHttpClient client) throws IOException {

        long written = dest.exists() ? dest.length() : 0;
        long total = -1;
        // This strong entity tag is scoped to one transfer attempt. It prevents
        // mixing bytes from two different HTTP representations between chunks.
        String rangeValidator = ResumeIdentity.read(dest);
        ensureWritableSpace(dest, CHUNK_BYTES);

        // Append, never truncate — the existing bytes are the resume point.
        try (OutputStream out = new FileOutputStream(dest, true)) {
            while (total < 0 || written < total) {
                control.checkpoint();

                final long chunkStart = written;
                ensureWritableSpace(dest, CHUNK_BYTES);
                int attempt = 0;
                while (true) {
                    control.checkpoint();
                    final long requestStart = written;
                    final okhttp3.Request.Builder requestBuilder = new okhttp3.Request.Builder()
                            .url(url)
                            .header("User-Agent", USER_AGENT)
                            // OkHttp normally advertises gzip and transparently decodes it.
                            // Byte ranges must be offsets in the *saved* representation.
                            .header("Accept-Encoding", "identity")
                            .header("Range", "bytes=" + requestStart + "-"
                                    + (requestStart + CHUNK_BYTES - 1));
                    if (requestStart > 0 && rangeValidator != null) {
                        requestBuilder.header("If-Range", rangeValidator);
                    }
                    final okhttp3.Request request = requestBuilder.build();

                    try (okhttp3.Response response = client.newCall(request).execute()) {
                        final int code = response.code();

                        // A 416 can mean the partial is already complete, but only if the
                        // server's reported total agrees with what we have. Treating every
                        // non-empty partial as complete can silently accept a truncated file.
                        if (code == 416 && written > 0) {
                            final long reportedTotal =
                                    unsatisfiedRangeTotal(response.header("Content-Range"));
                            if (reportedTotal > 0 && written == reportedTotal) {
                                if (expectedTotal > 0 && reportedTotal != expectedTotal) {
                                    throw new UnsafeResume("stream length changed on resume ("
                                            + expectedTotal + " -> " + reportedTotal + " bytes)");
                                }
                                progress.onProgress(written, reportedTotal);
                                return;
                            }
                            // Never trust a local expected length as evidence of remote
                            // completion: 416 without a valid */total may mean an error,
                            // a changed resource or a server that ignored the range.
                            throw new UnsafeResume("HTTP 416 before partial was confirmed complete"
                                    + " (have " + written + " bytes"
                                    + (reportedTotal > 0 ? ", server says " + reportedTotal : "")
                                    + ")");
                        }
                        if (code != 200 && code != 206) {
                            if (isTransientHttp(code) && attempt < CHUNK_RETRIES) {
                                attempt++;
                                final long suggestedWait = retryAfterMillis(
                                        response.header("Retry-After"),
                                        System.currentTimeMillis());
                                // Release the connection before waiting to retry.
                                response.close();
                                retryDelay(control, attempt, suggestedWait);
                                continue;
                            }
                            throw new IOException(code == 429
                                    ? "HTTP 429 (rate limited; please retry later)"
                                    : "HTTP " + code);
                        }

                        // A proxy may ignore Accept-Encoding: identity. Never append
                        // compressed bytes at offsets measured on the decoded body.
                        final String contentEncoding = response.header("Content-Encoding");
                        if (contentEncoding != null
                                && !"identity".equalsIgnoreCase(contentEncoding.trim())) {
                            throw new UnsafeResume("unsupported Content-Encoding for download");
                        }

                        // Validate every 206 response, including the very first chunk.
                        // A wrong first offset or a changed total would corrupt the file.
                        if (requestStart > 0 && code != 206) {
                            throw new UnsafeResume("server ignored resume range at "
                                    + requestStart + " bytes");
                        }
                        long declaredRangeBytes = -1;
                        if (code == 206) {
                            final String contentRange = response.header("Content-Range");
                            if (!isValidPartialContentRange(contentRange)) {
                                throw new UnsafeResume("range mismatch (invalid Content-Range)");
                            }
                            final long rangeStart = contentRangeStart(contentRange);
                            final long rangeEnd = contentRangeEnd(contentRange);
                            final long rangeTotal = contentRangeTotal(contentRange);
                            final long requestedEnd = requestStart + CHUNK_BYTES - 1;
                            if (rangeStart != requestStart) {
                                throw new UnsafeResume((requestStart > 0 ? "resume " : "")
                                        + "range mismatch (requested " + requestStart
                                        + ", got " + rangeStart + ")");
                            }
                            if (rangeEnd < rangeStart || rangeEnd > requestedEnd) {
                                throw new UnsafeResume("invalid Content-Range end "
                                        + rangeEnd + " for requested end " + requestedEnd);
                            }
                            if (rangeTotal <= 0 || rangeEnd >= rangeTotal) {
                                throw new UnsafeResume("invalid Content-Range total "
                                        + rangeTotal + " for end " + rangeEnd);
                            }
                            if (total > 0 && rangeTotal != total) {
                                throw new UnsafeResume("stream length changed between chunks ("
                                        + total + " -> " + rangeTotal + " bytes)");
                            }
                            final String responseEtag = strongEtag(response.header("ETag"));
                            if (rangeValidator != null
                                    && !rangeValidator.equals(responseEtag)) {
                                throw new UnsafeResume("stream ETag changed or disappeared"
                                        + " between chunks/resume");
                            }
                            if (rangeValidator == null) {
                                rangeValidator = responseEtag;
                                // Do not certify pre-existing bytes from an old download
                                // unless they were captured with this same validator.
                                if (requestStart == 0 && responseEtag != null) {
                                    ResumeIdentity.write(dest, responseEtag);
                                }
                            }
                            declaredRangeBytes = rangeEnd - rangeStart + 1;
                        }

                        final ResponseBody body = response.body();
                        if (body == null) {
                            throw new IOException("empty response body");
                        }

                        if (declaredRangeBytes >= 0 && body.contentLength() >= 0
                                && body.contentLength() != declaredRangeBytes) {
                            throw new UnsafeResume("206 body length " + body.contentLength()
                                    + " does not match Content-Range length "
                                    + declaredRangeBytes);
                        }

                        if (total < 0) {
                            total = totalLength(response.header("Content-Range"),
                                    body.contentLength(), written);

                            // A re-derived URL that reports a different length isn't the stream
                            // we already have bytes from. Appending would corrupt silently.
                            if (expectedTotal > 0 && total > 0 && total != expectedTotal) {
                                throw new UnsafeResume("stream changed since it was queued ("
                                        + expectedTotal + " -> " + total + " bytes)");
                            }
                        }

                        long responseBytes = 0;
                        long lastSpaceCheck = written;
                        try (InputStream in = body.byteStream()) {
                            final byte[] buffer = new byte[64 * 1024];
                            int read;
                            while ((read = in.read(buffer)) != -1) {
                                control.checkpoint();
                                if (read == 0) continue;
                                responseBytes += read;
                                if (declaredRangeBytes >= 0
                                        && responseBytes > declaredRangeBytes) {
                                    throw new UnsafeResume("server returned more bytes than declared"
                                            + " for range starting at " + requestStart);
                                }
                                // A server can ignore Range and stream an entire video as
                                // HTTP 200. Check free space during the body, not only before
                                // the first chunk, to protect the device's storage reserve.
                                if (written - lastSpaceCheck >= CHUNK_BYTES) {
                                    ensureWritableSpace(dest, CHUNK_BYTES);
                                    lastSpaceCheck = written;
                                }
                                out.write(buffer, 0, read);
                                written += read;
                                progress.onProgress(written, total);
                            }
                        }

                        // Chunked replies may omit Content-Length. Check the actual
                        // response byte count before accepting a partial chunk.
                        if (declaredRangeBytes >= 0 && responseBytes != declaredRangeBytes) {
                            throw new IOException("truncated 206 response (received "
                                    + responseBytes + " of " + declaredRangeBytes + " bytes)");
                        }
                        if (code == 200) {
                            if (responseBytes == 0) throw new IOException("empty stream body");
                            // Chunked HTTP 200 may have no Content-Length. Verify the
                            // number of bytes actually saved when a known total exists.
                            if (expectedTotal > 0 && written != expectedTotal) {
                                throw new UnsafeResume("stream length mismatch after HTTP 200 ("
                                        + written + " of " + expectedTotal + " bytes)");
                            }
                            if (total > 0 && written != total) {
                                throw new UnsafeResume("incomplete HTTP 200 body ("
                                        + written + " of " + total + " bytes)");
                            }
                            return;
                        }
                        break;
                    } catch (final Paused | Cancelled | NetworkBlocked e) {
                        throw e;
                    } catch (final UnsafeResume e) {
                        throw e;
                    } catch (final IOException e) {
                        if (isStale(e) || attempt >= CHUNK_RETRIES) {
                            throw e;
                        }
                        attempt++;
                        retryDelay(control, attempt);
                    }
                }

                // Without this, a chunk that yields nothing loops forever.
                if (written == chunkStart) {
                    throw new IOException("stalled at " + written + " bytes");
                }
            }
        }
    }

    /**
     * Strong ETag recorded alongside the partial. Without a persisted validator,
     * a same-length changed representation could be silently spliced after a
     * process restart. Legacy partials without a sidecar remain supported but
     * cannot claim cross-session identity verification.
     */
    static final class ResumeIdentity {
        private ResumeIdentity() {}

        static File sidecar(final File partial) {
            return new File(partial.getAbsolutePath() + ".etag");
        }

        static String read(final File partial) throws IOException {
            final File sidecar = sidecar(partial);
            if (!partial.isFile() || partial.length() == 0) {
                // A stale sidecar must never apply to a new zero-length transfer.
                delete(partial);
                return null;
            }
            if (!sidecar.isFile()) return null;
            if (Files.size(sidecar.toPath()) > 200) {
                throw new UnsafeResume("invalid saved stream validator");
            }
            final byte[] bytes = Files.readAllBytes(sidecar.toPath());
            final String etag = new String(bytes, StandardCharsets.UTF_8);
            if (!etag.equals(strongEtag(etag))) {
                throw new UnsafeResume("invalid saved stream validator");
            }
            return etag;
        }

        static void write(final File partial, final String etag) throws IOException {
            if (!etag.equals(strongEtag(etag))) {
                throw new IOException("unsafe stream validator");
            }
            final File sidecar = sidecar(partial);
            final File staging = new File(sidecar.getAbsolutePath() + ".new");
            try {
                Files.write(staging.toPath(), etag.getBytes(StandardCharsets.UTF_8));
                try {
                    Files.move(staging.toPath(), sidecar.toPath(),
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (final java.nio.file.AtomicMoveNotSupportedException unsupported) {
                    Files.move(staging.toPath(), sidecar.toPath(),
                            StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(staging.toPath());
            }
        }

        static void delete(final File partial) {
            sidecar(partial).delete();
            new File(sidecar(partial).getAbsolutePath() + ".new").delete();
        }
    }

    private static void ensureWritableSpace(final File dest, final long upcomingBytes)
            throws IOException {
        final File parent = dest.getParentFile();
        if (parent == null) return;
        final StatFs stat = new StatFs(parent.getAbsolutePath());
        final long available = stat.getAvailableBytes();
        final long required = Math.max(CHUNK_BYTES, upcomingBytes) + STORAGE_RESERVE_BYTES;
        if (available < required) {
            throw new IOException("not enough storage space (need about "
                    + required / (1024 * 1024) + " MB free)");
        }
    }

    static byte[] readLimited(final InputStream input, final int limit, final String description)
            throws IOException {
        final java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer, 0, Math.min(buffer.length, limit - output.size() + 1))) != -1) {
            if (count > limit - output.size()) throw new IOException(description + " is too large");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    static final class StorageShortage extends IOException {
        StorageShortage(String message) {
            super(message);
        }

        StorageShortage(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Bounded-retry exhaustion that should be user-recoverable, not destructive. */
    static boolean isRecoverableInterruption(final Exception error) {
        if (!(error instanceof IOException) || error instanceof UnsafeResume) return false;
        if (error instanceof java.net.SocketException
                || error instanceof java.io.InterruptedIOException
                || error instanceof java.io.EOFException) return true;
        final String message = error.getMessage();
        return message != null
                && (message.startsWith("HTTP 408")
                    || message.startsWith("HTTP 425")
                    || message.startsWith("HTTP 429")
                    || message.startsWith("HTTP 500")
                    || message.startsWith("HTTP 502")
                    || message.startsWith("HTTP 503")
                    || message.startsWith("HTTP 504")
                    || message.startsWith("truncated 206 response")
                    || message.startsWith("not enough storage space"));
    }

    private static boolean isTransientHttp(final int code) {
        return code == 408 || code == 425 || code == 429 || code == 500 || code == 502
                || code == 503 || code == 504;
    }

    /** Bounded server backoff: HTTP Retry-After supports seconds or an RFC 1123 date. */
    static long retryAfterMillis(final String header, final long nowMs) {
        if (header == null) return -1;
        final String value = header.trim();
        if (value.matches("[0-9]{1,10}")) {
            try {
                return Math.min(MAX_RETRY_AFTER_MS, Long.parseLong(value) * 1000L);
            } catch (final NumberFormatException ignored) {
                return -1;
            }
        }
        try {
            final long until = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant().toEpochMilli();
            return Math.min(MAX_RETRY_AFTER_MS, Math.max(0L, until - nowMs));
        } catch (final DateTimeParseException ignored) {
            return -1;
        }
    }

    private static void retryDelay(final Control control, final int attempt)
            throws IOException {
        retryDelay(control, attempt, -1);
    }

    private static void retryDelay(final Control control, final int attempt,
                                   final long retryAfterMs) throws IOException {
        final long exponentialMs = 500L * (1L << Math.min(attempt - 1, 2));
        final long delayMs = Math.max(exponentialMs, Math.max(0, retryAfterMs));
        final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delayMs);
        while (true) {
            control.checkpoint();
            final long remainingNanos = until - System.nanoTime();
            if (remainingNanos <= 0) break;
            try {
                Thread.sleep(Math.min(200L,
                        Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos))));
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("download retry interrupted");
            }
        }
    }

    /** If-Range must use a strong ETag, never a weak W/ validator. */
    static String strongEtag(final String header) {
        if (header == null || header.length() < 2 || header.length() > 200
                || header.charAt(0) != '"' || header.charAt(header.length() - 1) != '"') {
            return null;
        }
        for (int i = 0; i < header.length(); i++) {
            if (header.charAt(i) < 0x20 || header.charAt(i) == 0x7f) return null;
        }
        return header;
    }

    private static boolean isValidPartialContentRange(final String header) {
        return header != null && header.matches("(?i)bytes\\s+[0-9]+-[0-9]+/[0-9]+");
    }

    private static long unsatisfiedRangeTotal(final String contentRange) {
        // Unsatisfied ranges are reported as "bytes */52428800".
        if (contentRange == null
                || !contentRange.matches("(?i)bytes\\s+\\*/[0-9]+")) return -1;
        try {
            return Long.parseLong(contentRange.substring(contentRange.indexOf('/') + 1));
        } catch (final NumberFormatException ignored) {
            return -1;
        }
    }

    private static long contentRangeEnd(final String contentRange) {
        if (contentRange == null) return -1;
        final int dash = contentRange.indexOf('-');
        final int slash = contentRange.indexOf('/');
        if (dash < 0 || slash <= dash + 1) return -1;
        try {
            return Long.parseLong(contentRange.substring(dash + 1, slash).trim());
        } catch (final NumberFormatException ignored) {
            return -1;
        }
    }

    private static long contentRangeTotal(final String contentRange) {
        if (contentRange == null) return -1;
        final int slash = contentRange.indexOf('/');
        if (slash < 0 || slash + 1 >= contentRange.length()) return -1;
        final String value = contentRange.substring(slash + 1).trim();
        if ("*".equals(value)) return -1;
        try {
            return Long.parseLong(value);
        } catch (final NumberFormatException ignored) {
            return -1;
        }
    }

    private static long contentRangeStart(final String contentRange) {
        if (contentRange == null) return -1;
        final int space = contentRange.indexOf(' ');
        final int dash = contentRange.indexOf('-');
        if (space < 0 || dash <= space + 1) return -1;
        try {
            return Long.parseLong(contentRange.substring(space + 1, dash).trim());
        } catch (final NumberFormatException ignored) {
            return -1;
        }
    }

    /**
     * Content-Range reads "bytes 4194304-8388607/52428800" — the tail is the full length,
     * which is what's wanted, not the length of this one chunk. A plain 200 carries no
     * Content-Range, and there the body is everything from where we already are.
     */
    private static long totalLength(final String contentRange, final long bodyLength,
                                    final long alreadyWritten) {
        if (contentRange != null) {
            final int slash = contentRange.indexOf('/');
            if (slash >= 0) {
                try {
                    return Long.parseLong(contentRange.substring(slash + 1).trim());
                } catch (final NumberFormatException ignored) {
                    // Unparseable — fall through.
                }
            }
        }
        return bodyLength < 0 ? -1 : alreadyWritten + bodyLength;
    }

    /**
     * NewPipeExtractor never makes a network call itself — Downloader is abstract and you
     * supply the transport. Nothing works until this is registered via NewPipe.init.
     */
    public static final class OkHttpDownloader extends Downloader {

        @Override
        public Response execute(final Request request) throws IOException, ReCaptchaException {
            final byte[] dataToSend = request.dataToSend();

            RequestBody body = null;
            if (dataToSend != null) {
                body = RequestBody.create(dataToSend, (MediaType) null);
            }

            final okhttp3.Request.Builder builder = new okhttp3.Request.Builder()
                    .method(request.httpMethod(), body)
                    .url(request.url())
                    .addHeader("User-Agent", USER_AGENT);

            // Headers arrive as a multimap — a name can legitimately repeat, so clear then
            // re-add rather than using header() and silently dropping values.
            for (final Map.Entry<String, List<String>> pair : request.headers().entrySet()) {
                builder.removeHeader(pair.getKey());
                for (final String value : pair.getValue()) {
                    builder.addHeader(pair.getKey(), value);
                }
            }

            final okhttp3.Response response = HTTP.newCall(builder.build()).execute();

            // 429 means YouTube wants a captcha. The extractor has a dedicated exception so
            // callers can tell "rate limited" apart from "genuinely broken".
            if (response.code() == 429) {
                response.close();
                throw new ReCaptchaException("reCaptcha challenge requested", request.url());
            }

            final ResponseBody responseBody = response.body();
            final String bodyString = responseBody == null ? null : responseBody.string();

            return new Response(
                    response.code(),
                    response.message(),
                    response.headers().toMultimap(),
                    bodyString,
                    response.request().url().toString());
        }
    }
}
