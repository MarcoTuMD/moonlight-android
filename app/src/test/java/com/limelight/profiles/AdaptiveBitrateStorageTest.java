package com.limelight.profiles;

import static org.junit.Assert.assertEquals;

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

    @Test
    public void off_streamsAtTheChosenBitrate() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).apply();
        AdaptiveBitrate.record(context, 40000, 40000, 60000, 10000, 500);
        assertEquals(40000, PreferenceConfiguration.readPreferences(context).bitrate);
    }

    @Test
    public void lossyStream_lowersTheNextStreamButNotTheSetting() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).apply();
        assertEquals(32000, AdaptiveBitrate.record(context, 40000, 40000, 60000, 10000, 500));

        PreferenceConfiguration config = PreferenceConfiguration.readPreferences(context);
        assertEquals(32000, config.bitrate);
        assertEquals(40000, config.chosenBitrate);
        assertEquals(40000, base.getInt("seekbar_bitrate_kbps", 0));
    }

    @Test
    public void cleanStreams_streamAboveTheChosenBitrate() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).apply();
        AdaptiveBitrate.record(context, 40000, 40000, 60000, 10000, 0);
        assertEquals(46000, AdaptiveBitrate.record(context, 40000, 40000, 60000, 10000, 0));

        PreferenceConfiguration config = PreferenceConfiguration.readPreferences(context);
        assertEquals(46000, config.bitrate);
        assertEquals(40000, config.chosenBitrate);
    }

    @Test
    public void changingTheChosenBitrate_startsOver() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).apply();
        AdaptiveBitrate.record(context, 40000, 40000, 60000, 10000, 500);
        base.edit().putInt("seekbar_bitrate_kbps", 60000).apply();
        assertEquals(60000, PreferenceConfiguration.readPreferences(context).bitrate);
    }

    @Test
    public void activeProfile_keepsItsOwnAdaptedBitrate() {
        base.edit().putInt("seekbar_bitrate_kbps", 40000).putBoolean("checkbox_auto_bitrate", true).apply();
        Map<String, Object> options = new HashMap<>();
        options.put("seekbar_bitrate_kbps", 80000.0);
        options.put("checkbox_auto_bitrate", true);
        SettingsProfile profile = new SettingsProfile(UUID.randomUUID(), "4K", 0, 0, options);
        ProfilesManager pm = ProfilesManager.getInstance();
        pm.add(profile);
        pm.setActive(profile.getUuid());

        assertEquals(64000, AdaptiveBitrate.record(context, 80000, 80000, 60000, 10000, 500));
        assertEquals(64000, PreferenceConfiguration.readPreferences(context).bitrate);

        // The default settings did not take the profile's adapted bitrate
        pm.setActive(null);
        assertEquals(40000, PreferenceConfiguration.readPreferences(context).bitrate);
    }
}
