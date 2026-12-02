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
            val pref = findPreference<SwitchPreferenceCompat>(part.key) ?: return@forEach
            // A part that is not persisted by its preference is read and written here: one that
            // follows the master switch until it is set, or one also switched from another page.
            if (!pref.isPersistent) pref.isChecked = readPart(part)
            pref.setOnPreferenceChangeListener { _, newValue ->
                if (!pref.isPersistent) {
                    putInt(part.key, if (newValue == true) 1 else 0)
                }
                // Read the other parts as they are and this one as it is about to be.
                master.isChecked = PARTS.any { if (it == part) newValue == true else readPart(it) }
                true
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The island part can be switched from the Dynamic Island page too.
        PARTS.forEach { part ->
            val pref = findPreference<SwitchPreferenceCompat>(part.key) ?: return@forEach
            if (!pref.isPersistent) pref.isChecked = readPart(part)
        }
        master.isChecked = PARTS.any { readPart(it) }
    }

    // The part if it was set, else the master switch if it was set, else the default. This is
    // the order SystemUI reads them in.
    private fun readPart(part: Part): Boolean {
        val resolver = requireContext().contentResolver
        val own = Settings.Secure.getIntForUser(resolver, part.key, UNSET, UserHandle.USER_CURRENT)
        if (own != UNSET) return own == 1
        val all = Settings.Secure.getIntForUser(resolver, KEY_MASTER, UNSET, UserHandle.USER_CURRENT)
        if (all != UNSET) return all == 1
        return part.defaultOn
    }

    private fun putInt(key: String, value: Int) =
        Settings.Secure.putIntForUser(
            requireContext().contentResolver, key, value, UserHandle.USER_CURRENT)

    // The parts of the COS experience that exist in SystemUI. Keys and defaults match the
    // CosFeature enum and CosShade there.
    private class Part(
        val key: String,
        val defaultOn: Boolean = false,
    )

    private companion object {
        const val KEY_MASTER = "cos_experience"
        const val UNSET = -1


        val PARTS = listOf(
            Part("cos_media", defaultOn = true),
            // Also switched from the Dynamic Island page.
            Part("cos_island", defaultOn = true),
            Part("cos_volume"),
            Part("cos_mobile_icons"),
            Part("cos_lockscreen_glass"),
            Part("cos_shade"),
        )
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.VIEW_UNKNOWN
}
