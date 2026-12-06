package com.example.ytdl;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import org.junit.Test;

import static org.junit.Assert.*;

public final class TransferLimitsTest {
    @Test public void reservesSpaceForBothMegaCopiesAndAccountsForResumeBytes() throws Exception {
        final long reserve = 32L * 1024 * 1024;
        assertThrows(Net.StorageShortage.class, () -> MegaPublicFile.ensureSpace(reserve + 19, 10, 0));
        MegaPublicFile.ensureSpace(reserve + 20, 10, 0);
        MegaPublicFile.ensureSpace(reserve + 14, 10, 6);
        assertThrows(Net.StorageShortage.class, () -> MegaPublicFile.ensureSpace(reserve + 13, 10, 6));
        MegaPublicFile.ensureSpace(reserve + 10, 10, 10);
        assertThrows(Net.UnsafeResume.class, () -> MegaPublicFile.ensureSpace(reserve + 20, 10, 11));
        assertThrows(Net.StorageShortage.class,
                () -> MegaPublicFile.ensureSpace(Long.MAX_VALUE, Long.MAX_VALUE, 0));
    }

    @Test public void boundedReadsAcceptShortBodiesAndRejectOversizedBodies() throws Exception {
        assertArrayEquals(new byte[]{1, 2},
                Net.readLimited(new ByteArrayInputStream(new byte[]{1, 2}), 4, "Fixture"));
        assertThrows(IOException.class,
                () -> Net.readLimited(new ByteArrayInputStream(new byte[5]), 4, "Fixture"));
    }

    @Test public void publicHlsRejectsPrivateSegmentsAndIncompleteOrOversizedManifests() {
        final String url = "https://media.example.org/index.m3u8";
        final String media = "#EXTM3U\n#EXTINF:4,\nsegment.ts\n";
        assertThrows(IOException.class, () -> PublicHls.parseMedia(url, media));
        assertThrows(IOException.class, () -> PublicHls.parseMedia(url,
                media.replace("segment.ts", "https://[::1]/video.ts") + "#EXT-X-ENDLIST\n"));
        assertThrows(IOException.class, () -> PublicHls.parseMedia(url,
                media + "#".repeat(256 * 1024) + "\n#EXT-X-ENDLIST\n"));
    }
}
