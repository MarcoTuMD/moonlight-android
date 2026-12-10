package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.preference.PreferenceManager;

import com.limelight.R;
import com.limelight.profiles.ProfilesManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Adapts the bitrate setting between streams from how many frames the network lost. A number of
 * streams in a row that lose too many frames lower it for the next connection, by more when the
 * last of them lost a lot; the same number of
 * clean streams in a row raise it, also past the bitrate the user last chose, up to twice that
 * bitrate. The user chooses that number in settings.
 *
 * A stream only counts as clean when the network actually carried close to the bitrate for a
 * while: a still screen sends little data, so it proves nothing about higher bitrates. A decoder
 * crash lowers the bitrate at once.
 *
 * A bitrate that lost frames or crashed the decoder becomes a ceiling: clean streams stop one step
 * below it instead of climbing back into it, which would loop between rising and failing. Above
 * the chosen bitrate a lowering only goes back one step, to the last bitrate that held. A ceiling
 * from lost frames is tried again after some clean streams, as the network can get better, and
 * each try that fails waits twice as long for the next; one from a decoder crash stays, as the
 * decoder will not.
 *
 * The adaptation changes the bitrate setting itself, so the settings show what the next stream
 * will use. A bitrate the user picks by hand becomes the new starting point.
 */
public final class AdaptiveBitrate {
    /** The bitrate the adaptation last saved; a different setting means the user picked one. */
    static final String KBPS_PREF = "auto_bitrate_kbps";
    /** The bitrate the user last picked by hand, which sets how high the adaptation can go. */
    static final String BASE_PREF = "auto_bitrate_base_kbps";
    static final String CLEAN_STREAK_PREF = "auto_bitrate_clean_streak";
    static final String LOSSY_STREAK_PREF = "auto_bitrate_lossy_streak";
    /** The lowest bitrate that lost frames, which clean streams stay below for a while; 0 for none. */
    static final String LOSS_CEILING_PREF = "auto_bitrate_loss_ceiling_kbps";
    /** The lowest bitrate that crashed the decoder, which clean streams stay below; 0 for none. */
    static final String CRASH_CEILING_PREF = "auto_bitrate_crash_ceiling_kbps";
    static final String CLEAN_BELOW_CEILING_PREF = "auto_bitrate_clean_below_ceiling";
    static final String FAILED_TRIES_PREF = "auto_bitrate_failed_tries";
    /** How many streams in a row, clean or lossy, change the bitrate; chosen in settings. */
    static final String STREAMS_TO_CHANGE_PREF = "list_auto_bitrate_streams";
    static final int DEFAULT_STREAMS_TO_CHANGE = 2;

    /**
     * The measurement starts this long after the stream does: frames lost while the connection
     * settles say nothing about the network.
     */
    public static final long WARMUP_MS = 10000;
    /** Shorter measurements say too little about the network. */
    static final long MIN_DURATION_MS = 30000;
    /**
     * The host sends frames only when the picture changes, so a still screen sends few. Fewer
     * frames than this make a single lost frame weigh too much.
     */
    static final int MIN_FRAMES = 300;
    /**
     * A second counts as loaded when the video data received reaches this share of the bitrate.
     * The bitrate includes error correction, which the video data does not, so a fully used
     * bitrate shows as somewhat less than all of it.
     */
    public static final double LOADED_SHARE = 0.5;
    /** Seconds near the bitrate a clean stream needs before it can raise the bitrate. */
    static final int MIN_LOADED_SECONDS = 10;
    /** Losing more than this share of frames counts as a lossy stream. */
    static final double LOSSY = 0.02;
    /** Losing less than this share counts as a clean stream. */
    static final double CLEAN = 0.005;
    /** Losing more than this share of frames lowers the bitrate by the bigger step. */
    static final double HEAVY_LOSS = 0.05;
    static final double STEP_DOWN = 0.8;
    static final double BIG_STEP_DOWN = 0.65;
    static final double STEP_UP = 1.15;
    static final int MIN_KBPS = 500;
    static final int MAX_KBPS = 300000;
    /** Clean streams can raise the bitrate up to this many times the chosen one. */
    static final int ABOVE_CHOSEN_FACTOR = 2;
    /**
     * Clean streams below a ceiling from lost frames, as a multiple of the streams that change the
     * bitrate, before that ceiling is first tried again. Each try that loses frames again doubles
     * the wait, up to MAX_RETRY_DOUBLINGS times; a try that holds forgets the ceiling.
     */
    static final int RETRY_CEILING_FACTOR = 2;
    static final int MAX_RETRY_DOUBLINGS = 3;

    static final class State {
        final int kbps;
        final int cleanStreak;
        final int lossyStreak;
        final int lossCeilingKbps;
        final int crashCeilingKbps;
        /**
         * Clean streams at the step right below the loss ceiling. Unlike the clean streak, a stream
         * with some loss does not reset it: only a lossy one does.
         */
        final int cleanBelowCeiling;
        /** Tries of the loss ceiling in a row that lost frames again. */
        final int failedTries;

        State(int kbps, int cleanStreak, int lossyStreak, int lossCeilingKbps, int crashCeilingKbps,
              int cleanBelowCeiling, int failedTries) {
            this.kbps = kbps;
            this.cleanStreak = cleanStreak;
            this.lossyStreak = lossyStreak;
            this.lossCeilingKbps = lossCeilingKbps;
            this.crashCeilingKbps = crashCeilingKbps;
            this.cleanBelowCeiling = cleanBelowCeiling;
            this.failedTries = failedTries;
        }

        State(int kbps, int cleanStreak, int lossyStreak, int lossCeilingKbps, int crashCeilingKbps) {
            this(kbps, cleanStreak, lossyStreak, lossCeilingKbps, crashCeilingKbps, 0, 0);
        }

        State(int kbps, int cleanStreak, int lossyStreak) {
            this(kbps, cleanStreak, lossyStreak, 0, 0);
        }

        State withStreaks(int clean, int lossy) {
            return new State(kbps, clean, lossy, lossCeilingKbps, crashCeilingKbps, cleanBelowCeiling, failedTries);
        }

        /** Whether this bitrate is a try of the loss ceiling, not yet proven either way. */
        boolean tryingCeiling() {
            return lossCeilingKbps > 0 && kbps >= lossCeilingKbps;
        }
    }

    private AdaptiveBitrate() {}

    /** Whether a measurement is long enough, and brought enough frames, to say anything. */
    public static boolean counts(long durationMs, int totalFrames) {
        return durationMs >= MIN_DURATION_MS && totalFrames >= MIN_FRAMES;
    }

    /** Whether a stream that lost lostFrames of totalFrames counts as lossy. */
    public static boolean isLossy(int totalFrames, int lostFrames) {
        return totalFrames > 0 && (double) lostFrames / totalFrames > LOSSY;
    }

    /** The shortest stream that can count, warmup included. */
    public static long minStreamMs() {
        return WARMUP_MS + MIN_DURATION_MS;
    }

    /** Clean streams below the loss ceiling before trying it again, after failedTries failed tries. */
    static int retryWait(int streamsToChange, int failedTries) {
        return (streamsToChange * RETRY_CEILING_FACTOR) << Math.min(failedTries, MAX_RETRY_DOUBLINGS);
    }

    /** The next bitrate, streaks and ceilings after a stream that used before.kbps. */
    static State next(State before, int chosenKbps, int streamsToChange, long durationMs,
                      int totalFrames, int lostFrames, int loadedSeconds) {
        if (!counts(durationMs, totalFrames)) {
            return before;
        }

        double loss = (double) lostFrames / totalFrames;
        if (loss > LOSSY) {
            int lossy = before.lossyStreak + 1;
            if (lossy < streamsToChange || before.kbps <= MIN_KBPS) {
                // The network is not getting better: start the wait for a new try over
                return new State(before.kbps, 0, lossy, before.lossCeilingKbps, before.crashCeilingKbps,
                        0, before.failedTries);
            }
            // This bitrate does not hold: stay below it from now on. A failed try waits longer next time
            int failedTries = before.tryingCeiling() ? before.failedTries + 1 : 0;
            return new State(lower(before.kbps, chosenKbps, loss > HEAVY_LOSS ? BIG_STEP_DOWN : STEP_DOWN),
                    0, 0, before.kbps, before.crashCeilingKbps, 0, failedTries);
        }
        if (loss >= CLEAN) {
            // Some loss, but not enough to act on: wait for a clearer stream either way. It does not
            // undo the clean streams below the ceiling, or one so-so stream would put off the next try
            return before.withStreaks(0, 0);
        }
        if (loadedSeconds < MIN_LOADED_SECONDS) {
            // Clean, but the network barely carried any data: it proves nothing either way
            return before;
        }

        int clean = before.cleanStreak + 1;
        int lossCeiling = before.lossCeilingKbps;
        int cleanBelowCeiling = before.cleanBelowCeiling;
        int failedTries = before.failedTries;
        if (before.tryingCeiling()) {
            if (clean >= streamsToChange) {
                // The bitrate that lost frames holds now: forget it
                lossCeiling = 0;
                cleanBelowCeiling = 0;
                failedTries = 0;
            }
        }
        else if (lossCeiling > 0) {
            cleanBelowCeiling++;
        }

        int maxKbps = maxKbps(chosenKbps);
        if (clean < streamsToChange || before.kbps >= maxKbps) {
            return new State(before.kbps, clean, 0, lossCeiling, before.crashCeilingKbps, cleanBelowCeiling, failedTries);
        }
        int higher = Math.min(maxKbps, raise(before.kbps));
        if (before.crashCeilingKbps > 0 && higher >= before.crashCeilingKbps) {
            // The decoder crashed there: this is as high as it goes
            return new State(before.kbps, clean, 0, lossCeiling, before.crashCeilingKbps, cleanBelowCeiling, failedTries);
        }
        if (lossCeiling > 0 && higher >= lossCeiling) {
            if (cleanBelowCeiling < retryWait(streamsToChange, failedTries)) {
                // The next step lost frames before: keep the one that holds
                return new State(before.kbps, clean, 0, lossCeiling, before.crashCeilingKbps, cleanBelowCeiling, failedTries);
            }
            // Clean for long enough that the network may carry it now: try it again, keeping the
            // ceiling until the try proves itself
            return new State(higher, 0, 0, lossCeiling, before.crashCeilingKbps, 0, failedTries);
        }
        // The wait for a try counts only streams at the step right below the ceiling
        return new State(higher, 0, 0, lossCeiling, before.crashCeilingKbps, 0, failedTries);
    }

    /** One step up from kbps, before any limit. */
    static int raise(int kbps) {
        return Math.max(kbps + 1000, roundDownToMbps((int) (kbps * STEP_UP)));
    }

    /**
     * One step down. Above the chosen bitrate this undoes the last raise, back to the bitrate that
     * held before it, never below the chosen one.
     */
    static int lower(int currentKbps, int chosenKbps, double step) {
        if (currentKbps > chosenKbps) {
            int held = chosenKbps;
            while (raise(held) < currentKbps) {
                held = raise(held);
            }
            return held;
        }
        int lower = Math.max(MIN_KBPS, roundDownToMbps((int) (currentKbps * step)));
        return Math.min(currentKbps, lower);
    }

    /** The highest bitrate clean streams can reach from the chosen one. */
    static int maxKbps(int chosenKbps) {
        return Math.max(chosenKbps, Math.min(MAX_KBPS, chosenKbps * ABOVE_CHOSEN_FACTOR));
    }

    private static int roundDownToMbps(int kbps) {
        return kbps >= 1000 ? kbps / 1000 * 1000 : kbps;
    }

    static int streamsToChange(SharedPreferences prefs) {
        try {
            return Math.max(1, Integer.parseInt(prefs.getString(STREAMS_TO_CHANGE_PREF,
                    String.valueOf(DEFAULT_STREAMS_TO_CHANGE))));
        } catch (NumberFormatException | ClassCastException e) {
            return DEFAULT_STREAMS_TO_CHANGE;
        }
    }

    /** Reads a number saved as any type: a profile's JSON brings numbers back as Doubles. */
    static int readInt(SharedPreferences prefs, String key, int defaultValue) {
        Object value = prefs.getAll().get(key);
        return value instanceof Number ? ((Number) value).intValue() : defaultValue;
    }

    /** The saved adaptation: the chosen bitrate and the state the next stream starts from. */
    private static final class Saved {
        final int chosenKbps;
        final State state;

        Saved(Context context, int usedKbps) {
            SharedPreferences overlay = ProfilesManager.getInstance().getOverlayingSharedPreferences(context);
            int currentKbps = readInt(overlay, PreferenceConfiguration.BITRATE_PREF_STRING, usedKbps);
            if (readInt(overlay, KBPS_PREF, -1) == currentKbps) {
                chosenKbps = readInt(overlay, BASE_PREF, currentKbps);
                state = new State(currentKbps,
                        readInt(overlay, CLEAN_STREAK_PREF, 0),
                        readInt(overlay, LOSSY_STREAK_PREF, 0),
                        readInt(overlay, LOSS_CEILING_PREF, 0),
                        readInt(overlay, CRASH_CEILING_PREF, 0),
                        readInt(overlay, CLEAN_BELOW_CEILING_PREF, 0),
                        readInt(overlay, FAILED_TRIES_PREF, 0));
            }
            else {
                // The user picked this bitrate by hand: it is the new starting point, with no ceilings
                chosenKbps = currentKbps;
                state = new State(currentKbps, 0, 0);
            }
        }
    }

    /** Saves the bitrate setting and the adaptation, in the active profile when there is one. */
    private static void save(Context context, int chosenKbps, State state, boolean now) {
        SharedPreferences prefs = ProfilesManager.getInstance().getActivePreferences(context);
        if (prefs == null) {
            prefs = PreferenceManager.getDefaultSharedPreferences(context);
        }
        SharedPreferences.Editor editor = prefs.edit()
                .putInt(PreferenceConfiguration.BITRATE_PREF_STRING, state.kbps)
                .putInt(KBPS_PREF, state.kbps)
                .putInt(BASE_PREF, chosenKbps)
                .putInt(CLEAN_STREAK_PREF, state.cleanStreak)
                .putInt(LOSSY_STREAK_PREF, state.lossyStreak)
                .putInt(LOSS_CEILING_PREF, state.lossCeilingKbps)
                .putInt(CRASH_CEILING_PREF, state.crashCeilingKbps)
                .putInt(CLEAN_BELOW_CEILING_PREF, state.cleanBelowCeiling)
                .putInt(FAILED_TRIES_PREF, state.failedTries);
        if (now) {
            editor.commit();
        }
        else {
            editor.apply();
        }
    }

    /**
     * Records how a stream went and saves the bitrate setting for the next one. usedKbps is the
     * bitrate the stream used, for when no bitrate is saved yet; loadedSeconds counts the seconds
     * the network carried close to it. Returns the new bitrate when it changed, otherwise 0.
     */
    public static int record(Context context, int usedKbps, long durationMs, int totalFrames,
                             int lostFrames, int loadedSeconds) {
        Saved saved = new Saved(context, usedKbps);
        State state = next(saved.state, saved.chosenKbps,
                streamsToChange(ProfilesManager.getInstance().getOverlayingSharedPreferences(context)),
                durationMs, totalFrames, lostFrames, loadedSeconds);
        save(context, saved.chosenKbps, state, false);
        return state.kbps != saved.state.kbps ? state.kbps : 0;
    }

    /**
     * The video decoder crashed: lower the bitrate for the next stream at once, whatever the
     * streaks say. Saves before returning, as the app is about to go down. Returns the new bitrate.
     */
    public static int recordDecoderCrash(Context context, int usedKbps) {
        Saved saved = new Saved(context, usedKbps);
        int crashed = saved.state.kbps;
        int ceiling = saved.state.crashCeilingKbps > 0 ? Math.min(saved.state.crashCeilingKbps, crashed) : crashed;
        State state = new State(lower(crashed, saved.chosenKbps, STEP_DOWN), 0, 0,
                saved.state.lossCeilingKbps, ceiling, saved.state.cleanBelowCeiling, saved.state.failedTries);
        save(context, saved.chosenKbps, state, true);
        return state.kbps;
    }

    /** Where the adaptation stands, for the settings and the messages after a stream. */
    public static final class Status {
        public final int chosenKbps;
        public final int kbps;
        public final int cleanStreak;
        public final int lossyStreak;
        public final int streamsToChange;
        public final int lossCeilingKbps;
        public final int crashCeilingKbps;
        /** Whether this bitrate is a new try of the loss ceiling. */
        public final boolean tryingCeiling;
        /**
         * Clean streams still needed before the loss ceiling is tried again, when the bitrate
         * waits right below it; otherwise 0.
         */
        public final int streamsToRetry;
        /** The bitrate the next lowering goes to. */
        public final int lowerKbps;

        Status(int chosenKbps, State state, int streamsToChange) {
            this.chosenKbps = chosenKbps;
            this.kbps = state.kbps;
            this.cleanStreak = state.cleanStreak;
            this.lossyStreak = state.lossyStreak;
            this.streamsToChange = streamsToChange;
            this.lossCeilingKbps = state.lossCeilingKbps;
            this.crashCeilingKbps = state.crashCeilingKbps;
            this.tryingCeiling = state.tryingCeiling();
            this.lowerKbps = lower(state.kbps, chosenKbps, STEP_DOWN);

            int higher = Math.min(maxKbps(chosenKbps), raise(state.kbps));
            boolean waitsBelowCeiling = state.lossCeilingKbps > 0 && !tryingCeiling
                    && state.kbps < maxKbps(chosenKbps) && higher >= state.lossCeilingKbps
                    && (state.crashCeilingKbps == 0 || higher < state.crashCeilingKbps);
            this.streamsToRetry = waitsBelowCeiling
                    ? Math.max(1, Math.max(retryWait(streamsToChange, state.failedTries) - state.cleanBelowCeiling,
                            streamsToChange - state.cleanStreak))
                    : 0;
        }

        /** Whether starting over would change anything. */
        public boolean canReset() {
            return kbps != chosenKbps || lossCeilingKbps > 0 || crashCeilingKbps > 0
                    || cleanStreak > 0 || lossyStreak > 0;
        }
    }

    /** The adaptation as the next stream will find it; fallbackKbps is used when no bitrate is saved. */
    public static Status status(Context context, int fallbackKbps) {
        Saved saved = new Saved(context, fallbackKbps);
        return new Status(saved.chosenKbps, saved.state,
                streamsToChange(ProfilesManager.getInstance().getOverlayingSharedPreferences(context)));
    }

    /** Goes back to the chosen bitrate and forgets the ceilings and streaks. Returns that bitrate. */
    public static int reset(Context context, int fallbackKbps) {
        Saved saved = new Saved(context, fallbackKbps);
        save(context, saved.chosenKbps, new State(saved.chosenKbps, 0, 0), true);
        return saved.chosenKbps;
    }

    /** A bitrate in Mbps, without a decimal when it is a whole number. */
    public static String formatMbps(int kbps) {
        return kbps % 1000 == 0
                ? String.valueOf(kbps / 1000)
                : String.format(Locale.getDefault(), "%.1f", kbps / 1000.0);
    }

    /** One line per fact about where the adaptation stands, for the settings. */
    public static String describe(Context context, int fallbackKbps) {
        Status s = status(context, fallbackKbps);
        List<String> lines = new ArrayList<>();
        lines.add(s.kbps == s.chosenKbps
                ? context.getString(R.string.auto_bitrate_status_at_chosen, formatMbps(s.kbps))
                : context.getString(R.string.auto_bitrate_status_adapted, formatMbps(s.kbps), formatMbps(s.chosenKbps)));
        if (s.tryingCeiling) {
            lines.add(context.getString(R.string.auto_bitrate_status_trying, formatMbps(s.kbps)));
        }
        else if (s.lossCeilingKbps > 0) {
            lines.add(s.streamsToRetry > 0
                    ? context.getString(R.string.auto_bitrate_status_loss_ceiling_retry,
                            formatMbps(s.lossCeilingKbps), s.streamsToRetry)
                    : context.getString(R.string.auto_bitrate_status_loss_ceiling, formatMbps(s.lossCeilingKbps)));
        }
        if (s.crashCeilingKbps > 0) {
            lines.add(context.getString(R.string.auto_bitrate_status_crash_ceiling, formatMbps(s.crashCeilingKbps)));
        }
        if (s.lossyStreak > 0) {
            lines.add(context.getString(R.string.auto_bitrate_status_lossy_streak, s.lossyStreak, s.streamsToChange));
        }
        else if (s.cleanStreak > 0 && s.cleanStreak < s.streamsToChange) {
            lines.add(context.getString(R.string.auto_bitrate_status_clean_streak, s.cleanStreak, s.streamsToChange));
        }
        return TextUtils.join("\n", lines);
    }
}
