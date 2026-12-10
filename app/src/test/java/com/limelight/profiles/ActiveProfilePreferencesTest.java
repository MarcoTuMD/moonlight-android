package com.limelight.profiles;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.limelight.TestLogSuppressor;
import com.limelight.preferences.PreferenceConfiguration;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

@Config(sdk = {33}, shadows = {com.limelight.shadows.ShadowMoonBridge.class, com.limelight.shadows.ShadowGameManager.class})
@RunWith(RobolectricTestRunner.class)
public class ActiveProfilePreferencesTest {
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
        deleteRecursively(new File(context.getFilesDir(), "profiles"));
        base = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context);
        base.edit().clear().apply();
    }

    private SettingsProfile activateProfile(Map<String, Object> options) {
        SettingsProfile profile = new SettingsProfile(UUID.randomUUID(), "TV", 0, 0, options);
        ProfilesManager pm = ProfilesManager.getInstance();
        pm.load(context);
        pm.add(profile);
        pm.setActive(profile.getUuid());
        return profile;
    }

    @Test
    public void noActiveProfile_returnsNull() {
        ProfilesManager.getInstance().load(context);
        assertNull(ProfilesManager.getInstance().getActivePreferences(context));
    }

    @Test
    public void reads_profileFirstThenDefaults() {
        base.edit().putString("list_resolution", "1920x1080").putBoolean("checkbox_enable_hdr", true).apply();
        Map<String, Object> options = new HashMap<>();
        options.put("list_resolution", "3840x2160");
        // Numbers come back from the profile's JSON as Doubles
        options.put("seekbar_bitrate_kbps", 40000.0);
        activateProfile(options);

        SharedPreferences prefs = ProfilesManager.getInstance().getActivePreferences(context);
        assertEquals("3840x2160", prefs.getString("list_resolution", null));
        assertEquals(40000, prefs.getInt("seekbar_bitrate_kbps", 0));
        assertTrue("Missing from the profile, so the default setting applies",
                prefs.getBoolean("checkbox_enable_hdr", false));
    }

    @Test
    public void writes_goToTheProfileAndReachTheStream() {
        base.edit().putString("list_resolution", "1920x1080").apply();
        Map<String, Object> options = new HashMap<>();
        options.put("list_resolution", "3840x2160");
        SettingsProfile profile = activateProfile(options);

        SharedPreferences prefs = ProfilesManager.getInstance().getActivePreferences(context);
        prefs.edit().putString("list_resolution", "2560x1440").apply();

        assertEquals("2560x1440", profile.getOptions().get("list_resolution"));
        assertEquals("The default settings are left alone", "1920x1080", base.getString("list_resolution", null));
        assertEquals("2560x1440", PreferenceConfiguration.readPreferences(context).width + "x"
                + PreferenceConfiguration.readPreferences(context).height);
    }

    @Test
    public void writes_areSavedToDisk() {
        SettingsProfile profile = activateProfile(new HashMap<>());
        ProfilesManager.getInstance().getActivePreferences(context)
                .edit().putBoolean("checkbox_enable_hdr", true).apply();

        ProfilesManager.instance = null;
        ProfilesManager fresh = ProfilesManager.getInstance();
        fresh.load(context);
        assertEquals(profile.getUuid(), fresh.getActive().getUuid());
        assertEquals(Boolean.TRUE, fresh.getActive().getOptions().get("checkbox_enable_hdr"));
    }

    @Test
    public void writes_notifyListeners() {
        activateProfile(new HashMap<>());
        SharedPreferences prefs = ProfilesManager.getInstance().getActivePreferences(context);
        List<String> changed = new ArrayList<>();
        SharedPreferences.OnSharedPreferenceChangeListener listener = (p, key) -> changed.add(key);
        prefs.registerOnSharedPreferenceChangeListener(listener);

        prefs.edit().putInt("seekbar_bitrate_kbps", 20000).apply();
        prefs.unregisterOnSharedPreferenceChangeListener(listener);
        prefs.edit().putInt("seekbar_bitrate_kbps", 30000).apply();

        assertEquals(List.of("seekbar_bitrate_kbps"), changed);
    }

    @Test
    public void remove_letsTheDefaultSettingShowThrough() {
        base.edit().putString("list_resolution", "1920x1080").apply();
        Map<String, Object> options = new HashMap<>();
        options.put("list_resolution", "3840x2160");
        activateProfile(options);

        SharedPreferences prefs = ProfilesManager.getInstance().getActivePreferences(context);
        prefs.edit().remove("list_resolution").apply();
        assertEquals("1920x1080", prefs.getString("list_resolution", null));
    }

    private void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursively(c);
                }
            }
        }
        f.delete();
    }
}
