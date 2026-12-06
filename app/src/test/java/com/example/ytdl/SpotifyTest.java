package com.example.ytdl;

import java.io.IOException;
import java.util.Map;

import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public final class SpotifyTest {
    private static final String OPEN = "https://open.spotify.com";
    private static final String TITLE = "<meta property='og:title' content='Demo Track'>";

    private static OkHttpClient pages(Map<String, String> data) {
        return new OkHttpClient.Builder().addInterceptor(chain -> {
            final String fixture = data.get(chain.request().url().toString());
            if (fixture == null) throw new IOException("No offline response fixture");
            final Response.Builder response = new Response.Builder().request(chain.request())
                    .protocol(Protocol.HTTP_1_1).code(200).message("fixture");
            if (fixture.startsWith("redirect ")) {
                response.code(302).header("Location", fixture.substring(9));
            }
            return response.body(ResponseBody.create(null, fixture)).build();
        }).build();
    }

    private static Spotify.Result resolve(String url, Map<String, String> data) throws Exception {
        return Spotify.resolveWithSummary(url, pages(data),
                (title, artist, cover) -> new Spotify.Match(title, artist, cover, "",
                        "https://www.youtube.com/watch?v=example", title));
    }

    @Test public void trackAndShortLinkUseMetadataFromOpenSpotify() throws Exception {
        final String track = OPEN + "/intl-en/track/abc?si=share";
        final String shortLink = "https://spotify.link/Demo1";
        assertEquals("Demo Track", resolve(track, Map.of(track, TITLE)).matches.get(0).spotifyTitle);
        assertEquals(1, resolve(shortLink, Map.of(shortLink, "redirect " + track, track, TITLE)).metadataCount);
    }

    @Test public void collectionReportsTracksWhoseMetadataWasUnavailable() throws Exception {
        for (String type : new String[]{"album", "playlist"}) {
            final String collection = OPEN + "/" + type + "/abc";
            final Spotify.Result result = resolve(collection, Map.of(collection,
                    "spotify:track:known {\"name\":\"Known\"} " + OPEN + "/track/missing"));
            assertTrue(result.collection);
            assertEquals(1, result.metadataCount);
            assertEquals(1, result.missingMetadata);
            assertEquals(0, result.unmatched);
        }
    }

    @Test public void rejectsInvalidLinksAndRedirectDestinations() {
        final String shortLink = "https://spotify.link/Demo1";
        for (String bad : new String[]{"https://open.spotify.com.evil.test/track/abc",
                "https://open.spotify.com:444/track/abc", "https://user@open.spotify.com/track/abc",
                "http://example.org/track/abc", "https://127.0.0.1/track/abc"}) {
            assertFalse(Spotify.isSpotifyUrl(bad));
            assertThrows(IOException.class, () -> resolve(bad, Map.of()));
            assertThrows(IOException.class, () -> resolve(shortLink,
                    Map.of(shortLink, "redirect " + bad)));
        }
        assertThrows(IOException.class, () -> resolve(shortLink,
                Map.of(shortLink, "redirect " + shortLink)));
    }

    @Test public void rejectsEmptyAndOversizedHtmlAndJson() {
        final String track = OPEN + "/track/abc";
        final String embed = OPEN + "/oembed?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2Fabc";
        for (String body : new String[]{"", "x".repeat(2 * 1024 * 1024 + 1)}) {
            assertThrows(IOException.class, () -> resolve(track, Map.of(track, body)));
        }
        assertThrows(IOException.class, () -> resolve(track,
                Map.of(track, "<html></html>", embed, "x".repeat(64 * 1024 + 1))));
    }
}
