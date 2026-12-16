package com.example.ytdl;

import static org.junit.Assert.*;

import java.io.IOException;
import okhttp3.Request;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class HlsOriginTest {
    @Test public void providerRequestsCarryOnlySiteOrigin() throws Exception {
        for (String file : new String[]{"master.m3u8", "720.m3u8", "part.ts"}) {
            Request request = PublicHls.mediaRequest("https://a.phncdn.com/" + file + "?token=sample", true);
            assertEquals("https://www.pornhub.com", request.header("Origin"));
            assertEquals("https://www.pornhub.com/", request.header("Referer"));
            assertNull(request.header("Cookie"));
            assertNull(request.header("Authorization"));
        }
    }

    @Test public void unrelatedRequestsStayGenericAndForeignRedirectsFail() throws Exception {
        Request generic = PublicHls.mediaRequest("https://media.example.com/a.m3u8", false);
        assertNull(generic.header("Origin"));
        assertNull(generic.header("Referer"));
        for (String url : new String[]{"https://a.phncdn.com.example.org/x.ts",
                "http://a.phncdn.com/x.ts", "https://a.phncdn.com:444/x.ts"}) {
            assertThrows(IOException.class, () -> PublicHls.mediaRequest(url, true));
        }
    }
}
