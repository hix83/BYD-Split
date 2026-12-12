package ru.logunov.bydsplit;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.util.Log;

/** DiLink may grant audio focus without lowering media. Use its media stream during listening. */
final class SongMediaDuck {
    private static final String ORIGINAL = "volume_before_listening";
    private static final String REDUCED = "volume_during_listening";
    private final AudioManager audio;
    private final SharedPreferences pending;

    SongMediaDuck(Context context, AudioManager audio) {
        this.audio = audio;
        pending = context.getSharedPreferences("song_media_duck", Context.MODE_PRIVATE);
    }

    void lower() {
        if (!"BYD AUTO".equalsIgnoreCase(Build.MANUFACTURER) || audio == null || pending.contains(ORIGINAL)) return;
        try {
            if (!audio.isMusicActive() || audio.isVolumeFixed()) return;
            int original = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            int minimum = Build.VERSION.SDK_INT >= 28 ? audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) : 0;
            int reduced = Math.max(Math.max(minimum, 1), original / 3);
            if (reduced >= original) return;
            // Save before changing the volume so the next launcher start can recover after a process exit.
            if (pending.edit().putInt(ORIGINAL, original).putInt(REDUCED, reduced).commit()) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, reduced, 0);
            }
        } catch (RuntimeException error) {
            Log.w("SongVoice", "Could not lower media volume: " + error.getClass().getSimpleName());
        }
    }

    void restore() {
        if (audio == null || !pending.contains(ORIGINAL)) return;
        try {
            int original = pending.getInt(ORIGINAL, -1);
            int reduced = pending.getInt(REDUCED, -1);
            if (original > reduced && reduced >= 0
                    && audio.getStreamVolume(AudioManager.STREAM_MUSIC) == reduced) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, original, 0);
                if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == reduced) return;
            }
            // If the driver changed the volume while speaking, keep their selection.
            pending.edit().clear().apply();
        } catch (RuntimeException error) {
            Log.w("SongVoice", "Could not restore media volume: " + error.getClass().getSimpleName());
        }
    }
}
