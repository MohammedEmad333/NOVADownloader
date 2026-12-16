package com.example.ytdl;

import static org.junit.Assert.*;

import java.io.IOException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PornhubTest {
    private static final String PAGE = "https://www.pornhub.com/view_video.php?viewkey=abc12345";
    private static final String EMBED = "https://m.pornhub.com/embed/abc12345";
    private static final String START = "<title>Sample &amp; Test</title>\"mediaDefinitions\":[";

    @Test public void canonicalizesSingleShares() throws Exception {
        assertEquals(PAGE, Pornhub.pageUrlFor(EMBED + "?tracking=yes"));
        assertEquals(PAGE, LinkParser.firstSupportedMediaLink("See http://m.pornhub.com/embed/abc12345."));
        assertFalse(PublicVideoLinks.isGenericLink(PAGE));
        for (String invalid : new String[]{PAGE + "&viewkey=12345678", PAGE + "_",
                EMBED + "/more", PAGE.replace("www.", "user@"), PAGE.replace(".com", ".com.evil"),
                PAGE.replace(".com", ".com:444"), PAGE.replace("view_video.php", "search")}) {
            assertFalse(invalid, Pornhub.isPornhubUrl(invalid));
        }
    }

    @Test public void refreshesChosenHeightWithoutPersistingSignedUrls() throws Exception {
        String data = START + "{\"quality\":[720],\"videoUrl\":\"https://a.phncdn.com/a.m3u8\"},"
                + "{\"quality\":360,\"videoUrl\":\"https://a.phncdn.com/a.mp4?sig=old\"},"
                + "{\"quality\":720,\"videoUrl\":\"https://a.phncdn.com/b.mp4\"}]";
        Pornhub.Video video = Pornhub.parse(PAGE, data);
        assertEquals(2, video.qualities.size());
        assertEquals(720, video.select(PAGE).height);
        String queued = video.qualities.get(1).queueUrl(PAGE);
        Pornhub.Quality fresh = Pornhub.parse(PAGE, data.replace("old", "new")).select(queued);
        assertTrue(fresh.url.endsWith("sig=new"));
        DownloadService.Task task = new DownloadService.Task(queued, "Sample",
                DownloadService.Spec.muxed(360, fresh.label));
        task.preResolve(fresh.url, null, "mp4", "video/mp4");
        assertFalse(task.toJson().has("videoUrl"));
        assertEquals(queued, DownloadService.Task.fromJson(task.toJson()).pageUrl);
        assertThrows(IOException.class, () -> video.select(PAGE + "&nova_quality=h480"));
    }

    @Test public void resumeRejectsFormatChangesAtSameHeight() throws Exception {
        String data = START + "{\"quality\":720,\"videoUrl\":\"https://a.phncdn.com/a.mp4\"}]";
        Pornhub.Video mp4 = Pornhub.parse(PAGE, data);
        Pornhub.Video hls = Pornhub.parse(PAGE, data.replace(".mp4", ".m3u8"));
        String queued = mp4.select(PAGE).queueUrl(PAGE);
        assertThrows(IOException.class, () -> hls.select(queued));
        assertThrows(IOException.class, () -> mp4.select(hls.select(PAGE).queueUrl(PAGE)));
        assertThrows(IOException.class, () -> mp4.select(queued + "&nova_format=hls"));
        assertTrue(mp4.select(queued).progressive);
    }

    @Test public void progressiveTransferRestrictsHostsAndResponseTypes() {
        assertTrue(Pornhub.mediaHost("video.phncdn.com"));
        assertTrue(Pornhub.mediaHost("www.pornhub.com"));
        assertFalse(Pornhub.mediaHost("phncdn.com.example.org"));
        assertFalse(Pornhub.mediaHost("fakepornhub.com"));
        assertTrue(Pornhub.mediaType("Video/MP4; codecs=avc1"));
        assertTrue(Pornhub.mediaType("application/octet-stream"));
        assertFalse(Pornhub.mediaType("text/html; charset=utf-8"));
        assertFalse(Pornhub.mediaType("application/json"));
        assertFalse(Pornhub.mediaType(null));
    }

    @Test public void acceptsOnlyAllowedMediaAndFallsBackToHls() throws Exception {
        Pornhub.Video video = Pornhub.parse(PAGE, START
                + "{\"videoUrl\":\"https://a.phncdn.com.evil/a.mp4\"},"
                + "{\"videoUrl\":\"https://a.phncdn.com/auto.m3u8\"}]");
        assertFalse(video.select(PAGE + "&nova_quality=h0").progressive);
        assertThrows(IOException.class, () -> Pornhub.parse(PAGE, START + "]"));
        assertThrows(IOException.class, () -> Pornhub.parse(PAGE, START + "{"));
    }

    private static final String LIST = "{\"format\":\"mp4\",\"videoUrl\":\"/video/get_media?s=one\"}";
    private static final String HLS = "{\"videoUrl\":\"https://a.phncdn.com/auto.m3u8\"}";

    @Test public void resolvesPublicListAndRefreshesQueuedMp4() throws Exception {
        String html = START + LIST + "," + HLS + "]";
        Pornhub.Video video = Pornhub.parse(PAGE, html, null, (url, page) -> {
            assertEquals(PAGE, page);
            assertEquals("https://www.pornhub.com/video/get_media?s=one", url);
            return "[{\"quality\":\"720p\",\"videoUrl\":\"https://a.phncdn.com/v.mp4?sig=old\"}]";
        });
        String queued = video.select(PAGE).queueUrl(PAGE);
        assertFalse(queued.contains("sig="));
        assertTrue(queued.contains("nova_quality=h720"));
        Pornhub.Video fresh = Pornhub.parse(PAGE, html, "mp4", (url, page) ->
                "[{\"quality\":720,\"videoUrl\":\"https://a.phncdn.com/v.mp4?sig=new\"}]");
        assertTrue(fresh.select(queued).url.endsWith("sig=new"));
    }

    @Test public void preservesHlsAndRejectsNestedOrForeignLists() throws Exception {
        String html = START + LIST + "," + HLS + "]";
        assertFalse(Pornhub.parse(PAGE, html, null, (url, page) -> "invalid").select(PAGE).progressive);
        Pornhub.Metadata never = (url, page) -> { throw new AssertionError("Unexpected request"); };
        assertFalse(Pornhub.parse(PAGE, html, "hls", never).select(PAGE).progressive);
        assertThrows(IOException.class, () -> Pornhub.parse(PAGE,
                START + LIST.replace("/video/", "https://evil.example/video/") + "]", null, never));
        assertThrows(IOException.class, () -> Pornhub.parse(PAGE, START + LIST + "]", null,
                (url, page) -> "[" + LIST + ",{\"videoUrl\":\"https://evil.example/v.mp4\"}]"));
    }

    private static final String UNLABELED =
            "{\"videoUrl\":\"//www.pornhub.com/video/get_media?s=one\"}";
    private static final String DIRECT =
            "{\"quality\":\"720P\",\"videoUrl\":\"//a.phncdn.com/high.mp4\"}";

    @Test public void resolvesUnlabeledListBeforeChoosingInlineVideo() throws Exception {
        String html = START + UNLABELED + "," + DIRECT.replace("720P", "480P") + "," + HLS + "]";
        Pornhub.Video video = Pornhub.parse(PAGE, html, null, (url, page) -> {
            assertEquals("https://www.pornhub.com/video/get_media?s=one", url);
            return "[" + DIRECT + "]";
        }, url -> {
            assertEquals("https://a.phncdn.com/high.mp4", url);
            return true;
        });
        assertEquals(720, video.select(PAGE).height);
        assertTrue(video.select(PAGE).progressive);
        assertEquals(2, video.qualities.size());
    }

    @Test public void failedProbeFallsBackOnlyDuringDiscovery() throws Exception {
        String html = START + DIRECT + "," + HLS + "]";
        assertFalse(Pornhub.parse(PAGE, html, null, null, url -> false).select(PAGE).progressive);
        assertFalse(Pornhub.parse(PAGE, html, null, null, url -> {
            throw new java.net.SocketTimeoutException();
        }).select(PAGE).progressive);
        Pornhub.Probe never = url -> { throw new AssertionError("Unexpected HEAD"); };
        assertTrue(Pornhub.parse(PAGE, html, "mp4", null, never).select(PAGE).progressive);
        assertFalse(Pornhub.parse(PAGE, html, "hls", null, never).select(PAGE).progressive);
        assertTrue(Pornhub.parse(PAGE, START + DIRECT + "]", null, null, never)
                .select(PAGE).progressive);
    }

    @Test public void invalidListKeepsInlineMediaAndForeignListsAreIgnored() throws Exception {
        assertTrue(Pornhub.parse(PAGE, START + UNLABELED + "," + DIRECT + "]", null,
                (url, page) -> "invalid").select(PAGE).progressive);
        assertThrows(IOException.class, () -> Pornhub.parse(PAGE,
                START + UNLABELED.replace("www.pornhub.com", "fake.example") + "]",
                null, (url, page) -> { throw new AssertionError("Unexpected list"); }));
    }

    @Test public void headChecksMediaAndAllowsServersWithoutHead() throws Exception {
        for (int code : new int[]{200, 204, 403, 405, 501, 502}) {
            for (String type : new String[]{"video/mp4", "text/html"}) {
                okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
                        .addInterceptor(chain -> {
                            assertEquals("HEAD", chain.request().method());
                            return new okhttp3.Response.Builder().request(chain.request())
                                    .protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("test")
                                    .header("Content-Type", type)
                                    .body(okhttp3.ResponseBody.create(null, new byte[0])).build();
                        }).build();
                assertEquals(code == 405 || code == 501 || (code == 200 && type.equals("video/mp4")),
                        Pornhub.probe(client, "https://a.phncdn.com/video.mp4"));
            }
        }
    }
}
