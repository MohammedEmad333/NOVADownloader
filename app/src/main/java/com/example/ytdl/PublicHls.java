package com.example.ytdl;

import android.content.Context;
import android.os.StatFs;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Bounded public HLS VOD support for ordinary video pages and supported extractors.
 *
 * Only completed clear MPEG-TS or single-map fMP4 VOD is accepted.
 * No key URI or remote FFmpeg protocol is followed.
 * Remote bytes are fetched by OkHttp with public-address DNS validation, then
 * FFmpeg sees only the completed local playlist and local segment files.
 */
final class PublicHls {
    static final int MAX_MANIFEST_BYTES = 256 * 1024;
    private static final int MAX_SEGMENTS = 2048;
    private static final long MAX_SEGMENT_BYTES = 64L * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024;
    private static final long MAX_TOTAL_DURATION_SECONDS = 4L * 60 * 60;
    private static final long STORAGE_RESERVE_BYTES = 48L * 1024 * 1024;
    private static final int MAX_REDIRECTS = 4;

    private static final OkHttpClient HTTP = Net.NO_REDIRECT_HTTP;

    static final class Span {
        final long start, length, end;
        Span(String spec, long next) throws IOException {
            if (!spec.matches("[0-9]{1,19}(@[0-9]{1,19})?")) throw new IOException("Invalid HLS byte range");
            String[] parts = spec.split("@");
            try {
                length = Long.parseLong(parts[0]);
                start = parts.length == 2 ? Long.parseLong(parts[1]) : next;
                if (start < 0 || length < 1 || length > MAX_SEGMENT_BYTES || start > Long.MAX_VALUE - length)
                    throw new IOException("Invalid HLS byte range bounds");
                end = start + length - 1;
            } catch (NumberFormatException e) {
                throw new IOException("HLS byte range overflow");
            }
        }

        void verify(int code, String value) throws IOException {
            String prefix = "bytes " + start + "-" + end + "/";
            if (code != 206 || value == null || !value.startsWith(prefix))
                throw new IOException("HLS byte range response mismatch");
            String size = value.substring(prefix.length());
            if ("*".equals(size)) return;
            try {
                if (Long.parseLong(size) <= end) throw new IOException("Invalid HLS resource size");
            } catch (NumberFormatException e) {
                throw new IOException("Invalid HLS resource size");
            }
        }
    }

    static final class Segment {
        final String url;
        final double duration;

        final Span span;
        final boolean discontinuity;
        Segment(String url, double duration, Span span, boolean discontinuity) {
            this.span = span;
            this.discontinuity = discontinuity;
            this.url = url;
            this.duration = duration;
        }
    }

    static final class Playlist {
        final String url;
        final List<Segment> segments;
        final String fingerprint;
        final int targetDuration;

        final Segment init;
        Playlist(String url, List<Segment> segments, String fingerprint,
                 int targetDuration, Segment init) {
            this.init = init;
            this.url = url;
            this.segments = Collections.unmodifiableList(new ArrayList<>(segments));
            this.fingerprint = fingerprint;
            this.targetDuration = targetDuration;
        }
    }

    private PublicHls() {}

    static boolean isManifestUrl(String value) {
        if (value == null) return false;
        try {
            final String path = new URI(value).getPath();
            return path != null && path.toLowerCase(Locale.ROOT).endsWith(".m3u8");
        } catch (Exception ignored) {
            return false;
        }
    }

    static List<PublicVideoLinks.Video> variants(String url, String raw) throws IOException {
        final String safe = safeUrl(url);
        if (raw == null || raw.length() > MAX_MANIFEST_BYTES
                || !raw.trim().startsWith("#EXTM3U")) {
            throw new IOException("Invalid or oversized HLS manifest");
        }
        final String[] lines = raw.replace("\r", "").split("\n");
        final List<PublicVideoLinks.Video> choices = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            final String line = lines[i].trim();
            if (!line.startsWith("#EXT-X-STREAM-INF:")) continue;
            final String attrs = line.substring("#EXT-X-STREAM-INF:".length());
            // Separate external audio renditions are intentionally not merged here.
            if (attrs.matches("(?is).*\\bAUDIO\\s*=.*")) continue;
            String uri = null;
            for (int j = i + 1; j < lines.length; j++) {
                final String next = lines[j].trim();
                if (next.isEmpty()) continue;
                if (next.startsWith("#")) break;
                uri = next;
                i = j;
                break;
            }
            if (uri == null) throw new IOException("HLS variant is missing its URL");
            final String variant = resolve(safe, uri);
            final int height = resolutionHeight(attrs);
            final String label = height > 0 ? "HLS · " + height + "p"
                    : "HLS · " + bandwidthLabel(attrs);
            choices.add(new PublicVideoLinks.Video(variant, label, "m3u8",
                    "application/vnd.apple.mpegurl"));
            if (choices.size() >= 12) break;
        }
        if (!choices.isEmpty()) {
            choices.sort((a, b) -> Integer.compare(
                    resolutionHeightFromLabel(b.label), resolutionHeightFromLabel(a.label)));
            return choices;
        }
        // A media playlist is itself one selectable source, but validate its structure now.
        parseMedia(safe, raw);
        return Collections.singletonList(new PublicVideoLinks.Video(
                safe, "HLS · public VOD", "m3u8", "application/vnd.apple.mpegurl"));
    }

    static List<PublicVideoLinks.Video> variants(String url) throws IOException {
        final Manifest manifest = fetchManifest(url, false);
        return variants(manifest.url, manifest.text);
    }

    static Playlist parseMedia(String url, String raw) throws IOException {
        final String safe = safeUrl(url);
        if (raw == null || raw.length() > MAX_MANIFEST_BYTES
                || !raw.trim().startsWith("#EXTM3U")) {
            throw new IOException("Invalid or oversized HLS media playlist");
        }
        if (!raw.contains("#EXT-X-ENDLIST")) {
            throw new IOException("Live HLS playlists are not supported");
        }

        final List<Segment> segments = new ArrayList<>();
        final String[] lines = raw.replace("\r", "").split("\n");
        double pendingDuration = -1;
        double totalDuration = 0;
        Segment init = null;
        String range = null;
        boolean boundary = false;
        boolean ended = false;
        for (String original : lines) {
            final String line = original.trim();
            if (line.isEmpty()) continue;
            if (line.equals("#EXT-X-KEY:METHOD=NONE")) continue;
            if (line.startsWith("#EXT-X-KEY") || line.startsWith("#EXT-X-SESSION-KEY"))
                throw new IOException("Encrypted HLS is not supported");
            if (line.startsWith("#EXT-X-MAP:")) {
                if (init != null || !segments.isEmpty()) throw new IOException("Changing HLS initialization maps are unsupported");
                java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                        "#EXT-X-MAP:URI=\"([^\"]+)\"(?:,BYTERANGE=\"([0-9@]+)\")?").matcher(line);
                if (!m.matches()) throw new IOException("Unsupported HLS initialization map");
                init = new Segment(resolve(safe, m.group(1)), 0,
                        m.group(2) == null ? null : new Span(m.group(2), 0), false);
                continue;
            }
            if (line.startsWith("#EXT-X-BYTERANGE:")) {
                if (range != null) throw new IOException("Duplicate HLS byte range");
                range = line.substring("#EXT-X-BYTERANGE:".length());
                continue;
            }
            if (line.equals("#EXT-X-DISCONTINUITY")) {
                boundary = true;
                continue;
            }
            if (line.startsWith("#EXT-X-I-FRAMES-ONLY") || line.startsWith("#EXT-X-PART")
                    || line.startsWith("#EXT-X-GAP"))
                throw new IOException("Partial, gapped or I-frame-only HLS is unsupported");
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                throw new IOException("Expected an HLS media playlist, received a master");
            }
            if (line.startsWith("#EXT-X-ENDLIST")) {
                ended = true;
                continue;
            }
            if (ended && !line.startsWith("#")) {
                throw new IOException("HLS content appears after ENDLIST");
            }
            if (line.startsWith("#EXTINF:")) {
                if (pendingDuration > 0) throw new IOException("Duplicate HLS segment duration");
                final String duration = line.substring("#EXTINF:".length()).split(",", 2)[0];
                try {
                    pendingDuration = Double.parseDouble(duration);
                } catch (NumberFormatException invalid) {
                    throw new IOException("Invalid HLS segment duration");
                }
                if (!Double.isFinite(pendingDuration) || pendingDuration <= 0
                        || pendingDuration > 120) {
                    throw new IOException("HLS segment duration is outside the supported range");
                }
            } else if (line.startsWith("#")) {
                continue;
            } else {
                if (pendingDuration <= 0) {
                    throw new IOException("HLS segment has no duration");
                }
                final String segment = resolve(safe, line);
                if (isManifestUrl(segment)) {
                    throw new IOException("Nested HLS manifest found in media playlist");
                }
                Segment previous = segments.isEmpty() ? null : segments.get(segments.size() - 1);
                long next = previous != null && previous.span != null && previous.url.equals(segment)
                        ? previous.span.end + 1 : -1;
                segments.add(new Segment(segment, pendingDuration,
                        range == null ? null : new Span(range, next), boundary));
                range = null;
                boundary = false;
                totalDuration += pendingDuration;
                pendingDuration = -1;
                if (segments.size() > MAX_SEGMENTS
                        || totalDuration > MAX_TOTAL_DURATION_SECONDS) {
                    throw new IOException("HLS playlist exceeds the supported duration or segment limit");
                }
            }
        }
        if (!ended || range != null || pendingDuration > 0 || segments.isEmpty()) {
            throw new IOException("Incomplete HLS VOD playlist");
        }
        final int target = Math.max(1, (int) Math.ceil(
                segments.stream().mapToDouble(x -> x.duration).max().orElse(1)));
        return new Playlist(safe, segments, sha256(safe + "\n" + raw), target, init);
    }

    static File download(Context context, long id, String manifestUrl,
                         Net.Progress progress, Net.Control control) throws IOException {
        return downloadChecked(context, id, manifestUrl,
                (bytes, network, complete, count) -> progress.onProgress(bytes, -1), control, false);
    }

    private static final class ProgressLedger {
        final long[] current;
        final TransferProgress progress;
        long total, received;
        int complete;

        ProgressLedger(int count, long init, TransferProgress progress) {
            current = new long[count];
            total = received = init;
            this.progress = progress;
        }

        synchronized void record(int i, long bytes, boolean cached, boolean finished) throws IOException {
            long delta = bytes - current[i];
            if (bytes > MAX_SEGMENT_BYTES || total + delta > MAX_TOTAL_BYTES)
                throw new IOException("HLS video exceeds size limit");
            current[i] = bytes;
            total += delta;
            if (!cached && delta > 0) received += delta;
            if (finished) complete++;
            progress.report(total, received, complete, current.length);
        }
    }

    interface SegmentProgress { void accept(long bytes) throws IOException; }

    interface TransferProgress {
        void report(long bytes, long network, int complete, int count);
    }

    static File downloadChecked(Context context, long id, String manifestUrl, TransferProgress progress,
                                Net.Control control, boolean viewkeySource) throws IOException {
        control.checkpoint();
        Manifest remote = retryFetch(control, () -> fetchManifest(manifestUrl, viewkeySource));
        final List<PublicVideoLinks.Video> master = variantsOnly(remote.url, remote.text);
        if (!master.isEmpty()) {
            // If an extractor supplied a master manifest directly, choose its highest
            // non-external-audio rendition. Page previews expose individual variants.
            remote = retryFetch(control, () -> fetchManifest(master.get(0).url, viewkeySource));
        }
        final Playlist playlist = parseMedia(remote.url, remote.text);
        final File dir = directory(context, id);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create public HLS cache");
        }
        final File fingerprint = new File(dir, "fingerprint");
        final String old = fingerprint.isFile()
                ? new String(Files.readAllBytes(fingerprint.toPath()), StandardCharsets.US_ASCII)
                : "";
        if (!playlist.fingerprint.equals(old)) {
            clearFiles(dir);
            Files.write(fingerprint.toPath(),
                    playlist.fingerprint.getBytes(StandardCharsets.US_ASCII));
        }

        long total = 0;
        final int count = playlist.segments.size();
        progress.report(0, 0, 0, count);
        final StringBuilder local = new StringBuilder("#EXTM3U\n")
                .append(playlist.init == null ? "#EXT-X-VERSION:3\n" : "#EXT-X-VERSION:7\n")
                .append("#EXT-X-PLAYLIST-TYPE:VOD\n")
                .append("#EXT-X-TARGETDURATION:").append(playlist.targetDuration).append('\n')
                .append("#EXT-X-MEDIA-SEQUENCE:0\n");
        if (playlist.init != null) {
            File init = new File(dir, "init.mp4");
            downloadSegment(playlist.init, init, control, MAX_TOTAL_BYTES, viewkeySource,
                    bytes -> progress.report(bytes, bytes, 0, count));
            total = init.length();
            local.append("#EXT-X-MAP:URI=\"init.mp4\"\n");
        }
        final ProgressLedger ledger = new ProgressLedger(count, total, progress);
        final String pattern = playlist.init == null ? "%04d.ts" : "%04d.m4s";
        SegmentPool.run(count, i -> {
            control.checkpoint();
            Segment item = playlist.segments.get(i);
            File segment = new File(dir, String.format(Locale.US, pattern, i));
            boolean cached = segment.isFile() && segment.length() > 0
                    && (item.span == null || segment.length() == item.span.length);
            if (!cached) {
                downloadSegment(item, segment, control, MAX_SEGMENT_BYTES, viewkeySource,
                        bytes -> ledger.record(i, bytes, false, false));
            }
            ledger.record(i, segment.length(), cached, true);
        });
        control.checkpoint();
        for (int i = 0; i < count; i++) {
            Segment item = playlist.segments.get(i);
            File segment = new File(dir, String.format(Locale.US, pattern, i));
            if (item.discontinuity) local.append("#EXT-X-DISCONTINUITY\n");
            local.append("#EXTINF:")
                    .append(String.format(Locale.US, "%.3f", item.duration))
                    .append(",\n").append(segment.getName()).append('\n');
        }
        local.append("#EXT-X-ENDLIST\n");
        final File manifest = new File(dir, "local.m3u8");
        Files.write(manifest.toPath(), local.toString().getBytes(StandardCharsets.UTF_8));
        return manifest;
    }

    // Only a fully generated local playlist may bypass network resolution.
    static String checkpoint(File manifest) throws IOException {
        if (!manifest.isFile() || manifest.length() > MAX_MANIFEST_BYTES) return null;
        String text = new String(Files.readAllBytes(manifest.toPath()), StandardCharsets.UTF_8);
        if (!text.startsWith("#EXTM3U\n") || !text.endsWith("#EXT-X-ENDLIST\n")) return null;
        StringBuilder identity = new StringBuilder(text);
        int count = 0;
        boolean mapped = false;
        for (String line : text.split("\n")) {
            if (line.startsWith("#EXT-X-MAP:")) {
                if (mapped || count != 0 || !line.equals("#EXT-X-MAP:URI=\"init.mp4\"")) return null;
                mapped = true;
                line = "init.mp4";
            } else if (line.startsWith("#")) {
                continue;
            } else {
                if (++count > MAX_SEGMENTS || !line.equals(String.format(Locale.US,
                        mapped ? "%04d.m4s" : "%04d.ts", count - 1))) return null;
            }
            File part = new File(manifest.getParentFile(), line);
            if (!part.isFile() || part.length() <= 0 || part.length() > MAX_SEGMENT_BYTES) return null;
            identity.append('\n').append(part.length());
        }
        return count == 0 ? null : sha256(identity.toString());
    }

    static boolean ready(Context context, long id, String expected) {
        if (expected == null) return false;
        try {
            return expected.equals(checkpoint(new File(directory(context, id), "local.m3u8")));
        } catch (IOException unavailable) {
            return false;
        }
    }

    static File outputFile(Context context, long id) {
        return new File(context.getCacheDir(), "public-hls-" + id + ".mp4");
    }

    static File remux(Context context, long id, File manifest,
                      Net.Control control) throws IOException {
        control.checkpoint();
        final File output = outputFile(context, id);
        long cachedBytes = 0;
        final File dir = directory(context, id);
        final File[] segments = dir.listFiles();
        if (segments != null) {
            for (File segment : segments) {
                if (segment.isFile() && segment.getName().matches("[0-9]+[.](ts|m4s)|init[.]mp4")) {
                    cachedBytes += segment.length();
                }
            }
        }
        ensureSpace(output, cachedBytes);
        if (output.exists() && !output.delete()) {
            throw new IOException("Cannot replace previous HLS output");
        }
        // Work only from the generated local playlist. A continuous TS stream
        // can be fed to the MPEG-TS demuxer without reopening an HLS playlist.
        File joined = new File(dir, "joined.tmp");
        try {
            String list = new String(Files.readAllBytes(manifest.toPath()), StandardCharsets.UTF_8);
            boolean continuous = !list.contains("#EXT-X-MAP") && !list.contains("#EXT-X-DISCONTINUITY");
            String input = "-allowed_extensions ALL -i " + quote(manifest.getAbsolutePath());
            if (continuous && dir.getUsableSpace() > 2 * cachedBytes + STORAGE_RESERVE_BYTES) {
                if (checkpoint(manifest) == null) throw new IOException("Incomplete HLS cache");
                try (FileOutputStream stream = new FileOutputStream(joined)) {
                    for (String line : list.split("\\n")) {
                        if (line.startsWith("#")) continue;
                        if (!line.matches("[0-9]{4}[.]ts")) throw new IOException("Invalid local segment");
                        Files.copy(new File(dir, line).toPath(), stream);
                    }
                }
                input = "-f mpegts -i " + quote(joined.getAbsolutePath());
            }
            String command = "-y -nostdin -nostats -loglevel error -protocol_whitelist file "
                    + input + " -map 0:v:0 -map 0:a:0? -c copy -movflags +faststart "
                    + quote(output.getAbsolutePath());
            FFmpegSession session = FFmpegKit.execute(command);
            control.checkpoint();
            if (!ReturnCode.isSuccess(session.getReturnCode())
                    || !output.isFile() || output.length() == 0) {
                output.delete();
                String detail = (context.getApplicationInfo().flags
                        & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                        ? session.getAllLogsAsString() : "";
                throw new IOException("Could not remux public HLS video " + detail);
            }
        } finally {
            joined.delete();
        }
        return output;
    }

    static File directory(Context context, long id) {
        return new File(context.getCacheDir(), "public-hls-" + id);
    }

    static void removeDirectory(Context context, long id) {
        final File dir = directory(context, id);
        final File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile()) file.delete();
            }
        }
        dir.delete();
        outputFile(context, id).delete();
    }

    private static List<PublicVideoLinks.Video> variantsOnly(String url, String raw)
            throws IOException {
        final String[] lines = raw.replace("\r", "").split("\n");
        final List<PublicVideoLinks.Video> out = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            final String line = lines[i].trim();
            if (!line.startsWith("#EXT-X-STREAM-INF:")) continue;
            final String attrs = line.substring("#EXT-X-STREAM-INF:".length());
            if (attrs.matches("(?is).*\\bAUDIO\\s*=.*")) continue;
            String uri = null;
            for (int j = i + 1; j < lines.length; j++) {
                final String next = lines[j].trim();
                if (next.isEmpty()) continue;
                if (next.startsWith("#")) break;
                uri = next;
                i = j;
                break;
            }
            if (uri == null) throw new IOException("HLS variant is missing its URL");
            final String target = resolve(url, uri);
            out.add(new PublicVideoLinks.Video(target,
                    "HLS · " + (resolutionHeight(attrs) > 0
                            ? resolutionHeight(attrs) + "p" : bandwidthLabel(attrs)),
                    "m3u8", "application/vnd.apple.mpegurl"));
            if (out.size() >= 12) break;
        }
        out.sort((a, b) -> Integer.compare(
                resolutionHeightFromLabel(b.label), resolutionHeightFromLabel(a.label)));
        return out;
    }

    private static final class Manifest {
        final String url;
        final String text;

        Manifest(String url, String text) {
            this.url = url;
            this.text = text;
        }
    }

    private static Manifest fetchManifest(String url, boolean viewkeySource) throws IOException {
        final Response response = execute(url, viewkeySource, null);
        try (Response close = response) {
            if (Net.isTransientHttp(close.code()))
                throw new TemporaryFailure(close.code(), close.header("Retry-After"));
            if (!close.isSuccessful() || close.body() == null) {
                throw new IOException("HLS manifest HTTP " + close.code());
            }
            if (close.body().contentLength() > MAX_MANIFEST_BYTES) {
                throw new IOException("HLS manifest is too large");
            }
            final byte[] bytes = Net.readLimited(close.body().byteStream(), MAX_MANIFEST_BYTES, "HLS manifest");
            return new Manifest(close.request().url().toString(),
                    new String(bytes, StandardCharsets.UTF_8));
        }
    }

    interface Fetch<T> {
        T run() throws IOException;
    }

    static final class TemporaryFailure extends IOException {
        final long delay;

        TemporaryFailure(int code, String retryAfter) {
            super("HLS HTTP " + code);
            delay = Net.retryAfterMillis(retryAfter, System.currentTimeMillis());
        }
    }

    static <T> T retryFetch(Net.Control control, Fetch<T> request) throws IOException {
        for (int attempt = 1; ; attempt++) {
            control.checkpoint();
            try {
                return request.run();
            } catch (TemporaryFailure | java.net.SocketTimeoutException |
                     java.net.SocketException | java.io.EOFException failure) {
                if (attempt >= 3 || Thread.currentThread().isInterrupted()) throw failure;
                Net.retryDelay(control, attempt,
                        failure instanceof TemporaryFailure ? ((TemporaryFailure) failure).delay : -1);
            }
        }
    }

    private static void downloadSegment(Segment item, File target,
                                        Net.Control control, long remainingBytes, boolean viewkeySource,
                                        SegmentProgress progress) throws IOException {
        retryFetch(control, () -> {
            progress.accept(0);
            downloadOnce(item, target, control, remainingBytes, viewkeySource, progress);
            return null;
        });
    }

    private static void downloadOnce(Segment item, File target, Net.Control control,
                                     long remainingBytes, boolean viewkeySource,
                                     SegmentProgress progress) throws IOException {
        final long limit = Math.min(remainingBytes, item.span == null ? MAX_SEGMENT_BYTES : item.span.length);
        final File part = new File(target.getParentFile(), target.getName() + ".tmp");
        if (part.exists() && !part.delete()) {
            throw new IOException("Cannot reset incomplete HLS segment");
        }
        try (Response response = execute(item.url, viewkeySource, item.span)) {
            if (Net.isTransientHttp(response.code()))
                throw new TemporaryFailure(response.code(), response.header("Retry-After"));
            if (item.span != null) item.span.verify(response.code(), response.header("Content-Range"));
            else if (response.code() == 206) throw new IOException("Unexpected partial HLS segment");
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HLS segment HTTP " + response.code());
            }
            if (response.body().contentLength() > limit) {
                throw new IOException("HLS segment is too large");
            }
            final String encoding = response.header("Content-Encoding");
            if (encoding != null && !"identity".equalsIgnoreCase(encoding.trim())) {
                throw new IOException("Compressed HLS segment is not supported");
            }
            long written = 0;
            final byte[] buffer = new byte[64 * 1024];
            try (InputStream in = response.body().byteStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    control.checkpoint();
                    written += count;
                    if (written > limit) {
                        throw new IOException("HLS segment exceeds size limit");
                    }
                    ensureSpace(part, count);
                    progress.accept(written);
                    out.write(buffer, 0, count);
                }
            }
            if (item.span != null && written != item.span.length) throw new IOException("Incomplete HLS byte range");
            if (written == 0) throw new IOException("Empty HLS segment");
            if (target.exists() && !target.delete()) {
                throw new IOException("Cannot replace HLS segment");
            }
            if (!part.renameTo(target)) throw new IOException("Cannot finalize HLS segment");
        } finally {
            part.delete();
        }
    }

    static Request mediaRequest(String url, boolean viewkeySource) throws IOException {
        Request.Builder request = new Request.Builder().url(safeUrl(url))
                .header("User-Agent", Net.USER_AGENT)
                .header("Accept-Encoding", "identity");
        if (viewkeySource) {
            // Recheck each destination, including redirects and playlist-supplied links.
            if (!Pornhub.mediaHost(request.build().url().host()))
                throw new IOException("Unexpected HLS media host");
            request.header("Origin", "https://www.pornhub.com")
                    .header("Referer", "https://www.pornhub.com/");
        }
        return request.build();
    }

    private static Response execute(String url, boolean viewkeySource, Span span) throws IOException {
        String current = safeUrl(url);
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            Request request = mediaRequest(current, viewkeySource);
            if (span != null) request = request.newBuilder().header("Range", "bytes=" + span.start + "-" + span.end).build();
            final Response response = HTTP.newCall(request).execute();
            final int code = response.code();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                final String location = response.header("Location");
                response.close();
                if (location == null) throw new IOException("HLS redirect has no location");
                current = resolve(current, location);
            } else {
                return response;
            }
        }
        throw new IOException("Too many HLS redirects");
    }

    private static String resolve(String base, String relative) throws IOException {
        try {
            final URI resolved = new URI(base).resolve(relative.trim());
            return safeUrl(resolved.toString());
        } catch (Exception invalid) {
            if (invalid instanceof IOException) throw (IOException) invalid;
            throw new IOException("Invalid HLS resource URL", invalid);
        }
    }

    private static String safeUrl(String input) throws IOException {
        return PublicUrls.requireHttps(input);
    }

    private static void ensureSpace(File file, long incoming) throws IOException {
        final long available = new StatFs(file.getParentFile().getAbsolutePath())
                .getAvailableBytes();
        if (available < incoming + STORAGE_RESERVE_BYTES) {
            throw new Net.StorageShortage("Not enough storage for HLS video");
        }
    }

    private static void clearFiles(File dir) throws IOException {
        final File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isFile() && !file.delete()) {
                throw new IOException("Cannot clear stale HLS cache");
            }
        }
    }

    private static int resolutionHeight(String attrs) {
        final java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)RESOLUTION=\\d+x(\\d+)").matcher(attrs);
        if (!m.find()) return 0;
        try { return Integer.parseInt(m.group(1)); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private static int resolutionHeightFromLabel(String label) {
        final java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+)p").matcher(label);
        if (!m.find()) return 0;
        try { return Integer.parseInt(m.group(1)); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private static String bandwidthLabel(String attrs) {
        final java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)BANDWIDTH=(\\d+)").matcher(attrs);
        if (!m.find()) return "quality unknown";
        try { return Math.max(1, Integer.parseInt(m.group(1)) / 1000) + " kbps"; }
        catch (NumberFormatException ignored) { return "quality unknown"; }
    }

    private static String sha256(String value) throws IOException {
        try {
            final byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            final StringBuilder out = new StringBuilder();
            for (byte b : digest) out.append(String.format(Locale.US, "%02x", b & 255));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IOException("SHA-256 is unavailable", impossible);
        }
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

}
