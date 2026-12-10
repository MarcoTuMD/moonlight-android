package com.limelight.preferences;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

import com.limelight.R;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A navigation entry of the settings screen. Each one shows one or more of the
 * PreferenceCategory sections defined in preferences.xml, by key.
 */
public final class SettingsGroup {
    @StringRes public final int title;
    @StringRes public final int description;
    @DrawableRes public final int icon;
    public final List<String> categoryKeys;

    private SettingsGroup(@StringRes int title, @StringRes int description, @DrawableRes int icon, String... categoryKeys) {
        this.title = title;
        this.description = description;
        this.icon = icon;
        this.categoryKeys = Collections.unmodifiableList(Arrays.asList(categoryKeys));
    }

    /** The group that also shows any top-level preference no other group claims. */
    public static final SettingsGroup ADVANCED = new SettingsGroup(
            R.string.settings_group_advanced, R.string.settings_group_advanced_desc, R.drawable.ic_settings_advanced,
            "category_advanced_settings", "category_experimental_settings", "category_custom_values",
            "category_general_settings", "category_diagnostics");

    public static final List<SettingsGroup> ALL = Collections.unmodifiableList(Arrays.asList(
            new SettingsGroup(R.string.settings_group_video, R.string.settings_group_video_desc,
                    R.drawable.ic_settings_video, "category_video_settings"),
            new SettingsGroup(R.string.settings_group_audio, R.string.settings_group_audio_desc,
                    R.drawable.ic_settings_audio, "category_audio_settings"),
            new SettingsGroup(R.string.settings_group_gamepad, R.string.settings_group_gamepad_desc,
                    R.drawable.ic_settings_gamepad, "category_gamepad_settings"),
            new SettingsGroup(R.string.settings_group_input, R.string.settings_group_input_desc,
                    R.drawable.ic_settings_keyboard, "category_input_settings", "category_keyboard_settings"),
            new SettingsGroup(R.string.settings_group_interface, R.string.settings_group_interface_desc,
                    R.drawable.ic_settings_interface, "category_ui_settings", "category_perf_monitor_settings"),
            ADVANCED,
            new SettingsGroup(R.string.settings_group_about, R.string.settings_group_about_desc,
                    R.drawable.ic_settings_about, "category_about")
    ));

    /** Whether the top-level preference with this key belongs to this group. */
    public boolean owns(String key) {
        if (key != null && categoryKeys.contains(key)) {
            return true;
        }
        // Anything not claimed by a group ends up under Advanced rather than disappearing
        return this == ADVANCED && !isClaimed(key);
    }

    private static boolean isClaimed(String key) {
        if (key == null) {
            return false;
        }
        for (SettingsGroup group : ALL) {
            if (group.categoryKeys.contains(key)) {
                return true;
            }
        }
        return false;
    }
}
