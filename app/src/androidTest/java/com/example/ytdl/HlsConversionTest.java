package com.example.ytdl;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Base64;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.File;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.util.zip.GZIPInputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class HlsConversionTest {
    // Synthetic 0.6s 64x64 black frame sequence with silent stereo AAC, gzip compressed.
    private static final String SAMPLE =
            "H4sIAAAAAAAAA9VWzWtcVRS/r01bJ7U0LxGsH+BtiyLSzNz7ZjImgxdmmjQvCwsBi7gQnnfuuzPzzPvKfS+ZGS1hFoJd" +
            "uBAXFfwouJJCF9WNKIjJohv7B9hAUYPQUgRNV25ix3NfxdiFIm4mcxdnzj1f95zD75w3dtUcQ6e3n0bGBkJ9o4+Mnd4j" +
            "C+PGwfn5IJbN3EtSrXpCEto+P/ttf28du4rGELp6JMsdGdvouc9GPh90Uv/x2IuQ+76rj2a5b6Ft9IQmR7egisLclx8O" +
            "Or1/PXYNkUOLCL358Jru+48I9dZHKcrd/cREh25wLctta9p00eiVzbln1ucQ2o9GNHn2hYWLr2hd6+efrp9YB+bggX7/" +
            "8s0zd76+tbnwxcVTN/DmyV9+7VjlEp7EIlISU2BVkZJpXKSSzjRmQLGQB4PC2cUz9mQJ116eBUtXClDMRnHXl40UW4QU" +
            "Jy1iFUHYStO4Uii02+28bSBz1XNl5PMwH6lmQb+Ub6WBD3ZRnHpRmFSw4HUuGMVKNlgRu7LuR2KJ0QqpEMxD7ncTyUin" +
            "WCEdSos4kKwlOzhZqQP3PI6TLrgCdZTLaJ6AExAceB3pOjoiBQ9H8bApGS1j0VJRwB1wpThV0ve9BLjpzrQrUmDEcsAI" +
            "pMDdNyD38SiUzKKnKMUNnqROnCx5sba6H2Q5dqJGI5Epm7Rw2lLgpYP5UbTEW3BxdmWJD2O9KyA4VNk7wgt4qnPxwlQq" +
            "n4MRyOv+iuJdR0RBzFO4C2hTqrgXQggwVFzbNBQPZAINqztxF3jPZRbw3OVxCrlPQNC6U/e4fs31lMzqa0uv2UrrwEWx" +
            "DJ1mFIP2vjAG9yXZhfjMmiJ/sk7ghWwKJ0KGUqykrERwloDurJJJC7yVcP6qWOuVYEI1cFCH9urK4MKsYp7gZV0PI/ky" +
            "sLGOm/3yDivPAJOkMmYl7MWQe+k8GuDAAVgAmIAlKIYvAw41qlAPhkdeeAuZ/Xu/XXjKuh599Pp3yrx95dzv8ycfC5Lb" +
            "ja+OfdqFHWkO8Y40h3hHTr0LX6dLpbVBIufB87dlfWR0y0Q5aewu69oHJ/zZ/r3LH5cAM+NDjJnxIcZM+T3AzMarewgz" +
            "D6Dm8FrN1N/5XdQYl2rdo/2Ra3bNIEYVBOvoTq934DjKbZ3t313s7f9h5/t96EW+Kso0T2fylFB0Gj+0cWxaa41vdo6P" +
            "jbz2zpMDvdiGQQfc8f9dg101zSH+/z4xxHtmYnj3jGE9Xv1HdTbE72dDfPjW23tnTLPLH6GAYBqwDgAA";

    @Test public void restoresCompletePlaylistAndConvertsInWorker() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        DownloadService.Task original = new DownloadService.Task("https://example.org/test.m3u8",
                "Fixture", DownloadService.Spec.hls());
        long id = original.id;
        File dir = PublicHls.directory(context, id);
        assertTrue(dir.mkdir());
        try {
            File part = new File(dir, "0000.ts");
            try (GZIPInputStream input = new GZIPInputStream(
                    new ByteArrayInputStream(Base64.decode(SAMPLE, Base64.DEFAULT)))) {
                Files.copy(input, part.toPath());
            }
            File local = new File(dir, "local.m3u8");
            Files.write(local.toPath(), ("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-PLAYLIST-TYPE:VOD\n"
                    + "#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:0\n"
                    + "#EXTINF:0.600,\n0000.ts\n#EXT-X-ENDLIST\n").getBytes("UTF-8"));
            original.state = DownloadService.State.MERGING;
            original.recordHls(part.length(), part.length(), 1, 1, 1000);
            original.hlsCheckpoint = PublicHls.checkpoint(local);
            DownloadService.Task restored = DownloadService.Task.fromJson(original.toJson());
            assertEquals(DownloadService.State.PAUSED, restored.state);
            assertEquals(1, restored.hlsCompleted);
            assertTrue(PublicHls.ready(context, id, restored.hlsCheckpoint));
            HlsRemuxService.convert(context, id);
            MediaExtractor media = new MediaExtractor();
            try {
                media.setDataSource(PublicHls.outputFile(context, id).getAbsolutePath());
                assertEquals(2, media.getTrackCount());
                assertEquals("video/avc", media.getTrackFormat(0).getString(MediaFormat.KEY_MIME));
                assertEquals("audio/mp4a-latm", media.getTrackFormat(1).getString(MediaFormat.KEY_MIME));
            } finally {
                media.release();
            }
            Files.write(part.toPath(), new byte[]{1});
            assertFalse(PublicHls.ready(context, id, restored.hlsCheckpoint));
            assertTrue(part.delete());
            assertFalse(PublicHls.ready(context, id, restored.hlsCheckpoint));
        } finally {
            PublicHls.removeDirectory(context, id);
        }
    }
}
