/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.preferences;

import android.content.ContentResolver;
import android.provider.Settings;

import androidx.preference.PreferenceDataStore;

/** Keeps the value of a preference in Settings.Global. */
public class GlobalSettingsStore extends PreferenceDataStore {

    private final ContentResolver mContentResolver;

    public GlobalSettingsStore(ContentResolver contentResolver) {
        mContentResolver = contentResolver;
    }

    @Override
    public int getInt(String key, int defValue) {
        return Settings.Global.getInt(mContentResolver, key, defValue);
    }

    @Override
    public String getString(String key, String defValue) {
        final String result = Settings.Global.getString(mContentResolver, key);
        return result == null ? defValue : result;
    }

    @Override
    public void putInt(String key, int value) {
        Settings.Global.putInt(mContentResolver, key, value);
    }

    @Override
    public void putString(String key, String value) {
        Settings.Global.putString(mContentResolver, key, value);
    }
}
