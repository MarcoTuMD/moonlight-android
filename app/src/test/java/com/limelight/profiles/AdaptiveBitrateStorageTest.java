package com.limelight.profiles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.limelight.TestLogSuppressor;
import com.limelight.preferences.AdaptiveBitrate;
import com.limelight.preferences.PreferenceConfiguration;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Config(sdk = {33}, shadows = {com.limelight.shadows.ShadowMoonBridge.class, com.limelight.shadows.ShadowGameManager.class})
@RunWith(RobolectricTestRunner.class)
public class AdaptiveBitrateStorageTest {
    private Context context;
    private SharedPreferences base;

    @BeforeClass
    public static void suppressLogs() {
        TestLogSuppressor.install();
    }

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        ProfilesManager.instance = null;
        File profiles = new File(context.getFilesDir(), "profiles");
        File[] files = profiles.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        base = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context);
        base.edit().clear().apply();
        ProfilesManager.getInstance().load(context);
    }

    private int bitrate() {
        return PreferenceConfiguration.readPreferences(context).bitrate;
    }

    @Test
    public void lossyStream_lowersTheBitrateSetting() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).putString("list_auto_bitrate_streams", "1").apply();
        assertEquals(32000, AdaptiveBitrate.record(context, 40000, 60000, 10000, 500, 60));

        assertEquals(32000, base.getInt("seekbar_bitrate_kbps", 0));
        assertEquals(32000, bitrate());
    }

    @Test
    public void cleanStreams_raisePastThePickedBitrateUpToTwiceIt() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).apply();
        for (int i = 0; i < 20; i++) {
            AdaptiveBitrate.record(context, bitrate(), 60000, 10000, 0, 60);
        }
        assertEquals(80000, bitrate());
    }

    @Test
    public void pickingABitrateByHand_startsOverFromIt() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).apply();
        AdaptiveBitrate.record(context, 40000, 60000, 10000, 0, 60);
        assertEquals(46000, AdaptiveBitrate.record(context, 40000, 60000, 10000, 0, 60));

        // The user picks 20 Mbps: the next raise needs two new clean streams and stops at 40
        base.edit().putInt("seekbar_bitrate_kbps", 20000).apply();
        assertEquals(0, AdaptiveBitrate.record(context, 20000, 60000, 10000, 0, 60));
        assertEquals(23000, AdaptiveBitrate.record(context, 20000, 60000, 10000, 0, 60));
        for (int i = 0; i < 20; i++) {
            AdaptiveBitrate.record(context, bitrate(), 60000, 10000, 0, 60);
        }
        assertEquals(40000, bitrate());
    }

    @Test
    public void noBitrateSavedYet_startsFromTheOneTheStreamUsed() {
        base.edit().putBoolean("checkbox_auto_bitrate", true).putString("list_auto_bitrate_streams", "1").apply();
        assertEquals(8000, AdaptiveBitrate.record(context, 10000, 60000, 10000, 500, 60));
        assertEquals(8000, bitrate());
    }

    @Test
    public void activeProfile_keepsItsOwnBitrate() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).putString("list_auto_bitrate_streams", "1").apply();
        Map<String, Object> options = new HashMap<>();
        // Numbers come back from the profile's JSON as Doubles
        options.put("seekbar_bitrate_kbps", 80000.0);
        options.put("checkbox_auto_bitrate", true);
        SettingsProfile profile = new SettingsProfile(UUID.randomUUID(), "4K", 0, 0, options);
        ProfilesManager pm = ProfilesManager.getInstance();
        pm.add(profile);
        pm.setActive(profile.getUuid());

        assertEquals(64000, AdaptiveBitrate.record(context, 80000, 60000, 10000, 500, 60));
        assertEquals(64000, bitrate());

        // The default settings did not change
        pm.setActive(null);
        assertEquals(40000, bitrate());
    }

    @Test
    public void streamsToChange_comesFromTheSetting() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true)
                .putString("list_auto_bitrate_streams", "1").apply();
        assertEquals(46000, AdaptiveBitrate.record(context, 40000, 60000, 10000, 0, 60));
    }

    @Test
    public void lossyStreams_lowerAfterTwoInARowByDefault() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).apply();
        assertEquals(0, AdaptiveBitrate.record(context, 40000, 60000, 10000, 500, 60));
        assertEquals(40000, bitrate());
        assertEquals(32000, AdaptiveBitrate.record(context, 40000, 60000, 10000, 500, 60));
        assertEquals(32000, bitrate());
    }

    @Test
    public void decoderCrash_lowersAtOnceAndSavesRightAway() {
        base.edit().putInt("seekbar_bitrate_kbps", 80000).putBoolean("checkbox_auto_bitrate", true)
                .putString("list_auto_bitrate_streams", "1").apply();
        // Two clean streams took it to 105 Mbps
        AdaptiveBitrate.record(context, 80000, 60000, 10000, 0, 60);
        AdaptiveBitrate.record(context, bitrate(), 60000, 10000, 0, 60);
        assertEquals(105000, bitrate());

        // One step back, to the bitrate that held
        assertEquals(92000, AdaptiveBitrate.recordDecoderCrash(context, 105000));
        assertEquals(92000, bitrate());
        // Clean streams no longer climb back to the bitrate that crashed
        for (int i = 0; i < 20; i++) {
            AdaptiveBitrate.record(context, bitrate(), 60000, 10000, 0, 60);
        }
        assertEquals(92000, bitrate());

        assertEquals(80000, AdaptiveBitrate.recordDecoderCrash(context, 92000));
        // Back at the chosen bitrate, a crash takes a fifth off
        assertEquals(64000, AdaptiveBitrate.recordDecoderCrash(context, 80000));
    }

    @Test
    public void risingAndLosing_settlesInsteadOfLooping() {
        base.edit().putInt("seekbar_bitrate_kbps", 80000).putBoolean("checkbox_auto_bitrate", true)
                .putString("list_auto_bitrate_streams", "1").apply();
        // The network holds 92 Mbps but not 105
        int lowered = 0;
        for (int i = 0; i < 30; i++) {
            int lost = bitrate() >= 105000 ? 500 : 0;
            if (AdaptiveBitrate.record(context, bitrate(), 60000, 10000, lost, 60) > 0 && lost > 0) {
                lowered++;
            }
            if (i > 2) {
                assertEquals("stream " + i, true, bitrate() >= 92000);
            }
        }
        // Once on the way up, then a try of 105 after 2, 4 and 8 clean streams at 92
        assertEquals(4, lowered);
    }

    @Test
    public void pickingABitrateByHand_clearsTheCeilings() {
        base.edit().putInt("seekbar_bitrate_kbps", 80000).putBoolean("checkbox_auto_bitrate", true)
                .putString("list_auto_bitrate_streams", "1").apply();
        AdaptiveBitrate.recordDecoderCrash(context, 80000);
        assertEquals(64000, bitrate());

        base.edit().putInt("seekbar_bitrate_kbps", 80000).apply();
        assertEquals(92000, AdaptiveBitrate.record(context, 80000, 60000, 10000, 0, 60));
    }

    private void streamsOfOne(int kbps) {
        base.edit().putInt("seekbar_bitrate_kbps", kbps).putBoolean("checkbox_auto_bitrate", true)
                .putString("list_auto_bitrate_streams", "1").apply();
    }

    private void clean() {
        AdaptiveBitrate.record(context, bitrate(), 60000, 10000, 0, 60);
    }

    private void lossy() {
        AdaptiveBitrate.record(context, bitrate(), 60000, 10000, 500, 60);
    }

    private String describe() {
        return AdaptiveBitrate.describe(context, bitrate());
    }

    @Test
    public void status_showsTheChosenAndTheAdaptedBitrate() {
        streamsOfOne(40000);
        AdaptiveBitrate.Status s = AdaptiveBitrate.status(context, 40000);
        assertEquals(40000, s.kbps);
        assertFalse(s.canReset());
        assertEquals("Next stream: 40 Mbps, the bitrate you chose", describe());

        clean();
        s = AdaptiveBitrate.status(context, 40000);
        assertEquals(46000, s.kbps);
        assertEquals(40000, s.chosenKbps);
        assertTrue(s.canReset());
        assertEquals("Next stream: 46 Mbps (you chose 40 Mbps)", describe());
    }

    @Test
    public void status_countsTheCleanStreamsBeforeTheNextTry() {
        streamsOfOne(80000);
        clean();
        clean();
        lossy();
        assertEquals(92000, bitrate());
        assertEquals(2, AdaptiveBitrate.status(context, 0).streamsToRetry);
        assertTrue(describe(), describe().contains("Limit: 105 Mbps, which lost frames. Clean streams before trying it again: 2"));

        clean();
        assertEquals(1, AdaptiveBitrate.status(context, 0).streamsToRetry);
        clean();
        assertEquals(105000, bitrate());
        assertTrue(AdaptiveBitrate.status(context, 0).tryingCeiling);
        assertTrue(describe(), describe().contains("Trying 105 Mbps again, which lost frames before"));
    }

    @Test
    public void status_showsALimitFromADecoderCrash() {
        streamsOfOne(80000);
        AdaptiveBitrate.recordDecoderCrash(context, 80000);
        assertTrue(describe(), describe().contains("Limit: 80 Mbps, where the video decoder crashed"));
    }

    @Test
    public void status_showsALossyStreakOnItsWayDown() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).apply();
        lossy();
        AdaptiveBitrate.Status s = AdaptiveBitrate.status(context, 0);
        assertEquals(1, s.lossyStreak);
        assertEquals(2, s.streamsToChange);
        assertEquals(32000, s.lowerKbps);
        assertTrue(describe(), describe().contains("Streams in a row with loss: 1 of the 2 that lower the bitrate"));
    }

    @Test
    public void reset_goesBackToTheChosenBitrateAndForgetsTheLimits() {
        streamsOfOne(80000);
        clean();
        clean();
        lossy();
        AdaptiveBitrate.recordDecoderCrash(context, 92000);
        assertEquals(80000, bitrate());

        assertEquals(80000, AdaptiveBitrate.reset(context, 0));
        assertEquals(80000, bitrate());
        assertFalse(AdaptiveBitrate.status(context, 0).canReset());
        // Nothing holds it below 105 any more
        clean();
        clean();
        assertEquals(105000, bitrate());
    }

    @Test
    public void lossyAndMbps_helpers() {
        assertTrue(AdaptiveBitrate.isLossy(10000, 300));
        assertFalse(AdaptiveBitrate.isLossy(10000, 100));
        assertFalse(AdaptiveBitrate.isLossy(0, 0));
        assertEquals("92", AdaptiveBitrate.formatMbps(92000));
    }
}
