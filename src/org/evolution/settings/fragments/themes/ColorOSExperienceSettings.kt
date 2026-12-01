/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */
package org.evolution.settings.fragments.themes

import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat

import com.android.internal.logging.nano.MetricsProto

import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment

class ColorOSExperienceSettings : SettingsPreferenceFragment() {

    private lateinit var master: SwitchPreferenceCompat

    override fun onCreate(icicle: Bundle?) {
        super.onCreate(icicle)
        addPreferencesFromResource(R.xml.coloros_experience_settings)

        master = findPreference(KEY_MASTER)!!
        master.isChecked = PARTS.any { readPart(it) }
        // The master switch writes every part, so each part shows its own state.
        master.setOnPreferenceChangeListener { _, newValue ->
            val on = newValue == true
            putInt(KEY_MASTER, if (on) 1 else 0)
            PARTS.forEach { part ->
                putInt(part.key, if (on) 1 else 0)
                findPreference<SwitchPreferenceCompat>(part.key)?.isChecked = on
            }
            true
        }
        PARTS.forEach { part ->
            findPreference<Preference>(part.key)?.setOnPreferenceChangeListener { _, newValue ->
                // Read the other parts as they are and this one as it is about to be.
                master.isChecked = PARTS.any { if (it == part) newValue == true else readPart(it) }
                true
            }
        }
    }

    private fun readPart(part: Part): Boolean =
        Settings.Secure.getIntForUser(
            requireContext().contentResolver,
            part.key,
            if (part.defaultOn) 1 else 0,
            UserHandle.USER_CURRENT,
        ) != 0

    private fun putInt(key: String, value: Int) =
        Settings.Secure.putIntForUser(
            requireContext().contentResolver, key, value, UserHandle.USER_CURRENT)

    // The parts of the COS experience that exist in SystemUI. Keys and defaults match the
    // CosFeature enum there.
    private data class Part(val key: String, val defaultOn: Boolean)

    private companion object {
        const val KEY_MASTER = "cos_experience"

        val PARTS = listOf(Part("cos_media", defaultOn = true))
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.VIEW_UNKNOWN
}
