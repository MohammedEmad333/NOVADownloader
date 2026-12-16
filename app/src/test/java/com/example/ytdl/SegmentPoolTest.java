package com.example.ytdl;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class SegmentPoolTest {
    @Test public void threeWorkersCover345SegmentsExactlyOnce() throws Exception {
        CountDownLatch started = new CountDownLatch(3);
        AtomicInteger active = new AtomicInteger();
        AtomicIntegerArray hits = new AtomicIntegerArray(345);
        SegmentPool.run(345, i -> {
            if (active.incrementAndGet() > 3) throw new IOException("Too many workers");
            started.countDown();
            try {
                if (!started.await(5, TimeUnit.SECONDS)) throw new IOException("No overlap");
                hits.incrementAndGet(i);
            } catch (InterruptedException e) {
                throw new IOException(e);
            } finally {
                active.decrementAndGet();
            }
        });
        assertEquals(0, active.get());
        for (int i = 0; i < 345; i++) assertEquals(1, hits.get(i));
    }

    @Test public void pauseIsPropagatedAfterAllWritersStop() {
        AtomicInteger active = new AtomicInteger();
        assertThrows(Net.Paused.class, () -> SegmentPool.run(345, i -> {
            active.incrementAndGet();
            try { throw new Net.Paused(); }
            finally { active.decrementAndGet(); }
        }));
        assertEquals(0, active.get());
    }
}
