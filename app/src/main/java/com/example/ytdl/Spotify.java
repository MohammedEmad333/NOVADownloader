package com.example.ytdl;

import org.json.JSONObject;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import java.util.concurrent.TimeUnit;

/** Resolves public Spotify metadata to matching YouTube sources. */
public final class Spotify {
    private static final int COLLECTION_CAP = 100;
    private static final Pattern HTML_TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern OG_TITLE = Pattern.compile("(?is)<meta[^>]+property=[\\\"']og:title[\\\"'][^>]+content=[\\\"'](.*?)[\\\"'][^>]*>");
    private static final Pattern OG_TITLE_REVERSED = Pattern.compile("(?is)<meta[^>]+content=[\\\"'](.*?)[\\\"'][^>]+property=[\\\"']og:title[\\\"'][^>]*>");
    private static final Pattern OG_DESCRIPTION = Pattern.compile("(?is)<meta[^>]+property=[\\\"']og:description[\\\"'][^>]+content=[\\\"'](.*?)[\\\"'][^>]*>");
    private static final Pattern OG_DESCRIPTION_REVERSED = Pattern.compile("(?is)<meta[^>]+content=[\\\"'](.*?)[\\\"'][^>]+property=[\\\"']og:description[\\\"'][^>]*>");
    private static final Pattern OG_IMAGE = Pattern.compile("(?is)<meta[^>]+property=[\\\"\']og:image[\\\"\'][^>]+content=[\\\"\'](.*?)[\\\"\'][^>]*>");
    private static final Pattern OG_IMAGE_REVERSED = Pattern.compile("(?is)<meta[^>]+content=[\\\"\'](.*?)[\\\"\'][^>]+property=[\\\"\']og:image[\\\"\'][^>]*>");
    private static final Pattern TRACK_URI_THEN_NAME = Pattern.compile("(?is)spotify:track:([A-Za-z0-9]+).{0,500}?\\\"name\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"");
    private static final Pattern NAME_THEN_TRACK_URI = Pattern.compile("(?is)\\\"name\\\"\\s*:\\s*\\\"([^\\\"]+)\\\".{0,500}?spotify:track:([A-Za-z0-9]+)");
    private static final Pattern TRACK_LINK = Pattern.compile("(?is)https://open\\.spotify\\.com/track/([A-Za-z0-9]+)");

    private static final int MAX_HTML_BYTES = 2 * 1024 * 1024;
    private static final int MAX_JSON_BYTES = 64 * 1024;
    private static final Pattern MEDIA_PATH =
            Pattern.compile("/(?:intl-[a-zA-Z-]+/)?(?:embed/)?(track|album|playlist)/([A-Za-z0-9]{1,64})/?");
    private static final OkHttpClient HTTP = Net.NO_REDIRECT_HTTP.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS).build();

    private Spotify() {}

    public static boolean isSpotifyUrl(final String value) {
        if (value == null) return false;
        try {
            return shareUrl(value) != null;
        } catch (IOException invalid) {
            return false;
        }
    }

    private static HttpUrl shareUrl(String value) throws IOException {
        final HttpUrl url = HttpUrl.get(PublicUrls.requireHttps(PublicUrls.upgradeKnownShare(value)));
        if ("spotify.link".equals(url.host()) && url.encodedPath().matches("/[A-Za-z0-9]+/?")) {
            return url;
        }
        if ("open.spotify.com".equals(url.host()) && MEDIA_PATH.matcher(url.encodedPath()).matches()) {
            return url;
        }
        return null;
    }

    interface MatcherSource {
        Match match(String title, String artist, String coverUrl) throws Exception;
    }

    static final class Result {
        final List<Match> matches;
        final int metadataCount;
        final int unmatched;
        final int missingMetadata;
        final boolean collection;

        Result(List<Match> matches, int metadataCount, int missingMetadata, boolean collection) {
            this.matches = matches;
            this.metadataCount = metadataCount;
            this.unmatched = metadataCount - matches.size();
            this.missingMetadata = missingMetadata;
            this.collection = collection;
        }
    }

    public static Match resolve(final String inputUrl) throws Exception {
        return resolveWithSummary(inputUrl).matches.get(0);
    }

    public static List<Match> resolveAll(final String inputUrl) throws Exception {
        return resolveWithSummary(inputUrl).matches;
    }

    static Result resolveWithSummary(String inputUrl) throws Exception {
        return resolveWithSummary(inputUrl, HTTP, Spotify::match);
    }

    static Result resolveWithSummary(String inputUrl, Call.Factory calls, MatcherSource matcher)
            throws Exception {
        final HttpUrl initial = shareUrl(inputUrl);
        if (initial == null) throw new IOException("Supported Spotify links: track, album and playlist.");
        final Page page = fetchPage(initial, calls);
        final Matcher path = MEDIA_PATH.matcher(page.finalUrl.encodedPath());
        if (!"open.spotify.com".equals(page.finalUrl.host()) || !path.matches()) {
            throw new IOException("Spotify short link did not resolve to public metadata.");
        }
        if ("track".equals(path.group(1))) {
            return new Result(List.of(resolveTrackPage(page, calls, matcher)), 1, 0, false);
        }

        final Set<String> seen = new HashSet<>();
        final List<Track> tracks = extractCollection(path.group(1), path.group(2), page.html, calls, seen);
        if (tracks.isEmpty()) {
            throw new IOException("Spotify exposed no usable track metadata ("
                    + seen.size() + " identified tracks).");
        }
        final List<Match> matches = new ArrayList<>();
        for (final Track track : tracks) {
            try {
                final Track metadata = enrichTrack(track, calls);
                matches.add(matcher.match(metadata.title, metadata.artist, metadata.coverUrl));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (IOException | org.schabi.newpipe.extractor.exceptions.ExtractionException unavailable) {
                // Count an unavailable match while keeping the other public tracks.
            }
        }
        if (matches.isEmpty()) throw new IOException("No matching YouTube sources for "
                + tracks.size() + " extracted Spotify tracks.");
        return new Result(matches, tracks.size(), seen.size() - tracks.size(), true);
    }

    private static Match resolveTrackPage(Page page, Call.Factory calls, MatcherSource matcher)
            throws Exception {
        String title = meta(page.html, OG_TITLE, OG_TITLE_REVERSED);
        if (title.isEmpty()) {
            final Matcher titleMatcher = HTML_TITLE.matcher(page.html);
            if (titleMatcher.find()) title = decode(titleMatcher.group(1));
        }
        if (title.isEmpty()) title = oEmbedTitle(page.finalUrl, calls);
        title = cleanTitle(title);
        if (title.isEmpty()) throw new IOException("Spotify did not expose the track title.");
        final String description = cleanDescription(meta(page.html, OG_DESCRIPTION, OG_DESCRIPTION_REVERSED));
        return matcher.match(title, artistFromDescription(title, description),
                meta(page.html, OG_IMAGE, OG_IMAGE_REVERSED));
    }

    private static Match match(final String title, final String artist, final String coverUrl) throws Exception {
        final String query = (artist.isEmpty() ? title : title + " " + artist) + " official audio";
        final SearchExtractor extractor = ServiceList.YouTube.getSearchExtractor(query);
        extractor.fetchPage();
        final SearchInfo results = SearchInfo.getInfo(extractor);

        StreamInfoItem best = null;
        int bestScore = Integer.MIN_VALUE;
        for (final InfoItem item : results.getRelatedItems()) {
            if (!(item instanceof StreamInfoItem)) continue;
            final StreamInfoItem stream = (StreamInfoItem) item;
            final int score = score(title, artist, stream.getName());
            if (score > bestScore) {
                bestScore = score;
                best = stream;
            }
        }
        if (best == null) throw new IOException("No matching YouTube result for “" + title + "”.");
        return new Match(title, artist, coverUrl, query, best.getUrl(), best.getName());
    }

    private static int score(final String title, final String artist, final String candidate) {
        final Set<String> wanted = tokens(title + " " + artist);
        final Set<String> got = tokens(candidate);
        int score = 0;
        for (final String token : wanted) if (got.contains(token)) score += token.length() >= 5 ? 4 : 2;
        final String lower = candidate.toLowerCase(Locale.US);
        if (lower.contains("official audio") || lower.contains("topic")) score += 8;
        if (lower.contains("official video")) score += 3;
        for (final String noisy : new String[]{"cover", "karaoke", "nightcore", "sped up", "slowed", "live", "remix"}) {
            if (lower.contains(noisy) && !title.toLowerCase(Locale.US).contains(noisy)) score -= 10;
        }
        return score;
    }

    private static Set<String> tokens(final String raw) {
        final Set<String> out = new HashSet<>();
        for (final String token : raw.toLowerCase(Locale.US).replaceAll("[^\\p{L}\\p{N}]+", " ").split("\\s+")) {
            if (token.length() > 1) out.add(token);
        }
        return out;
    }

    private static List<Track> extractCollection(String type, String id, String html,
                                                 Call.Factory calls, Set<String> seen)
            throws IOException {
        final List<Track> tracks = new ArrayList<>();
        collect(tracks, seen, html, TRACK_URI_THEN_NAME, false);
        collect(tracks, seen, html, NAME_THEN_TRACK_URI, true);
        if (tracks.size() < COLLECTION_CAP) {
            try {
                final String embed = fetchPage(HttpUrl.get("https://open.spotify.com/embed/"
                        + type + "/" + id), calls).html;
                collect(tracks, seen, embed, TRACK_URI_THEN_NAME, false);
                collect(tracks, seen, embed, NAME_THEN_TRACK_URI, true);
                html += "\n" + embed;
            } catch (IOException unavailable) {
                if (tracks.isEmpty() && !TRACK_LINK.matcher(html).find()) throw unavailable;
            }
        }
        final Matcher links = TRACK_LINK.matcher(html);
        while (links.find() && seen.size() < COLLECTION_CAP) {
            final String trackId = links.group(1);
            if (!seen.add(trackId)) continue;
            try {
                final Page page = fetchPage(HttpUrl.get("https://open.spotify.com/track/" + trackId), calls);
                final Track track = trackMetadata(trackId, page.html, "");
                if (!track.title.isEmpty()) tracks.add(track);
            } catch (IOException unavailable) {
                // Keep the track ID in seen so missing metadata can be reported.
            }
        }
        return tracks;
    }

    private static void collect(final List<Track> out, final Set<String> seen, final String html,
                                final Pattern pattern, final boolean nameFirst) {
        final Matcher matcher = pattern.matcher(html);
        while (matcher.find() && out.size() < COLLECTION_CAP) {
            final String id = nameFirst ? matcher.group(2) : matcher.group(1);
            final String name = decode(nameFirst ? matcher.group(1) : matcher.group(2));
            final String title = cleanTitle(name);
            if (!title.isEmpty() && seen.add(id)) out.add(new Track(id, title, "", ""));
        }
    }

    private static Track enrichTrack(final Track track, Call.Factory calls) {
        if (!track.artist.isEmpty() && !track.coverUrl.isEmpty()) return track;
        try {
            final Page page = fetchPage(HttpUrl.get("https://open.spotify.com/track/" + track.id), calls);
            return trackMetadata(track.id, page.html, track.title);
        } catch (final IOException unavailable) {
            return track;
        }
    }

    private static Track trackMetadata(final String id, final String html, final String fallbackTitle) {
        String title = cleanTitle(meta(html, OG_TITLE, OG_TITLE_REVERSED));
        if (title.isEmpty()) title = fallbackTitle;
        final String description = cleanDescription(meta(html, OG_DESCRIPTION, OG_DESCRIPTION_REVERSED));
        final String artist = artistFromDescription(title, description);
        final String coverUrl = meta(html, OG_IMAGE, OG_IMAGE_REVERSED);
        return new Track(id, title, artist, coverUrl);
    }

    private static Page fetchPage(HttpUrl url, Call.Factory calls) throws IOException {
        return fetch(url, calls, MAX_HTML_BYTES, false);
    }

    private static Page fetch(HttpUrl url, Call.Factory calls, int limit, boolean json) throws IOException {
        for (int redirects = 0; redirects <= 4; redirects++) {
            final Request request = new Request.Builder().url(url)
                    .header("User-Agent", Net.USER_AGENT).build();
            try (Response response = calls.newCall(request).execute()) {
                if (PublicUrls.isRedirect(response.code())) {
                    final HttpUrl target = PublicUrls.redirectTarget(url, response.header("Location"));
                    if (json ? !target.host().equals("open.spotify.com")
                            || !target.encodedPath().equals("/oembed")
                            : shareUrl(target.toString()) == null) {
                        throw new IOException("Unexpected Spotify redirect destination");
                    }
                    url = target;
                    continue;
                }
                if (!response.isSuccessful()) throw new IOException("Spotify returned HTTP " + response.code());
                if (response.body() == null) throw new IOException("Spotify returned an empty response");
                if (response.body().contentLength() > limit) throw new IOException("Spotify response is too large");
                final byte[] body = Net.readLimited(response.body().byteStream(), limit, "Spotify response");
                if (body.length == 0) throw new IOException("Spotify returned an empty response");
                return new Page(url, new String(body, StandardCharsets.UTF_8));
            }
        }
        throw new IOException("Too many Spotify redirects");
    }

    private static String oEmbedTitle(HttpUrl spotifyUrl, Call.Factory calls) throws IOException {
        final HttpUrl url = HttpUrl.get("https://open.spotify.com/oembed").newBuilder()
                .addQueryParameter("url", spotifyUrl.toString()).build();
        try {
            return decode(new JSONObject(fetch(url, calls, MAX_JSON_BYTES, true).html).optString("title", ""));
        } catch (org.json.JSONException invalid) {
            throw new IOException("Spotify returned invalid metadata JSON", invalid);
        }
    }

    private static String artistFromDescription(final String title, final String description) {
        String extra = description.replace("Listen to " + title + " on Spotify.", "")
                .replace("Listen to " + title + " on Spotify", "").trim();
        final int dot = extra.indexOf('·');
        if (dot > 0) extra = extra.substring(0, dot).trim();
        if (extra.length() > 100) extra = extra.substring(0, 100).trim();
        return extra;
    }

    private static String meta(final String html, final Pattern normal, final Pattern reversed) {
        Matcher matcher = normal.matcher(html);
        if (matcher.find()) return decode(matcher.group(1));
        matcher = reversed.matcher(html);
        return matcher.find() ? decode(matcher.group(1)) : "";
    }

    private static String cleanTitle(final String raw) {
        String value = decode(raw).trim();
        value = value.replaceAll("(?i)\\s*[|–-]\\s*Spotify\\s*$", "").trim();
        value = value.replaceAll("(?i)\\s*-\\s*song and lyrics by\\s+", " ").trim();
        return value;
    }

    private static String cleanDescription(final String raw) {
        return decode(raw).replaceAll("\\s+", " ").trim();
    }

    private static String decode(final String raw) {
        if (raw == null) return "";
        return raw.replace("\\u0026", "&").replace("\\u003d", "=")
                .replace("\\\"", "\"").replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&#x27;", "'").replace("&lt;", "<")
                .replace("&gt;", ">");
    }

    public static final class Match {
        public final String spotifyTitle;
        public final String artist;
        public final String coverUrl;
        public final String query;
        public final String youtubeUrl;
        public final String youtubeTitle;

        Match(final String spotifyTitle, final String artist, final String coverUrl, final String query,
              final String youtubeUrl, final String youtubeTitle) {
            this.spotifyTitle = spotifyTitle;
            this.artist = artist;
            this.coverUrl = coverUrl;
            this.query = query;
            this.youtubeUrl = youtubeUrl;
            this.youtubeTitle = youtubeTitle;
        }
    }

    private static final class Track {
        final String id;
        final String title;
        final String artist;
        final String coverUrl;
        Track(final String id, final String title, final String artist, final String coverUrl) {
            this.id = id; this.title = title; this.artist = artist; this.coverUrl = coverUrl;
        }
    }

    private static final class Page {
        final HttpUrl finalUrl;
        final String html;
        Page(final HttpUrl finalUrl, final String html) { this.finalUrl = finalUrl; this.html = html; }
    }
}
