package com.example.ytdl;

import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds and validates supported media links inside copied/shared text. */
final class LinkParser {
    private static final Pattern URL_IN_TEXT = Pattern.compile("https?://\\S+");

    private LinkParser() {}

    static String firstSupportedMediaLink(final String value) {
        if (value == null) return null;
        final String megaLink = MegaPublicFile.findShareUrl(value);
        if (megaLink != null) return megaLink;

        final String trimmed = PublicUrls.upgradeKnownShare(value.trim());
        if (MegaPublicFile.isMegaUrl(trimmed)) {
            return MegaPublicFile.normalizeShareUrl(trimmed);
        }
        final Matcher videos = URL_IN_TEXT.matcher(value);
        while (videos.find()) {
            final String link = PublicUrls.upgradeKnownShare(trimTrailingPunctuation(videos.group()));
            if (Pornhub.owns(link)) {
                try {
                    return Pornhub.pageUrlFor(link);
                } catch (java.io.IOException invalid) {
                    // Continue looking for a supported share.
                }
            }
        }
        if (isSupportedMediaLink(trimmed)) return trimmed;

        final Matcher matcher = URL_IN_TEXT.matcher(value);
        while (matcher.find()) {
            final String candidate = PublicUrls.upgradeKnownShare(
                    trimTrailingPunctuation(matcher.group()));
            if (isSupportedMediaLink(candidate)) return candidate;
        }
        return null;
    }

    private static String trimTrailingPunctuation(String value) {
        while (!value.isEmpty()) {
            final char last = value.charAt(value.length() - 1);
            if (last == '.' || last == ',' || last == ';' || last == ':'
                    || last == ')' || last == ']' || last == '}'
                    || last == '!' || last == '?' || last == '\'' || last == '"') {
                value = value.substring(0, value.length() - 1);
            } else {
                break;
            }
        }
        return value;
    }

    private static boolean isSupportedMediaLink(final String value) {
        if (!value.regionMatches(true, 0, "https://", 0, 8)) return false;
        if (MegaPublicFile.isMegaUrl(value)) {
            try {
                MegaPublicFile.parse(value);
                return true;
            } catch (java.io.IOException invalid) {
                return false;
            }
        }
        if (Pornhub.owns(value)) return Pornhub.isPornhubUrl(value);
        if (Spotify.isSpotifyUrl(value) || TwitterVideo.isPostUrl(value)) return true;
        try {
            if (ServiceList.YouTube.getLinkTypeByUrl(value) != StreamingService.LinkType.NONE) {
                return true;
            }
        } catch (final Exception ignored) {}
        try {
            if (ServiceList.SoundCloud.getLinkTypeByUrl(value)
                    != StreamingService.LinkType.NONE) return true;
        } catch (final Exception ignored) {}
        // Ordinary public pages and direct video files can also contain
        // HTML5 video. Discovery and media checks happen in the preview.
        return PublicVideoLinks.isWebUrl(value);
    }
}
