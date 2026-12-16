package com.example.ytdl;

import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Three requests per transfer at most. Join every writer before cleanup or publication. */
final class SegmentPool {
    static final int WIDTH = 3;
    interface Work { void fetch(int index) throws IOException; }

    static void run(int count, Work work) throws IOException {
        ExecutorService pool = Executors.newFixedThreadPool(WIDTH);
        AtomicReference<IOException> failed = new AtomicReference<>();
        boolean interrupted = false;
        try {
            for (int lane = 0; lane < Math.min(count, WIDTH); lane++) {
                final int first = lane;
                pool.execute(() -> {
                    try {
                        for (int i = first; i < count && failed.get() == null; i += WIDTH)
                            work.fetch(i);
                    } catch (IOException e) {
                        failed.compareAndSet(null, e);
                    } catch (Throwable e) {
                        failed.compareAndSet(null, new IOException("HLS segment worker failed", e));
                    }
                });
            }
        } finally {
            pool.shutdown();
            while (!pool.isTerminated()) {
                try {
                    pool.awaitTermination(1, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                    failed.compareAndSet(null, new java.io.InterruptedIOException("HLS interrupted"));
                    pool.shutdownNow();
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
        if (failed.get() != null) throw failed.get();
    }
}
