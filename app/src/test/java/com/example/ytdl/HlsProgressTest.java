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

    @Test public void restoredConversionKeepsItsCheckpointAndReserves100ForSaved() throws Exception {
        DownloadService.Task original = new DownloadService.Task("https://example.org/a.m3u8",
                "Test", DownloadService.Spec.hls());
        original.recordHls(1234, 1234, 345, 345, 1000);
        original.state = DownloadService.State.MERGING;
        original.hlsCheckpoint = "digest";
        DownloadService.Task copy = DownloadService.Task.fromJson(original.toJson());
        assertEquals(DownloadService.State.PAUSED, copy.state);
        assertEquals("digest", copy.hlsCheckpoint);
        assertEquals(99, copy.displayedPercent());
        assertTrue(copy.recoveryDetail().contains("conversion"));
        copy.state = DownloadService.State.SAVING;
        assertEquals(99, copy.displayedPercent());
        copy.state = DownloadService.State.DONE;
        assertEquals(100, copy.displayedPercent());
    }

    @Test public void changedPlaylistCannotEraseExistingSegments() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("hls-recovery");
        java.nio.file.Path part = dir.resolve("0344.ts");
        try {
            PublicHls.requireReplaceable(dir.toFile());
            java.nio.file.Files.write(part, new byte[]{7});
            assertThrows(Net.UnsafeResume.class, () -> PublicHls.requireReplaceable(dir.toFile()));
            assertArrayEquals(new byte[]{7}, java.nio.file.Files.readAllBytes(part));
        } finally {
            java.nio.file.Files.deleteIfExists(part);
            java.nio.file.Files.deleteIfExists(dir);
        }
    }

    @Test public void exitHintsDoNotGuessUnknownCauses() {
        assertNull(DownloadService.Task.describeExit(0));
        assertEquals("Low memory", DownloadService.Task.describeExit(
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY));
        assertEquals("App crash", DownloadService.Task.describeExit(
                android.app.ApplicationExitInfo.REASON_CRASH));
    }
}
