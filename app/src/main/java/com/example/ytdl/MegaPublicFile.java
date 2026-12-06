package com.example.ytdl;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Public, single-file MEGA links. File keys are held locally and never sent to
 * the MEGA API. Downloaded ciphertext is decrypted and MAC-verified on device
 * before publishing to MediaStore. No account access or protected folder support.
 */
final class MegaPublicFile {
    private static final int MAX_API_BYTES = 64 * 1024;
    private static final int TRANSFER_CHUNK = 1024 * 1024;
    private static final long STORAGE_RESERVE = 32L * 1024 * 1024;
    private static final String API = "https://g.api.mega.co.nz/cs";
    // mega.py uses a random unsigned 32-bit request sequence for MEGA's RPC id.
    // Keep Android in the same range instead of sending a 13-digit wall-clock value.
    private static final long API_SEQUENCE_MASK = 0xffff_ffffL;
    private static final AtomicLong API_SEQUENCE =
            new AtomicLong(ThreadLocalRandom.current().nextLong(1L << 32));

    static long nextApiSequence(long current) {
        return (current + 1L) & API_SEQUENCE_MASK;
    }

    private static long nextApiRequestId() {
        return API_SEQUENCE.getAndUpdate(MegaPublicFile::nextApiSequence);
    }

    // Rejoin the handle and key when Android clipboard text inserts line breaks
    // or wraps the 43-character fragment key.
    private static final java.util.regex.Pattern SHARE_LINK = java.util.regex.Pattern.compile(
            "(?i)(https://(?:www\\.)?mega\\.(?:nz|co\\.nz)/file/[A-Za-z0-9_-]{8,12})\\s*#\\s*([A-Za-z0-9_-](?:\\s*[A-Za-z0-9_-]){42})");

    private static final OkHttpClient HTTP = PublicUrls.client(true, MegaPublicFile::isMegaHost)
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build();

    private static boolean isMegaHost(String host) {
        return host.equals("mega.nz") || host.endsWith(".mega.nz")
                || host.equals("mega.co.nz") || host.endsWith(".mega.co.nz");
    }

    static final class Link {
        final String handle;
        final byte[] fullKey;

        Link(String handle, byte[] fullKey) {
            this.handle = handle;
            this.fullKey = fullKey.clone();
        }
    }

    static final class Info {
        final String name;
        final String title;
        final String extension;
        final String mime;
        final long size;
        final String downloadUrl;

        Info(String name, String title, String extension, String mime,
             long size, String downloadUrl) {
            this.name = name;
            this.title = title;
            this.extension = extension;
            this.mime = mime;
            this.size = size;
            this.downloadUrl = downloadUrl;
        }
    }

    private MegaPublicFile() {}

    /** Normalize a MEGA share URL without changing its file handle or key. */
    static String normalizeShareUrl(String input) {
        if (input == null) return null;
        final String trimmed = input.trim();
        final java.util.regex.Matcher matcher = SHARE_LINK.matcher(trimmed);
        if (matcher.matches()) {
            return matcher.group(1) + "#" + matcher.group(2).replaceAll("\\s+", "");
        }
        return trimmed;
    }

    /** Extract a complete MEGA file URL from copied text with surrounding labels. */
    static String findShareUrl(String input) {
        if (input == null) return null;
        final java.util.regex.Matcher matcher = SHARE_LINK.matcher(input);
        if (!matcher.find()) return null;
        return matcher.group(1) + "#" + matcher.group(2).replaceAll("\\s+", "");
    }

    /** Extract a complete MEGA share URL from text, or normalize a direct URL. */
    static String canonicalShareUrl(String input) {
        if (input == null) return null;
        final String extracted = findShareUrl(input);
        return extracted == null ? normalizeShareUrl(input) : extracted;
    }

    /** Only MEGA's public share hosts, never similar-looking subdomains. */
    static boolean isMegaUrl(String input) {
        if (input == null) return false;
        try {
            final URI url = new URI(canonicalShareUrl(input));
            if (!"https".equalsIgnoreCase(url.getScheme())
                    || url.getRawUserInfo() != null
                    || url.getPort() != -1 || url.getHost() == null) return false;
            final String host = url.getHost().toLowerCase(Locale.ROOT);
            return host.equals("mega.nz") || host.equals("www.mega.nz")
                    || host.equals("mega.co.nz") || host.equals("www.mega.co.nz");
        } catch (Exception ignored) {
            return false;
        }
    }

    static Link parse(String input) throws IOException {
        input = canonicalShareUrl(input);
        if (!isMegaUrl(input)) throw new IOException("Use a public HTTPS MEGA file link");
        final URI uri;
        try { uri = new URI(input.trim()); }
        catch (Exception ignored) { throw new IOException("Invalid MEGA file link"); }
        if (uri.getRawQuery() != null) {
            throw new IOException("Unsupported MEGA file link format");
        }
        String handle;
        String encodedKey;
        final String path = uri.getPath();
        final String fragment = uri.getRawFragment();
        if (path != null && path.matches("/file/[A-Za-z0-9_-]{8,12}/?")) {
            final String[] parts = path.split("/");
            handle = parts[2];
            encodedKey = fragment;
        } else if ((path == null || path.equals("/") || path.isEmpty())
                && fragment != null && fragment.matches("![A-Za-z0-9_-]{8,12}![A-Za-z0-9_-]{43}")) {
            final String[] parts = fragment.substring(1).split("!");
            handle = parts[0];
            encodedKey = parts[1];
        } else {
            throw new IOException("Only individual public MEGA files are supported");
        }
        if (encodedKey == null || !encodedKey.matches("[A-Za-z0-9_-]{43}")) {
            throw new IOException("MEGA file link is missing its decryption key");
        }
        try {
            final byte[] decoded = Base64.getUrlDecoder().decode(encodedKey);
            if (decoded.length != 32) throw new IOException("Invalid MEGA link key");
            return new Link(handle, decoded);
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid MEGA link key");
        }
    }

    static Info inspect(String shareUrl) throws IOException {
        final Link link = parse(shareUrl);
        final JSONObject command = new JSONObject();
        try {
            command.put("a", "g");
            command.put("g", 1);
            command.put("p", link.handle);
        } catch (JSONException error) {
            throw new IOException("Failed to prepare MEGA metadata", error);
        }

        // The public handle (not the link fragment / file key) is sent.
        final String json = new JSONArray().put(command).toString();
        final RequestBody body = RequestBody.create(json,
                MediaType.parse("application/json; charset=utf-8"));
        final Request request = new Request.Builder()
                .url(API + "?id=" + nextApiRequestId())
                .post(body).build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("MEGA metadata is unavailable (HTTP " + response.code() + ")");
            }
            final byte[] bytes = readBounded(response.body().byteStream(), MAX_API_BYTES);
            if (bytes.length > MAX_API_BYTES) {
                throw new IOException("MEGA metadata response is too large");
            }
            final JSONArray array = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
            if (array.length() < 1) {
                throw new IOException("MEGA returned an empty public metadata response");
            }
            if (!(array.opt(0) instanceof JSONObject)) {
                final int apiError = array.optInt(0, 0);
                if (apiError < 0) throw new IOException("MEGA API error " + apiError);
                throw new IOException("MEGA public file is unavailable or over quota");
            }
            return parseResponse(link, array.getJSONObject(0));
        } catch (JSONException badResponse) {
            throw new IOException("MEGA returned invalid public metadata", badResponse);
        }
    }

    /**
     * Read up to limit + 1 bytes without requiring the stream to contain the
     * entire limit. Okio Source.readByteArray(byteCount) is an exact-length
     * read and throws EOFException for normal shorter MEGA JSON responses.
     */
    static byte[] readBounded(InputStream input, int limit) throws IOException {
        if (input == null) throw new IOException("MEGA metadata response body is empty");
        if (limit < 0) throw new IllegalArgumentException("limit must not be negative");
        final ByteArrayOutputStream output = new ByteArrayOutputStream(
                Math.min(limit + 1, 8192));
        final byte[] buffer = new byte[8192];
        int total = 0;
        while (total <= limit) {
            final int wanted = Math.min(buffer.length, limit + 1 - total);
            if (wanted <= 0) break;
            final int count = input.read(buffer, 0, wanted);
            if (count < 0) break;
            if (count == 0) continue;
            output.write(buffer, 0, count);
            total += count;
        }
        return output.toByteArray();
    }

    /** Separated for offline API/crypto fixtures, without real share links. */
    static Info parseResponse(Link link, JSONObject result) throws IOException {
        try {
            final long size = result.optLong("s", -1);
            if (size <= 0) throw new IOException("MEGA file size is unavailable");
            final String linkUrl = safeDownloadUrl(result.optString("g", ""));
            final String attrs = result.optString("at", "");
            final byte[] encryptedAttrs = decodeBase64(attrs);
            if (encryptedAttrs.length == 0 || encryptedAttrs.length % 16 != 0
                    || encryptedAttrs.length > 16 * 1024) {
                throw new IOException("MEGA file attributes are invalid");
            }
            final Key key = key(link.fullKey);
            final Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key.aes, "AES"),
                    new IvParameterSpec(new byte[16]));
            final byte[] decrypted = cipher.doFinal(encryptedAttrs);
            int validLength = decrypted.length;
            for (int i = 0; i < decrypted.length; i++) {
                if (decrypted[i] == 0) { validLength = i; break; }
            }
            if (validLength <= 5 || decrypted[0] != 'M' || decrypted[1] != 'E'
                    || decrypted[2] != 'G' || decrypted[3] != 'A') {
                throw new IOException("Wrong MEGA file key or invalid attributes");
            }
            final JSONObject json = new JSONObject(new String(
                    decrypted, 4, validLength - 4, StandardCharsets.UTF_8));
            final String rawName = json.optString("n", "");
            if (rawName.isEmpty()) throw new IOException("MEGA filename is unavailable");
            final String name = Streams.sanitize(rawName.replaceAll("[\\p{Cntrl}]", ""));
            final String lower = name.toLowerCase(Locale.ROOT);
            final String extension;
            final String mime;
            if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) {
                extension = lower.endsWith(".m4v") ? "m4v" : "mp4";
                mime = "video/mp4";
            } else if (lower.endsWith(".webm")) {
                extension = "webm";
                mime = "video/webm";
            } else if (lower.endsWith(".mov")) {
                extension = "mov";
                mime = "video/quicktime";
            } else {
                throw new IOException("MEGA public file is not a supported video format");
            }
            final String title = name.substring(0, name.length() - extension.length() - 1);
            return new Info(name, Streams.sanitize(title), extension, mime, size, linkUrl);
        } catch (GeneralSecurityException | JSONException | IllegalArgumentException error) {
            throw new IOException("Unable to decrypt MEGA file metadata", error);
        }
    }

    static void ensureSpace(File target, long size, long encryptedBytes) throws IOException {
        final File parent = target.getAbsoluteFile().getParentFile();
        ensureSpace(parent.getUsableSpace(), size, encryptedBytes);
    }

    static void ensureSpace(long available, long size, long encryptedBytes) throws IOException {
        if (size <= 0 || encryptedBytes < 0 || encryptedBytes > size) {
            throw new Net.UnsafeResume("Invalid MEGA partial length");
        }
        // Subtraction keeps the comparison valid even when two copies would overflow long.
        if (available < STORAGE_RESERVE || available - STORAGE_RESERVE < size
                || available - STORAGE_RESERVE - size < size - encryptedBytes) {
            throw new Net.StorageShortage("Not enough storage for the encrypted and verified MEGA video");
        }
    }

    /**
     * MEGA uses /start-end on its temporary encrypted download URL, rather
     * than relying on generic HTTP Range responses. Chunks are restartable.
     */
    static void downloadEncrypted(String downloadUrl, File output, long size,
                                  Net.Progress progress, Net.Control control)
            throws IOException {
        final String safe = safeDownloadUrl(downloadUrl);
        if (size <= 0) throw new IOException("Missing MEGA file length");
        long written = output.exists() ? output.length() : 0;
        if (written > size) throw new Net.UnsafeResume("MEGA partial exceeds file size");
        ensureSpace(output, size, written);
        if (written == size) {
            progress.onProgress(written, size);
            return;
        }
        try (FileOutputStream out = new FileOutputStream(output, true)) {
            while (written < size) {
                control.checkpoint();
                ensureSpace(output, size, written);
                final long requested = Math.min(size - written, TRANSFER_CHUNK);
                final long end = written + requested - 1;
                final HttpUrl base = HttpUrl.parse(safe);
                if (base == null) throw new IOException("Invalid MEGA transfer endpoint");
                final String segmentUrl = base.newBuilder()
                        .addPathSegment(written + "-" + end).build().toString();
                final Request request = new Request.Builder().url(segmentUrl)
                        .header("Accept-Encoding", "identity")
                        .header("User-Agent", Net.USER_AGENT).build();
                try (Response response = HTTP.newCall(request).execute()) {
                    if (!response.isSuccessful() || response.body() == null) {
                        throw new IOException("HTTP " + response.code() + " from MEGA transfer");
                    }
                    final String encoding = response.header("Content-Encoding");
                    if (encoding != null && !"identity".equalsIgnoreCase(encoding.trim())) {
                        throw new Net.UnsafeResume("MEGA transfer returned compressed bytes");
                    }
                    long received = 0;
                    try (InputStream in = response.body().byteStream()) {
                        final byte[] buffer = new byte[64 * 1024];
                        while (received < requested) {
                            control.checkpoint();
                            final int count = in.read(buffer, 0,
                                    (int) Math.min(buffer.length, requested - received));
                            if (count == -1) break;
                            if (count == 0) continue;
                            out.write(buffer, 0, count);
                            written += count;
                            received += count;
                            progress.onProgress(written, size);
                        }
                        if (received != requested || in.read() != -1) {
                            throw new Net.UnsafeResume("MEGA transfer chunk length mismatch");
                        }
                    }
                }
            }
        }
    }

    /**
     * Do not publish a byte until the full MEGA meta-MAC is valid. A paused
     * encrypted partial can be resumed and verified from byte zero later.
     */
    static void decryptAndVerify(File encrypted, File plaintext, String shareUrl,
                                 long expectedSize, Net.Control control) throws IOException {
        final Link link = parse(shareUrl);
        if (expectedSize <= 0 || encrypted.length() != expectedSize) {
            throw new Net.UnsafeResume("MEGA encrypted file is incomplete");
        }
        ensureSpace(plaintext, expectedSize, expectedSize);
        final Key key = key(link.fullKey);
        final SecretKeySpec aesKey = new SecretKeySpec(key.aes, "AES");
        final byte[] meta = new byte[16];
        final byte[] input = new byte[TRANSFER_CHUNK];
        final byte[] chunkState = new byte[16];
        final byte[] macBlock = new byte[16];
        boolean completed = false;
        try (FileInputStream in = new FileInputStream(encrypted);
             FileOutputStream out = new FileOutputStream(plaintext, false)) {
            final Cipher macCipher = Cipher.getInstance("AES/ECB/NoPadding");
            macCipher.init(Cipher.ENCRYPT_MODE, aesKey);
            long position = 0;
            int chunkNumber = 1;
            while (position < expectedSize) {
                control.checkpoint();
                final int size = (int) Math.min(expectedSize - position,
                        Math.min(chunkNumber, 8) * 128L * 1024);
                int filled = 0;
                while (filled < size) {
                    control.checkpoint();
                    final int n = in.read(input, filled, size - filled);
                    if (n < 0) throw new IOException("Encrypted MEGA file is incomplete");
                    filled += n;
                }
                final Cipher ctr = Cipher.getInstance("AES/CTR/NoPadding");
                final byte[] iv = new byte[16];
                System.arraycopy(key.nonce, 0, iv, 0, 8);
                long blockOffset = position / 16;
                for (int i = 15; i >= 8; i--) {
                    iv[i] = (byte) blockOffset;
                    blockOffset >>>= 8;
                }
                ctr.init(Cipher.DECRYPT_MODE, aesKey, new IvParameterSpec(iv));
                final byte[] clear = ctr.doFinal(input, 0, size);
                // MEGA chunk CBC-MAC IV = nonce || nonce.
                System.arraycopy(key.nonce, 0, chunkState, 0, 8);
                System.arraycopy(key.nonce, 0, chunkState, 8, 8);
                for (int i = 0; i < clear.length; i += 16) {
                    Arrays.fill(macBlock, (byte) 0);
                    System.arraycopy(clear, i, macBlock, 0,
                            Math.min(16, clear.length - i));
                    for (int j = 0; j < 16; j++) macBlock[j] ^= chunkState[j];
                    System.arraycopy(macCipher.doFinal(macBlock), 0,
                            chunkState, 0, 16);
                }
                for (int i = 0; i < 16; i++) macBlock[i] = (byte) (meta[i] ^ chunkState[i]);
                System.arraycopy(macCipher.doFinal(macBlock), 0, meta, 0, 16);
                ensureSpace(plaintext, expectedSize - position, expectedSize - position);
                out.write(clear);
                position += size;
                if (chunkNumber < 8) chunkNumber++;
            }
            final byte[] computed = new byte[8];
            for (int i = 0; i < 4; i++) {
                computed[i] = (byte) (meta[i] ^ meta[i + 4]);
                computed[i + 4] = (byte) (meta[i + 8] ^ meta[i + 12]);
            }
            if (!MessageDigest.isEqual(computed, key.expectedMac)) {
                throw new IOException("MEGA file integrity verification failed");
            }
            control.checkpoint();
            completed = true;
        } catch (GeneralSecurityException crypto) {
            throw new IOException("Unable to decrypt MEGA file safely", crypto);
        } finally {
            if (!completed) plaintext.delete();
        }
    }

    private static byte[] decodeBase64(String encoded) throws IOException {
        try { return Base64.getUrlDecoder().decode(encoded); }
        catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid MEGA encrypted attributes");
        }
    }

    /**
     * Match NOVA Telegram's MEGA CDN policy: accept MEGA-owned CDN hosts,
     * upgrade HTTP endpoints to HTTPS, and reject userinfo, fragments and
     * unexpected ports before the public-DNS check runs.
     */
    static String safeDownloadUrl(String input) throws IOException {
        try {
            final URI url = new URI(input);
            String host = url.getHost();
            if (host == null) throw new IOException("Invalid secure MEGA download URL");
            host = host.toLowerCase(Locale.ROOT);
            while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            final boolean megaHost = isMegaHost(host);
            final String scheme = url.getScheme();
            if ((! "https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
                    || !megaHost || url.getRawUserInfo() != null
                    || url.getRawFragment() != null
                    || (url.getPort() != -1 && url.getPort() != 80 && url.getPort() != 443)
                    || url.getRawPath() == null || !url.getRawPath().startsWith("/")) {
                throw new IOException("Invalid secure MEGA download URL");
            }
            final String normalized = "https://" + host + url.getRawPath()
                    + (url.getRawQuery() == null ? "" : "?" + url.getRawQuery());
            return PublicUrls.requireHttps(normalized);
        } catch (java.net.URISyntaxException bad) {
            throw new IOException("Invalid secure MEGA download URL");
        }
    }

    static Key key(byte[] full) throws IOException {
        if (full == null || full.length != 32) throw new IOException("Invalid MEGA file key");
        final byte[] aes = new byte[16];
        for (int i = 0; i < 16; i++) aes[i] = (byte) (full[i] ^ full[i + 16]);
        return new Key(aes, Arrays.copyOfRange(full, 16, 24),
                Arrays.copyOfRange(full, 24, 32));
    }

    static final class Key {
        final byte[] aes;
        final byte[] nonce;
        final byte[] expectedMac;
        Key(byte[] aes, byte[] nonce, byte[] expectedMac) {
            this.aes = aes;
            this.nonce = nonce;
            this.expectedMac = expectedMac;
        }
    }

}
