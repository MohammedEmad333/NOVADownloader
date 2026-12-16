package com.example.ytdl;

import static org.junit.Assert.*;
import java.io.IOException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class HlsLayoutTest {
    private PublicHls.Playlist parse(String body) throws IOException {
        return PublicHls.parseMedia("https://media.example.com/list.m3u8",
                "#EXTM3U\n" + body + "\n#EXT-X-ENDLIST\n");
    }

    @Test public void clearMapRangesAndBoundary() throws Exception {
        PublicHls.Playlist p = parse("#EXT-X-KEY:METHOD=NONE\n"
                + "#EXT-X-MAP:URI=\"a.mp4\",BYTERANGE=\"100@0\"\n"
                + "#EXTINF:1,\n#EXT-X-BYTERANGE:200@100\na.mp4\n"
                + "#EXT-X-DISCONTINUITY\n#EXTINF:2,\n#EXT-X-BYTERANGE:50\na.mp4");
        assertEquals(99, p.init.span.end);
        assertEquals(300, p.segments.get(1).span.start);
        assertTrue(p.segments.get(1).discontinuity);
        assertEquals(349, p.segments.get(1).span.end);
    }

    @Test public void rangeResponseMustMatch() throws Exception {
        PublicHls.Span span = new PublicHls.Span("10@5", -1);
        span.verify(206, "bytes 5-14/20");
        assertThrows(IOException.class, () -> span.verify(200, null));
        assertThrows(IOException.class, () -> span.verify(206, "bytes 0-9/20"));
        assertThrows(IOException.class, () -> new PublicHls.Span("100@9223372036854775807", -1));
    }

    @Test public void rejectUnsafeLayouts() {
        for (String tag : new String[]{"#EXT-X-KEY:METHOD=AES-128,URI=\"key\"",
                "#EXT-X-BYTERANGE:2", "#EXT-X-GAP", "#EXT-X-MAP:URI=\"file:///tmp/a\"",
                "#EXT-X-BYTERANGE:0@0", "#EXT-X-BYTERANGE:67108865@0"}) {
            assertThrows(IOException.class, () -> parse(tag + "\n#EXTINF:1,\na.ts"));
        }
        assertThrows(IOException.class, () -> parse("#EXTINF:1,\n#EXT-X-BYTERANGE:1@0\na.ts\n"
                + "#EXTINF:1,\n#EXT-X-BYTERANGE:2\nb.ts"));
    }
}
