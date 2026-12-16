package com.example.ytdl;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class HlsProgressTest {
    @Test public void countSegmentsAndOnlyMeasureNetworkTraffic() {
        DownloadService.Task task = new DownloadService.Task("https://example.com", "test", null);
        task.recordHls(0, 0, 0, 4, 1000);
        task.recordHls(100000, 0, 1, 4, 2100);
        assertEquals(25, task.percent());
        assertEquals(0, task.bytesPerSecond);
        task.recordHls(104096, 4096, 1, 4, 3100);
        assertEquals(4096, task.bytesPerSecond);
        assertEquals(104096, task.done);
        assertTrue(task.hlsStatus(3100).contains("1/4"));
        assertTrue(task.hlsStatus(3100).contains("/s"));
        assertTrue(task.hlsStatus(18100).contains("Waiting for data"));
        assertFalse(task.hlsStatus(18100).contains("/s"));
        task.recordHls(110000, 10000, 4, 4, 20000);
        assertEquals(100, task.percent());
        assertFalse(task.hlsStatus(20000).contains("Waiting for data"));
    }
}
