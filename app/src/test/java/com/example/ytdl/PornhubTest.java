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

    @Test public void acceptsOnlyAllowedMediaAndFallsBackToHls() throws Exception {
        Pornhub.Video video = Pornhub.parse(PAGE, START
                + "{\"videoUrl\":\"https://a.phncdn.com.evil/a.mp4\"},"
                + "{\"videoUrl\":\"https://a.phncdn.com/auto.m3u8\"}]");
        assertFalse(video.select(PAGE + "&nova_quality=h0").progressive);
        assertThrows(IOException.class, () -> Pornhub.parse(PAGE, START + "]"));
        assertThrows(IOException.class, () -> Pornhub.parse(PAGE, START + "{"));
    }
}
