package com.example.ytdl;

import android.content.Context;
import java.util.Locale;

/** Brief actionable error categories; never display signed media URLs or credentials. */
final class SourceFeedback {
    private SourceFeedback() {}

    static String safeMegaDiagnostic(Exception error) {
        if (error == null) return "Unknown MEGA error";
        String detail = error.getMessage();
        if (detail == null || detail.trim().isEmpty()) {
            detail = error.getClass().getSimpleName();
        }
        detail = detail.replaceAll("(?i)https?://\\S+", "[URL]")
                .replaceAll("[\\p{Cntrl}]+", " ").trim();
        if (detail.length() > 120) detail = detail.substring(0, 120);
        return detail.isEmpty() ? "Unknown MEGA error" : detail;
    }

    static String message(Context context, String input, Exception error) {
        final String raw = error == null || error.getMessage() == null ? ""
                : error.getMessage().toLowerCase(Locale.ROOT);
        final boolean isX = TwitterVideo.isPostUrl(input);
        final boolean isMega = MegaPublicFile.isMegaUrl(MegaPublicFile.canonicalShareUrl(input));
        if (isMega && (raw.contains("missing its decryption key")
                || raw.contains("invalid mega") || raw.contains("wrong mega file key")
                || raw.contains("invalid mega file attributes")
                || raw.contains("unable to decrypt mega file metadata"))) {
            return NovaPreferences.text(context,
                    "This MEGA link has an invalid or missing file key.",
                    "مفتاح ملف MEGA مفقود أو غير صالح.");
        }
        if (isMega && raw.contains("mega api error")) {
            return NovaPreferences.text(context,
                    "MEGA rejected the public metadata request. The share may be unavailable or temporarily rate-limited; retry later.",
                    "رفضت MEGA طلب بيانات المشاركة العامة. قد تكون المشاركة غير متاحة أو توجد قيود مؤقتة؛ حاول لاحقًا.");
        }
        if (isMega && (raw.contains("quota") || raw.contains("509")
                || raw.contains("over quota"))) {
            return NovaPreferences.text(context,
                    "MEGA transfer quota reached. Try again later.",
                    "تم بلوغ حد نقل MEGA. حاول لاحقًا.");
        }
        if (isMega && (raw.contains("unsupported") || raw.contains("not a supported video"))) {
            return NovaPreferences.text(context,
                    "This MEGA link is not a supported public video file.",
                    "رابط MEGA لا يحتوي ملف فيديو عام مدعوم.");
        }
        if (raw.contains("429") || raw.contains("rate limit")) {
            return NovaPreferences.text(context,
                    "The public metadata provider is busy. Try again later.",
                    "خدمة بيانات الفيديو مشغولة. حاول لاحقًا.");
        }
        if (raw.contains("timeout") || raw.contains("timed out")
                || raw.contains("unable to resolve host") || raw.contains("network")
                || raw.contains("connect")) {
            return NovaPreferences.text(context,
                    "Connection unavailable. Check your internet and retry.",
                    "الاتصال غير متاح. تحقق من الإنترنت وأعد المحاولة.");
        }
        if (Spotify.isSpotifyUrl(input)) {
            if (raw.contains("redirect")) return NovaPreferences.text(context,
                    "Spotify redirected outside the supported metadata service.",
                    "أعاد Spotify توجيه الرابط خارج خدمة البيانات المدعومة.");
            if (raw.contains("too large")) return NovaPreferences.text(context,
                    "Spotify metadata exceeded the size limit.",
                    "تجاوزت بيانات Spotify الحد المسموح به.");
            if (raw.contains("matching youtube")) return NovaPreferences.text(context,
                    "No matching YouTube source was found for the available Spotify metadata.",
                    "لم يُعثر على مصدر مطابق في YouTube لبيانات Spotify المتاحة.");
            return NovaPreferences.text(context,
                    "Spotify's public track details could not be read.",
                    "تعذّرت قراءة بيانات الأغاني العامة من Spotify.");
        }
        if (Pornhub.owns(input)) {
            if (raw.contains("too large")) return NovaPreferences.text(context,
                    "This video page exceeds the size limit.", "حجم صفحة الفيديو أكبر من الحد المسموح.");
            if (raw.contains("quality list")) return NovaPreferences.text(context,
                    "Could not load video qualities. Retry later.", "تعذّر تحميل جودات الفيديو. حاول لاحقًا.");
            if (raw.contains("page unavailable")) return NovaPreferences.text(context,
                    "The site did not return a public video page.", "لم يوفّر الموقع صفحة فيديو عامة.");
            if (raw.contains("metadata") || raw.contains("no public")) return NovaPreferences.text(context,
                    "Page loaded, but no supported public stream was found.",
                    "تم تحميل الصفحة دون العثور على بث عام مدعوم.");
        }
        if (isX && (raw.contains("no public") || raw.contains("unavailable")
                || raw.contains("no accessible media"))) {
            return NovaPreferences.text(context,
                    "No accessible public video was found. Check the post and try another public link.",
                    "لم يُعثر على فيديو عام متاح. تحقق من المنشور أو جرّب رابطًا عامًا آخر.");
        }
        if (isX && (raw.contains("provider") || raw.contains("metadata")
                || raw.contains("http "))) {
            return NovaPreferences.text(context,
                    "The public X video service could not respond. Retry later.",
                    "تعذّر الاتصال بخدمة فيديو إكس العامة. أعد المحاولة لاحقًا.");
        }
        if (isMega) {
            final String detail = safeMegaDiagnostic(error);
            return NovaPreferences.text(context,
                    "MEGA could not read this public file: " + detail,
                    "تعذّرت قراءة الملف العام من MEGA: " + detail);
        }
        return NovaPreferences.text(context,
                "Could not read this link or search. Check it and try again.",
                "تعذّرت قراءة الرابط أو البحث. تحقق منه وأعد المحاولة.");
    }
}
