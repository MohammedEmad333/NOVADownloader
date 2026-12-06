package com.example.ytdl;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import okhttp3.HttpUrl;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PublicUrlsTest {
    @Test public void rejectsNonPublicOrAmbiguousUrls() {
        for (String url : List.of("http://example.org/a", "https://localhost/a",
                "https://example.org:80/a", "https://example.org:99999/a",
                "https://user@example.org/a", "https://example.org:/a",
                "https://example.org/a#key", "https://127.1/a", "https://0127.0.0.1/a",
                "https://127.0.0.1/a", "https://[::ffff:127.0.0.1]/a",
                "https://[fe80::1%25wlan0]/a", "https://cache.home.arpa/a")) {
            assertThrows(url, IOException.class, () -> PublicUrls.requireHttps(url));
        }
    }

    @Test public void rejectsNonPublicRoutesIncludingMixedDnsAnswers() throws Exception {
        for (String ip : List.of("192.0.2.1", "198.51.100.1", "203.0.113.1", "240.0.0.1",
                "2001:db8::1", "2002:7f00:1::1", "64:ff9b::7f00:1", "fc00::1", "fe80::1")) {
            assertFalse(ip, PublicUrls.isPublicAddress(InetAddress.getByName(ip)));
        }
        assertThrows(UnknownHostException.class,
                () -> PublicUrls.checkedAddresses("cdn.example.org", host ->
                        List.of(InetAddress.getByName("1.1.1.1"),
                                InetAddress.getByName("192.168.1.2"))));
        assertEquals(1, PublicUrls.checkedAddresses("cdn.example.org", host ->
                List.of(InetAddress.getByName("2606:4700:4700::1111"))).size());
    }

    @Test public void validatesEveryRedirectAndOnlyUpgradesKnownShares() throws Exception {
        final HttpUrl base = HttpUrl.get("https://cdn.example.org/path/index");
        assertEquals("https://cdn.example.org/path/video.mp4",
                PublicUrls.redirectTarget(base, "video.mp4").toString());
        for (String location : List.of("http://cdn.example.org/file",
                "//127.0.0.1/file", "//user@cdn.example.org/file", "//cdn.example.org:81/file")) {
            assertThrows(IOException.class, () -> PublicUrls.redirectTarget(base, location));
        }
        assertEquals("https://youtu.be/a?x=one%2Btwo",
                PublicUrls.upgradeKnownShare("http://youtu.be:80/a?x=one%2Btwo"));
        assertEquals("http://youtu.be.example.org/a",
                PublicUrls.upgradeKnownShare("http://youtu.be.example.org/a"));
    }
}
