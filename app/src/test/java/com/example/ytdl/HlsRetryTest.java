package com.example.ytdl;

import java.io.IOException;
import org.junit.Test;
import static org.junit.Assert.*;

public class HlsRetryTest {
    @Test public void recoversAfterTimeoutAndBusyServer() throws IOException {
        int[] calls = {0};
        String result = PublicHls.retryFetch(() -> {}, () -> {
            if (++calls[0] == 1) throw new java.net.SocketTimeoutException();
            if (calls[0] == 2) throw new PublicHls.TemporaryFailure(503, "0");
            return "complete";
        });
        assertEquals("complete", result);
        assertEquals(3, calls[0]);
    }

    @Test public void stopsAfterThreeAttempts() {
        int[] calls = {0};
        assertThrows(java.io.EOFException.class, () ->
                PublicHls.retryFetch(() -> {}, () -> {
                    calls[0]++;
                    throw new java.io.EOFException();
                }));
        assertEquals(3, calls[0]);
    }

    @Test public void neverRetriesValidationErrors() {
        int[] calls = {0};
        assertThrows(IOException.class, () -> PublicHls.retryFetch(() -> {}, () -> {
            calls[0]++;
            throw new IOException("invalid range");
        }));
        assertEquals(1, calls[0]);
    }

    @Test public void cancellationStopsBackoff() {
        int[] checks = {0}, calls = {0};
        assertThrows(Net.Cancelled.class, () -> PublicHls.retryFetch(() -> {
            if (++checks[0] > 1) throw new Net.Cancelled();
        }, () -> {
            calls[0]++;
            throw new java.net.SocketException();
        }));
        assertEquals(1, calls[0]);
    }
}
