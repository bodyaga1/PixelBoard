/**
 * PixelBoard - Gboard Enhancement Mod
 *
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.settings;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Settings for the keyboard header style: suggestion dividers, rounded top corners,
 * toolbar plates and the right-button plate. Everything is enabled by default.
 */
public final class GboardKeyboardStyleSettings {
    public static final String PREF_KEY_HIDE_DIVIDERS = "style_hide_dividers";
    public static final String PREF_KEY_ROUND_TOP = "style_round_top";
    public static final String PREF_KEY_TOOLBAR_PLATES = "style_toolbar_plates";
    public static final String PREF_KEY_RIGHT_BUTTON_PLATE = "style_right_button_plate";
    public static final boolean DEFAULT_ENABLED = true;

    private static final String[] KEYS = {
        PREF_KEY_HIDE_DIVIDERS, PREF_KEY_ROUND_TOP,
        PREF_KEY_TOOLBAR_PLATES, PREF_KEY_RIGHT_BUTTON_PLATE
    };

    private static final boolean[] cache = new boolean[KEYS.length];
    private static final boolean[] cached = new boolean[KEYS.length];

    private GboardKeyboardStyleSettings() {
    }

    public static SharedPreferences preferences(Context context) {
        return GboardPatchesSettings.preferences(context);
    }

    public static boolean read(SharedPreferences preferences, String key) {
        if (preferences == null) {
            return DEFAULT_ENABLED;
        }
        return preferences.getBoolean(key, DEFAULT_ENABLED);
    }

    public static boolean isEnabled(Context context, String key) {
        int index = indexOf(key);
        synchronized (cache) {
            if (index >= 0 && cached[index]) {
                return cache[index];
            }
        }
        if (context == null) {
            return DEFAULT_ENABLED;
        }
        try {
            boolean value = read(preferences(context), key);
            if (index >= 0) {
                synchronized (cache) {
                    cache[index] = value;
                    cached[index] = true;
                }
            }
            return value;
        } catch (Throwable throwable) {
            return DEFAULT_ENABLED;
        }
    }

    public static void invalidateCache() {
        synchronized (cache) {
            java.util.Arrays.fill(cached, false);
        }
    }

    public static boolean write(SharedPreferences preferences, String key, boolean enabled) {
        if (preferences == null) {
            return false;
        }
        invalidateCache();
        return preferences.edit().putBoolean(key, enabled).commit();
    }

    private static int indexOf(String key) {
        for (int i = 0; i < KEYS.length; i++) {
            if (KEYS[i].equals(key)) {
                return i;
            }
        }
        return -1;
    }
}
