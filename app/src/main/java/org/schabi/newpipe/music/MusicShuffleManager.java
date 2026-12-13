package org.schabi.newpipe.music;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

/** Stores the app-wide shuffle session state shared by the music UI and player. */
public final class MusicShuffleManager {
    private static final String SHUFFLE_ENABLED_KEY = "iradu_music_global_shuffle_enabled";

    private MusicShuffleManager() {
    }

    public static boolean isEnabled(@NonNull final Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(SHUFFLE_ENABLED_KEY, false);
    }

    public static void setEnabled(@NonNull final Context context, final boolean enabled) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean(SHUFFLE_ENABLED_KEY, enabled)
                .apply();
    }
}
