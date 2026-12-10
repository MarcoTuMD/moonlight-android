package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import com.limelight.profiles.ProfilesManager;

/**
 * Adapts the bitrate between streams from how many frames the network lost. A stream that loses
 * too many frames lowers the bitrate for the next connection; a few clean streams in a row raise
 * it again, never above the bitrate the user chose.
 *
 * The adapted bitrate is kept apart from the chosen one, so the settings still show the user's
 * choice. Changing that choice starts over from it.
 */
public final class AdaptiveBitrate {
    static final String KBPS_PREF = "auto_bitrate_kbps";
    static final String BASE_PREF = "auto_bitrate_base_kbps";
    static final String STREAK_PREF = "auto_bitrate_clean_streak";

    /** Shorter streams (about 30 s at 60 FPS) say too little about the network. */
    static final int MIN_FRAMES = 1800;
    /** Losing more than this share of frames lowers the bitrate. */
    static final double LOSSY = 0.02;
    /** Losing less than this share counts as a clean stream. */
    static final double CLEAN = 0.005;
    static final double STEP_DOWN = 0.8;
    static final double STEP_UP = 1.15;
    static final int CLEAN_STREAMS_TO_RAISE = 2;
    static final int MIN_KBPS = 500;

    static final class State {
        final int kbps;
        final int cleanStreak;

        State(int kbps, int cleanStreak) {
            this.kbps = kbps;
            this.cleanStreak = cleanStreak;
        }
    }

    private AdaptiveBitrate() {}

    /** The next bitrate and clean streak after a stream that used currentKbps. */
    static State next(int currentKbps, int chosenKbps, int cleanStreak, int totalFrames, int lostFrames) {
        if (totalFrames < MIN_FRAMES) {
            return new State(currentKbps, cleanStreak);
        }

        double loss = (double) lostFrames / totalFrames;
        if (loss > LOSSY) {
            int lower = Math.max(MIN_KBPS, roundDownToMbps((int) (currentKbps * STEP_DOWN)));
            return new State(Math.min(currentKbps, lower), 0);
        }
        if (loss >= CLEAN) {
            // Some loss, but not enough to act on: wait for a clearer stream
            return new State(currentKbps, 0);
        }

        int streak = cleanStreak + 1;
        if (streak < CLEAN_STREAMS_TO_RAISE || currentKbps >= chosenKbps) {
            return new State(currentKbps, streak);
        }
        int higher = Math.max(currentKbps + 1000, roundDownToMbps((int) (currentKbps * STEP_UP)));
        return new State(Math.min(chosenKbps, higher), 0);
    }

    private static int roundDownToMbps(int kbps) {
        return kbps >= 1000 ? kbps / 1000 * 1000 : kbps;
    }

    /** The bitrate to stream with: the adapted one, while it belongs to the bitrate the user chose. */
    public static int effective(SharedPreferences prefs, int chosenKbps) {
        if (prefs.getInt(BASE_PREF, -1) != chosenKbps) {
            return chosenKbps;
        }
        int kbps = prefs.getInt(KBPS_PREF, 0);
        return kbps > 0 && kbps <= chosenKbps ? kbps : chosenKbps;
    }

    /**
     * Records how a stream went and saves the bitrate for the next one, in the active profile when
     * there is one. Returns the new bitrate when it changed, otherwise 0.
     */
    public static int record(Context context, int chosenKbps, int usedKbps, int totalFrames, int lostFrames) {
        SharedPreferences overlay = ProfilesManager.getInstance().getOverlayingSharedPreferences(context);
        int streak = overlay.getInt(BASE_PREF, -1) == chosenKbps ? overlay.getInt(STREAK_PREF, 0) : 0;

        State state = next(usedKbps, chosenKbps, streak, totalFrames, lostFrames);

        SharedPreferences prefs = ProfilesManager.getInstance().getActivePreferences(context);
        if (prefs == null) {
            prefs = PreferenceManager.getDefaultSharedPreferences(context);
        }
        prefs.edit()
                .putInt(BASE_PREF, chosenKbps)
                .putInt(KBPS_PREF, state.kbps)
                .putInt(STREAK_PREF, state.cleanStreak)
                .apply();

        return state.kbps != usedKbps ? state.kbps : 0;
    }
}
