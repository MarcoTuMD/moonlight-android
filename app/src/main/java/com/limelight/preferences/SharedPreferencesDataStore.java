package com.limelight.preferences;

import android.content.SharedPreferences;

import androidx.preference.PreferenceDataStore;

import java.util.Set;

/**
 * Lets a settings screen keep its values in any SharedPreferences, such as a profile,
 * instead of the app's default settings.
 */
public class SharedPreferencesDataStore extends PreferenceDataStore {
    private final SharedPreferences prefs;

    public SharedPreferencesDataStore(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    public SharedPreferences getPrefs() {
        return prefs;
    }

    @Override public void putString(String key, String value) { prefs.edit().putString(key, value).apply(); }
    @Override public void putStringSet(String key, Set<String> values) { prefs.edit().putStringSet(key, values).apply(); }
    @Override public void putInt(String key, int value) { prefs.edit().putInt(key, value).apply(); }
    @Override public void putBoolean(String key, boolean value) { prefs.edit().putBoolean(key, value).apply(); }
    @Override public void putFloat(String key, float value) { prefs.edit().putFloat(key, value).apply(); }
    @Override public void putLong(String key, long value) { prefs.edit().putLong(key, value).apply(); }

    @Override public String getString(String key, String defValue) { return prefs.getString(key, defValue); }
    @Override public Set<String> getStringSet(String key, Set<String> defValues) { return prefs.getStringSet(key, defValues); }
    @Override public boolean getBoolean(String key, boolean defValue) { return prefs.getBoolean(key, defValue); }
    @Override public float getFloat(String key, float defValue) { return prefs.getFloat(key, defValue); }

    // Values loaded from a profile's JSON are Doubles, so read any number
    @Override
    public int getInt(String key, int defValue) {
        Object value = prefs.getAll().get(key);
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        return defValue;
    }

    @Override
    public long getLong(String key, long defValue) {
        Object value = prefs.getAll().get(key);
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return defValue;
    }
}
