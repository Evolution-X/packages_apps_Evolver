/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */
package org.evolution.settings.fragments.themes

import android.content.Context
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
            // A part that is not persisted by its preference is read and written here: one with a
            // computed default, or one that is also switched from another page.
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
        return part.computedDefault?.invoke(requireContext()) ?: part.defaultOn
    }

    private fun putInt(key: String, value: Int) =
        Settings.Secure.putIntForUser(
            requireContext().contentResolver, key, value, UserHandle.USER_CURRENT)

    // The parts of the COS experience that exist in SystemUI. Keys and defaults match the
    // CosFeature enum and CosShade there.
    private class Part(
        val key: String,
        val defaultOn: Boolean = false,
        val computedDefault: ((Context) -> Boolean)? = null,
    )

    private companion object {
        const val KEY_MASTER = "cos_experience"
        const val UNSET = -1

        const val KEY_LIQUID_GLASS_STYLE = "liquid_glass_style"
        const val STYLE_COLOROS = 1
        const val KEY_QS_PANEL_STYLE = "qs_panel_style"
        const val QS_PANEL_STYLE_COLOROS = 2

        val PARTS = listOf(
            Part("cos_media", defaultOn = true),
            // Also switched from the Dynamic Island page.
            Part("cos_island", defaultOn = true),
            Part("cos_volume"),
            Part("cos_lockscreen_glass"),
            // On until it is set when the ColorOS glass style or the ColorOS QS panel is picked.
            Part("cos_shade", computedDefault = { context ->
                Settings.Secure.getIntForUser(context.contentResolver, KEY_LIQUID_GLASS_STYLE, 0,
                    UserHandle.USER_CURRENT) == STYLE_COLOROS ||
                    Settings.System.getIntForUser(context.contentResolver, KEY_QS_PANEL_STYLE, 0,
                        UserHandle.USER_CURRENT) == QS_PANEL_STYLE_COLOROS
            }),
        )
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.VIEW_UNKNOWN
}
