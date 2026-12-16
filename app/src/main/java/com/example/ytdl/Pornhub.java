package com.example.ytdl;

import android.text.Html;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Public single-video pages. Only canonical page links belong in the queue. */
final class Pornhub {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Pattern DEFINITIONS = Pattern.compile(
            "[\"']mediaDefinitions[\"']\\s*:\\s*(?=\\[)");
    private static final Pattern HEIGHT = Pattern.compile("(?i)(?:^|[_/])(\\d{3,4})p(?:[_.\\/]|$)");
    private static final Pattern TITLE = Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");
    private static final Pattern OG = Pattern.compile(
            "(?is)<meta\\s+[^>]*property=[\"']og:title[\"'][^>]*content=([\"'])(.*?)\\1");
    private static final OkHttpClient HTTP = PublicUrls.client(false,
            host -> "www.pornhub.com".equalsIgnoreCase(host))
            .callTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build();

    static final OkHttpClient VIDEO_HTTP = PublicUrls.client(true, Pornhub::mediaHost)
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .addNetworkInterceptor(chain -> {
                Request media = chain.request().newBuilder()
                        .header("Referer", "https://www.pornhub.com/").build();
                Response response = chain.proceed(media);
                if (!"HEAD".equals(media.method()) && response.isSuccessful() && !mediaType(response.header("Content-Type"))) {
                    response.close();
                    throw new IOException("Expected a Pornhub MP4 response");
                }
                return response;
            }).build();

    static boolean mediaHost(String host) {
        return site(host) || (host != null && host.toLowerCase(Locale.ROOT).endsWith(".phncdn.com"));
    }

    static boolean mediaType(String header) {
        if (header == null) return false;
        String mime = header.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return mime.equals("video/mp4") || mime.equals("application/mp4")
                || mime.equals("application/octet-stream");
    }

    private Pornhub() {}

    static boolean site(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("pornhub.com") || h.endsWith(".pornhub.com");
    }

    static boolean owns(String input) {
        try {
            return input != null && site(URI.create(input.trim()).getHost());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static String parameter(URI uri, String name) throws IOException {
        String found = null;
        if (uri.getRawQuery() != null) {
            for (String pair : uri.getRawQuery().split("&")) {
                if (pair.equals(name) || pair.startsWith(name + "=")) {
                    if (found != null || pair.equals(name)) throw new IOException("Invalid " + name);
                    found = pair.substring(name.length() + 1);
                }
            }
        }
        return found;
    }

    static String pageUrlFor(String input) throws IOException {
        if (!owns(input)) throw new IOException("Enter a public Pornhub video link");
        URI uri = URI.create(PublicUrls.requireHttps(input.trim()));
        String path = uri.getRawPath();
        String key = parameter(uri, "viewkey");
        if (path.startsWith("/embed/") && key == null) {
            key = path.substring(7).replaceFirst("/$", "");
        } else if (!path.equals("/view_video.php")) {
            throw new IOException("Expected a single Pornhub video");
        }
        if (key == null || !key.matches("[a-zA-Z0-9]{8,32}")) {
            throw new IOException("Invalid Pornhub viewkey");
        }
        return "https://www.pornhub.com/view_video.php?viewkey=" + key;
    }

    static boolean isPornhubUrl(String input) {
        try {
            pageUrlFor(input);
            return true;
        } catch (IOException invalid) {
            return false;
        }
    }

    static final class Quality {
        final String url, label;
        final int height;
        final boolean progressive;

        Quality(String url, int height, boolean progressive) {
            this.url = url;
            this.height = height;
            this.progressive = progressive;
            label = (height > 0 ? height + "p · " : "") + (progressive ? "MP4" : "HLS");
        }

        String queueUrl(String page) {
            return page + "&nova_quality=h" + height + "&nova_format=" + format();
        }

        private String format() {
            return progressive ? "mp4" : "hls";
        }
    }

    static final class Video {
        final String pageUrl, title;
        final List<Quality> qualities;

        Video(String page, String title, List<Quality> qualities) {
            pageUrl = page;
            this.title = title;
            this.qualities = Collections.unmodifiableList(qualities);
        }

        Quality select(String input) throws IOException {
            if (!pageUrl.equals(pageUrlFor(input))) throw new IOException("Pornhub video mismatch");
            URI uri = URI.create(input.trim());
            String token = parameter(uri, "nova_quality");
            String format = parameter(uri, "nova_format");
            for (Quality q : qualities) {
                if ((token == null || token.equals("h" + q.height))
                        && (format == null || format.equals(q.format()))) return q;
            }
            throw new IOException("Selected Pornhub quality is unavailable");
        }
    }

    static Video fetch(String input) throws IOException {
        String page = pageUrlFor(input);
        Request request = new Request.Builder().url(page)
                .header("User-Agent", Net.USER_AGENT)
                .header("Accept", "text/html")
                .header("Cookie", "age_verified=1")
                .build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("Pornhub page unavailable (HTTP " + response.code() + ")");
            }
            byte[] data = Net.readLimited(response.body().byteStream(), MAX_BYTES, "Pornhub page");
            return parse(page, new String(data, StandardCharsets.UTF_8),
                    parameter(URI.create(input.trim()), "nova_format"), Pornhub::metadata, Pornhub::reachable);
        }
    }

    static Video parse(String page, String html) throws IOException {
        return parse(page, html, null, null);
    }

    interface Metadata {
        String read(String url, String page) throws IOException;
    }

    private static String metadata(String url, String page) throws IOException {
        Request request = new Request.Builder().url(url)
                .header("User-Agent", Net.USER_AGENT).header("Referer", page)
                .header("Accept", "application/json").build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null)
                throw new IOException("Pornhub quality list unavailable (HTTP " + response.code() + ")");
            return new String(Net.readLimited(response.body().byteStream(), 256 * 1024,
                    "Pornhub quality list"), StandardCharsets.UTF_8);
        }
    }

    static Video parse(String page, String html, String format, Metadata reader) throws IOException {
        return parse(page, html, format, reader, null);
    }

    interface Probe {
        boolean reachable(String url) throws IOException;
    }

    private static boolean reachable(String url) throws IOException {
        return probe(VIDEO_HTTP.newBuilder()
                .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build(), url);
    }

    static boolean probe(OkHttpClient client, String url) throws IOException {
        Request head = new Request.Builder().url(url).head()
                .header("User-Agent", Net.USER_AGENT)
                .header("Accept-Encoding", "identity").build();
        try (Response response = client.newCall(head).execute()) {
            // A server may allow GET but implement no HEAD method.
            if (response.code() == 405 || response.code() == 501) return true;
            String mime = response.header("Content-Type");
            return response.isSuccessful() && response.code() != 204
                    && (mime == null || mediaType(mime))
                    && !"0".equals(response.header("Content-Length"));
        }
    }

    static Video parse(String page, String html, String format, Metadata reader, Probe probe)
            throws IOException {
        Matcher match = DEFINITIONS.matcher(html);
        if (!match.find()) throw new IOException("No public Pornhub media definitions found");
        JSONArray entries;
        try {
            entries = new JSONArray(new JSONTokener(html.substring(match.end())));
        } catch (JSONException invalid) {
            throw new IOException("Unexpected Pornhub media metadata", invalid);
        }
        TreeMap<Integer, Quality> mp4 = new TreeMap<>(Collections.reverseOrder());
        TreeMap<Integer, Quality> hls = new TreeMap<>(Collections.reverseOrder());
        String endpoint = collect(entries, mp4, hls);
        boolean preferHls = "hls".equals(format);
        if (reader != null && endpoint != null && !preferHls) {
            try {
                TreeMap<Integer, Quality> listed = new TreeMap<>(Collections.reverseOrder());
                collect(new JSONArray(reader.read(endpoint, page)), listed, new TreeMap<>());
                mp4.putAll(listed);
            } catch (IOException | JSONException failure) {
                if (mp4.isEmpty() && (hls.isEmpty() || "mp4".equals(format)))
                    throw new IOException("Pornhub quality list unavailable", failure);
            }
        }
        // Probe only during discovery. A queued transfer must keep its original format.
        if (format == null && probe != null && !hls.isEmpty() && !mp4.isEmpty()) {
            try {
                if (!probe.reachable(mp4.firstEntry().getValue().url)) mp4.clear();
            } catch (IOException unreachable) {
                mp4.clear();
            }
        }
        List<Quality> options = new ArrayList<>((preferHls || mp4.isEmpty() ? hls : mp4).values());
        if (options.isEmpty()) throw new IOException("No public Pornhub MP4 or HLS stream found");
        Matcher og = OG.matcher(html);
        Matcher title = TITLE.matcher(html);
        String raw = og.find() ? og.group(2) : title.find() ? title.group(1) : "";
        String name = Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString()
                .replaceFirst("(?i)\\s*[-|]\\s*Pornhub.*$", "").trim();
        if (name.isEmpty()) name = "Pornhub " + page.substring(page.lastIndexOf('=') + 1);
        return new Video(page, Streams.sanitize(name), options.subList(0, Math.min(12, options.size())));
    }

    // Only follow one same-origin metadata URL from the original page, never nested lists.
    private static String collect(JSONArray entries, TreeMap<Integer, Quality> mp4,
                                  TreeMap<Integer, Quality> hls) {
        String endpoint = null;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            String url;
            try {
                String raw = entry.optString("videoUrl", "").trim();
                if (raw.startsWith("//")) raw = "https:" + raw;
                if (raw.startsWith("/video/get_media?")) raw = "https://www.pornhub.com" + raw;
                url = PublicUrls.requireHttps(raw);
            } catch (IOException invalid) {
                continue;
            }
            URI uri = URI.create(url);
            if (!mediaHost(uri.getHost())) continue;
            if (endpoint == null && "www.pornhub.com".equalsIgnoreCase(uri.getHost())
                    && "/video/get_media".equals(uri.getRawPath()) && uri.getRawQuery() != null
                    && !"hls".equalsIgnoreCase(entry.optString("format"))) {
                endpoint = url;
                continue;
            }
            String path = uri.getPath().toLowerCase(Locale.ROOT);
            boolean progressive = path.endsWith(".mp4");
            if (!progressive && !path.endsWith(".m3u8")) continue;
            String value = entry.optString("quality", "").replaceFirst("[pP]$", "");
            if (!value.matches("[0-9]{3,4}")) {
                Matcher height = HEIGHT.matcher(path);
                value = height.find() ? height.group(1) : "0";
            }
            int height = Integer.parseInt(value);
            if (height < 144 || height > 4320) height = 0;
            (progressive ? mp4 : hls).putIfAbsent(height, new Quality(url, height, progressive));
        }
        return endpoint;
    }
}
