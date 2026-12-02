/*
 * Copyright (C) 2024-2026 Lunaris AOSP
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.evolution.settings.fragments.statusbar

import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import androidx.preference.SwitchPreferenceCompat

import com.android.internal.logging.nano.MetricsProto

import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment

class DynamicIslandSettings : SettingsPreferenceFragment() {

    private lateinit var cosStyle: SwitchPreferenceCompat

    override fun onCreate(icicle: Bundle?) {
        super.onCreate(icicle)
        addPreferencesFromResource(R.xml.dynamic_island_settings)

        // The island part of ColorOS experience, so both pages switch the same setting.
        cosStyle = findPreference(KEY_COS_ISLAND)!!
        cosStyle.setOnPreferenceChangeListener { _, newValue ->
            Settings.Secure.putIntForUser(
                requireContext().contentResolver,
                KEY_COS_ISLAND,
                if (newValue == true) 1 else 0,
                UserHandle.USER_CURRENT,
            )
            true
        }
    }

    override fun onResume() {
        super.onResume()
        cosStyle.isChecked = readCosIsland()
    }

    // The part if it was set, else the ColorOS master switch if it was set, else on. This is the
    // order SystemUI reads it in.
    private fun readCosIsland(): Boolean {
        val resolver = requireContext().contentResolver
        val own =
            Settings.Secure.getIntForUser(resolver, KEY_COS_ISLAND, UNSET, UserHandle.USER_CURRENT)
        if (own != UNSET) return own == 1
        val all =
            Settings.Secure.getIntForUser(resolver, KEY_COS_MASTER, UNSET, UserHandle.USER_CURRENT)
        if (all != UNSET) return all == 1
        return true
    }

    private companion object {
        const val KEY_COS_ISLAND = "cos_island"
        const val KEY_COS_MASTER = "cos_experience"
        const val UNSET = -1
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.VIEW_UNKNOWN
}
