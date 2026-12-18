package dev.ohealth.bridge.music;

import android.media.MediaMetadata;
import android.text.TextUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.regex.Pattern;

/** Converts player-provided timed lyrics to the format consumed by Health's music service. */
final class WatchLyrics {
    private static final String HEALTH_KEY = "lyricInfo";
    private static final String HONOR_KEY = "android.honor.media.metadata.LYRICS_WHOLE";
    private static final String ANDROID_KEY = "android.media.metadata.LYRIC";
    private static final int MAX_LYRICS_LENGTH = 64 * 1024;
    private static final Pattern TIMED_LINE = Pattern.compile(
            "(?m)^\\uFEFF?[^\\S\\r\\n]*(?:\\[\\d{1,3}:[0-5]?\\d(?:[.:]\\d{1,3})?\\])+[^\\S\\r\\n]*[^\\s\\[]");

    private WatchLyrics() {}

    static MediaMetadata forHealth(MediaMetadata metadata) {
        if (metadata == null) return null;
        try {
            String nativeLyrics = metadata.getString(HEALTH_KEY);
            if (nativeLyrics != null && !nativeLyrics.trim().isEmpty()) return metadata;

            String lrc = honorLrc(metadata.getString(HONOR_KEY));
            if (lrc == null) lrc = timedLrc(metadata.getString(ANDROID_KEY));
            if (lrc == null) return metadata;

            JSONObject lyrics = new JSONObject()
                    .put("lyricType", 0)
                    .put("lyric", lrc);
            String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
            if (!TextUtils.isEmpty(mediaId)) lyrics.put("songId", mediaId);
            return new MediaMetadata.Builder(metadata).putString(HEALTH_KEY, lyrics.toString()).build();
        } catch (JSONException | RuntimeException ignored) {
            return metadata;
        }
    }

    private static String honorLrc(String value) {
        if (value == null || value.length() > MAX_LYRICS_LENGTH) return null;
        try {
            JSONObject lyrics = new JSONObject(value);
            return lyrics.optInt("type", -1) == 2 ? timedLrc(lyrics.optString("lyric", null)) : null;
        } catch (JSONException ignored) {
            return timedLrc(value);
        }
    }

    private static String timedLrc(String value) {
        return value != null && value.length() <= MAX_LYRICS_LENGTH && TIMED_LINE.matcher(value).find()
                ? value : null;
    }
}
