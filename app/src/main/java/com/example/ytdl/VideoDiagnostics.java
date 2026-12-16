package com.example.ytdl;

import android.content.Context;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.util.Log;

/** Log only numeric metadata and allowlisted codec identifiers, never the source or exceptions. */
final class VideoDiagnostics {
    private VideoDiagnostics() {}

    static void inspect(Context context, Uri uri) {
        new Thread(() -> {
            MediaExtractor reader = new MediaExtractor();
            try {
                reader.setDataSource(context, uri, null);
                MediaCodecList codecs = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
                for (int i = 0; i < reader.getTrackCount(); i++) {
                    MediaFormat format = reader.getTrackFormat(i);
                    String mime = format.getString(MediaFormat.KEY_MIME);
                    if (mime == null || !mime.matches("(video|audio)/[a-zA-Z0-9.+_-]{1,40}")) continue;
                    Log.d("NovaVideo", "track=" + mime + " width=" + format.getInteger(MediaFormat.KEY_WIDTH, 0)
                            + " height=" + format.getInteger(MediaFormat.KEY_HEIGHT, 0)
                            + " fps=" + format.getNumber(MediaFormat.KEY_FRAME_RATE, 0)
                            + " decoder=" + codecs.findDecoderForFormat(format));
                }
            } catch (Exception unavailable) {
                Log.d("NovaVideo", "Track inspection unavailable");
            } finally {
                reader.release();
            }
        }, "nova-video-info").start();
    }
}
