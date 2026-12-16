package com.example.ytdl;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Public HTTPS policy applied before connections and at route DNS resolution. */
final class PublicUrls {
    private static final int MAX_REDIRECTS = 5;

    private PublicUrls() {}

    static String requireHttps(String input) throws IOException {
        try {
            final URI url = new URI(input);
            final String host = url.getHost();
            if (!"https".equalsIgnoreCase(url.getScheme()) || host == null
                    || url.getRawUserInfo() != null || url.getRawFragment() != null
                    || (url.getPort() != -1 && url.getPort() != 443)
                    || url.getRawAuthority().endsWith(":") || !isPublicHost(host)) {
                throw new IOException("Use a public HTTPS link without credentials or a custom port");
            }
            return url.toASCIIString();
        } catch (URISyntaxException | NullPointerException invalid) {
            throw new IOException("Invalid HTTPS link", invalid);
        }
    }

    private static boolean isPublicHost(String input) throws UnknownHostException {
        final String host = input.toLowerCase(Locale.ROOT).replaceFirst("[.]$", "");
        if (host.startsWith("[") || host.indexOf(':') >= 0) {
            return host.indexOf('%') < 0 && isPublicAddress(InetAddress.getByName(host));
        }
        if (host.matches("[0-9.]+")) {
            return host.matches("(0|[1-9][0-9]{0,2})([.](0|[1-9][0-9]{0,2})){3}")
                    && isPublicAddress(InetAddress.getByName(host));
        }
        return host.length() <= 253 && host.contains(".")
                && !host.endsWith(".localhost") && !host.endsWith(".local")
                && !host.endsWith(".internal") && !host.endsWith(".home.arpa")
                && !host.endsWith(".onion");
    }

    static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                || address.isMulticastAddress()) return false;
        final byte[] ip = address.getAddress();
        final int a = ip[0] & 255, b = ip[1] & 255, c = ip[2] & 255;
        if (ip.length == 4) {
            return a != 0 && a != 10 && a != 127 && a < 224
                    && !(a == 100 && b >= 64 && b <= 127)
                    && !(a == 169 && b == 254) && !(a == 172 && b >= 16 && b <= 31)
                    && !(a == 192 && (b == 168 || b == 0 && (c == 0 || c == 2)
                            || b == 88 && c == 99))
                    && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                    && !(a == 203 && b == 0 && c == 113);
        }
        // Global unicast only. Exclude transition, documentation and protocol ranges.
        return ip.length == 16 && (a & 0xe0) == 0x20
                && !(a == 0x20 && (b == 2 || b == 1 && (c < 2
                        || c == 0x0d && (ip[3] & 255) == 0xb8)))
                && !(a == 0x3f && b == 0xff && c < 16);
    }

    static OkHttpClient.Builder client(boolean followRedirects, Predicate<String> allowedHost) {
        return new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .dns(host -> checkedAddresses(host, Dns.SYSTEM))
                .followRedirects(false).followSslRedirects(false)
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    for (int redirects = 0; ; redirects++) {
                        requireHttps(request.url().toString());
                        if (!allowedHost.test(request.url().host())) {
                            throw new IOException("Unexpected HTTPS destination");
                        }
                        final Response response = chain.proceed(request);
                        if (!followRedirects || !isRedirect(response.code())) return response;
                        final HttpUrl target;
                        try (Response closing = response) {
                            target = redirectTarget(request.url(), closing.header("Location"));
                        }
                        if (redirects == MAX_REDIRECTS) throw new IOException("Too many HTTPS redirects");
                        final Request.Builder next = request.newBuilder().url(target);
                        if (!target.host().equals(request.url().host())) {
                            if (!"GET".equals(request.method()) && !"HEAD".equals(request.method())) {
                                throw new IOException("Cross-host request redirect refused");
                            }
                            next.removeHeader("Authorization").removeHeader("Cookie")
                                    .removeHeader("Proxy-Authorization").removeHeader("Host");
                        }
                        if (response.code() == 303 || ((response.code() == 301
                                || response.code() == 302) && "POST".equals(request.method()))) {
                            if (!"HEAD".equals(request.method())) {
                                next.get().removeHeader("Content-Type")
                                        .removeHeader("Content-Length").removeHeader("Transfer-Encoding");
                            }
                        }
                        request = next.build();
                    }
                });
    }

    static List<InetAddress> checkedAddresses(String host, Dns resolver)
            throws UnknownHostException {
        if (!isPublicHost(host)) throw new UnknownHostException("Non-public hostname");
        final List<InetAddress> addresses = resolver.lookup(host);
        for (InetAddress address : addresses) {
            if (!isPublicAddress(address)) throw new UnknownHostException("Non-public DNS destination");
        }
        return addresses;
    }

    static HttpUrl redirectTarget(HttpUrl base, String location) throws IOException {
        final HttpUrl target = location == null ? null : base.resolve(location);
        if (target == null) throw new IOException("Invalid HTTPS redirect");
        requireHttps(target.toString());
        return target;
    }

    static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    static String upgradeKnownShare(String input) {
        try {
            final URI url = new URI(input);
            if (!"http".equalsIgnoreCase(url.getScheme()) || url.getRawUserInfo() != null
                    || (url.getPort() != -1 && url.getPort() != 80) || url.getHost() == null) {
                return input;
            }
            final String host = url.getHost().toLowerCase(Locale.ROOT);
            switch (host) {
                case "youtube.com": case "www.youtube.com": case "m.youtube.com": case "youtu.be":
                case "pornhub.com": case "www.pornhub.com": case "m.pornhub.com":
                case "x.com": case "www.x.com": case "twitter.com": case "www.twitter.com":
                case "mobile.twitter.com": case "open.spotify.com": case "spotify.link":
                case "soundcloud.com": case "www.soundcloud.com": case "on.soundcloud.com":
                case "mega.nz": case "www.mega.nz": case "mega.co.nz": case "www.mega.co.nz":
                    return "https://" + host + url.getRawPath()
                            + (url.getRawQuery() == null ? "" : "?" + url.getRawQuery())
                            + (url.getRawFragment() == null ? "" : "#" + url.getRawFragment());
                default:
                    return input;
            }
        } catch (URISyntaxException invalid) {
            return input;
        }
    }
}
