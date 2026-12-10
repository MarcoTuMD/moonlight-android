package com.limelight.profiles;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The settings as the stream sees them while a profile is active: each option comes from the
 * profile, or from the default settings when the profile does not have it. Writes go to the
 * profile and are saved right away, so the settings screen edits the active profile.
 */
public class ActiveProfilePreferences implements SharedPreferences {
    private final ProfilesManager manager;
    private final SettingsProfile profile;
    private final SharedPreferences base;
    private final List<OnSharedPreferenceChangeListener> listeners = new CopyOnWriteArrayList<>();

    ActiveProfilePreferences(ProfilesManager manager, SettingsProfile profile, SharedPreferences base) {
        this.manager = manager;
        this.profile = profile;
        this.base = base;
    }

    public SettingsProfile getProfile() {
        return profile;
    }

    private Map<String, Object> options() {
        Map<String, Object> options = profile.getOptions();
        if (options == null) {
            options = new HashMap<>();
            profile.setOptions(options);
        }
        return options;
    }

    @Override
    public Map<String, ?> getAll() {
        Map<String, Object> combined = new LinkedHashMap<>(base.getAll());
        combined.putAll(options());
        return combined;
    }

    @Override
    public String getString(String key, String defValue) {
        Object value = options().get(key);
        if (value instanceof String) {
            return (String) value;
        }
        return value == null && !options().containsKey(key) ? base.getString(key, defValue) : defValue;
    }

    @Override
    public Set<String> getStringSet(String key, Set<String> defValues) {
        Object value = options().get(key);
        // Profiles read back from JSON hold string sets as lists
        if (value instanceof Collection) {
            Set<String> set = new HashSet<>();
            for (Object item : (Collection<?>) value) {
                set.add(String.valueOf(item));
            }
            return set;
        }
        return options().containsKey(key) ? defValues : base.getStringSet(key, defValues);
    }

    // Profiles read back from JSON hold every number as a Double
    @Override
    public int getInt(String key, int defValue) {
        Object value = options().get(key);
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        return options().containsKey(key) ? defValue : base.getInt(key, defValue);
    }

    @Override
    public long getLong(String key, long defValue) {
        Object value = options().get(key);
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return options().containsKey(key) ? defValue : base.getLong(key, defValue);
    }

    @Override
    public float getFloat(String key, float defValue) {
        Object value = options().get(key);
        if (value instanceof Number) {
            return ((Number) value).floatValue();
        }
        return options().containsKey(key) ? defValue : base.getFloat(key, defValue);
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        Object value = options().get(key);
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return options().containsKey(key) ? defValue : base.getBoolean(key, defValue);
    }

    @Override
    public boolean contains(String key) {
        return options().containsKey(key) || base.contains(key);
    }

    @Override
    public Editor edit() {
        return new ProfileEditor();
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        listeners.remove(listener);
    }

    private class ProfileEditor implements Editor {
        // A null value removes the key from the profile, so the default setting shows through
        private final Map<String, Object> changes = new LinkedHashMap<>();
        private boolean clear;

        @Override public Editor putString(String key, String value) { changes.put(key, value); return this; }
        @Override public Editor putStringSet(String key, Set<String> values) {
            changes.put(key, values == null ? null : new HashSet<>(values));
            return this;
        }
        @Override public Editor putInt(String key, int value) { changes.put(key, value); return this; }
        @Override public Editor putLong(String key, long value) { changes.put(key, value); return this; }
        @Override public Editor putFloat(String key, float value) { changes.put(key, value); return this; }
        @Override public Editor putBoolean(String key, boolean value) { changes.put(key, value); return this; }
        @Override public Editor remove(String key) { changes.put(key, null); return this; }
        @Override public Editor clear() { clear = true; return this; }

        @Override
        public boolean commit() {
            return write();
        }

        @Override
        public void apply() {
            write();
        }

        private boolean write() {
            Map<String, Object> options = options();
            List<String> changedKeys = new ArrayList<>();
            if (clear) {
                changedKeys.addAll(options.keySet());
                options.clear();
            }
            for (Map.Entry<String, Object> change : changes.entrySet()) {
                if (change.getValue() == null) {
                    options.remove(change.getKey());
                } else {
                    options.put(change.getKey(), change.getValue());
                }
                changedKeys.add(change.getKey());
            }
            changes.clear();
            clear = false;

            if (changedKeys.isEmpty()) {
                return true;
            }
            profile.setModifiedUtc(System.currentTimeMillis());
            boolean saved = manager.updateAndSave(profile);
            for (String key : changedKeys) {
                for (OnSharedPreferenceChangeListener listener : listeners) {
                    listener.onSharedPreferenceChanged(ActiveProfilePreferences.this, key);
                }
            }
            return saved;
        }
    }
}
