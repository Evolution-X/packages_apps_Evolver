/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */
package org.evolution.settings.fragments.themes

import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.preference.ListPreference
import androidx.preference.Preference

import com.android.internal.logging.nano.MetricsProto

import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import com.android.settingslib.widget.LayoutPreference

/**
 * The Liquid Glass page. A preview of the shade at the top follows the switch, the style, the
 * refraction and the dual tone as they change, and the two styles can be picked from thumbnails.
 */
class LiquidGlassSettings : SettingsPreferenceFragment() {

    private var preview: LiquidGlassPreviewView? = null
    private val thumbs = arrayOfNulls<LiquidGlassPreviewView>(2)
    private var stylePref: ListPreference? = null

    override fun onCreate(icicle: Bundle?) {
        super.onCreate(icicle)
        addPreferencesFromResource(R.xml.liquid_glass_settings)

        // The ColorOS style is frosted and does not refract.
        val refraction = findPreference<Preference>(KEY_REFRACTION)
        stylePref = findPreference<ListPreference>(KEY_STYLE)
        refraction?.isVisible = readStyle() == STYLE_IOS
        stylePref?.setOnPreferenceChangeListener { _, newValue ->
            val style = newValue.toString().toIntOrNull() ?: STYLE_IOS
            refraction?.isVisible = style == STYLE_IOS
            applyToPreviews { it.setGlassStyle(style) }
            thumbs.forEachIndexed { i, thumb -> thumb?.setSelected(i == style) }
            true
        }
        findPreference<Preference>(KEY_ENABLED)?.setOnPreferenceChangeListener { _, newValue ->
            applyToPreviews { it.setGlassOn(newValue as Boolean) }
            true
        }
        refraction?.setOnPreferenceChangeListener { _, newValue ->
            val percent = (newValue as Number).toInt()
            applyToPreviews { it.setRefraction(percent) }
            thumbs.forEach { it?.setRefraction(percent) }
            true
        }
        findPreference<Preference>(KEY_SLIDER_STYLE)?.setOnPreferenceChangeListener { _, newValue ->
            val ios = newValue.toString().toIntOrNull() == SLIDER_IOS
            applyToPreviews { it.setIosSliders(ios) }
            true
        }
        findPreference<Preference>(KEY_DUAL_TONE)?.setOnPreferenceChangeListener { _, newValue ->
            applyToPreviews { it.setDualTone(newValue as Boolean) }
            true
        }
        bindThumbs()
    }

    override fun onResume() {
        super.onResume()
        // Liquid Glass follows the shade blur, so it is off, and locked, while the blur is.
        val blur = Settings.Secure.getInt(requireContext().contentResolver, KEY_SHADE_BLUR, 1) != 0
        findPreference<Preference>(KEY_ENABLED)?.apply {
            isEnabled = blur
            setSummary(
                if (blur) R.string.liquid_glass_use_summary
                else R.string.liquid_glass_use_summary_no_blur
            )
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // The pinned header sits above the list, so the preview stays in view while the options
        // below it scroll.
        val header = setPinnedHeaderView(R.layout.liquid_glass_preview_pinned)
        preview = header.findViewById(R.id.liquid_glass_preview)
        applyToPreviews { }
    }

    private fun bindThumbs() {
        val pref = findPreference<LayoutPreference>(KEY_THUMBS) ?: return
        val ids = intArrayOf(R.id.liquid_glass_thumb_ios, R.id.liquid_glass_thumb_coloros)
        val titles = intArrayOf(R.id.liquid_glass_thumb_ios_title,
            R.id.liquid_glass_thumb_coloros_title)
        for (i in thumbs.indices) {
            val thumb = pref.findViewById<LiquidGlassPreviewView>(ids[i])
            val title = pref.findViewById<TextView>(titles[i])
            thumb.setMini(true)
            thumb.setGlassStyle(i)
            thumb.setRefraction(readInt(KEY_REFRACTION, DEFAULT_REFRACTION))
            thumb.isSelected = i == readStyle()
            thumb.contentDescription = title.text
            thumb.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            thumb.setOnClickListener { selectStyle(i) }
            thumbs[i] = thumb
        }
    }

    /**
     * Pushes the stored settings to the preview, then [change], which carries the value that is
     * being set and is not stored yet. The thumbnails keep their own style and follow the
     * refraction.
     */
    private fun applyToPreviews(change: (LiquidGlassPreviewView) -> Unit) {
        preview?.let {
            it.setGlassStyle(readStyle())
            it.setGlassOn(readInt(KEY_ENABLED, 0) == 1)
            it.setRefraction(readInt(KEY_REFRACTION, DEFAULT_REFRACTION))
            it.setDualTone(readInt(KEY_DUAL_TONE, 0) == 1)
            it.setIosSliders(readInt(KEY_SLIDER_STYLE, 0) == SLIDER_IOS)
            change(it)
        }
        val style = readStyle()
        thumbs.forEachIndexed { i, thumb ->
            thumb?.setSelected(i == style)
        }
    }

    private fun selectStyle(style: Int) {
        val pref = stylePref ?: return
        val value = style.toString()
        if (value == pref.value) return
        if (pref.callChangeListener(value)) {
            pref.value = value
            applyToPreviews { }
        }
    }

    private fun readStyle(): Int = readInt(KEY_STYLE, STYLE_IOS)

    private fun readInt(key: String, default: Int): Int =
        Settings.Secure.getIntForUser(requireContext().contentResolver, key, default,
            UserHandle.USER_CURRENT)

    private companion object {
        const val KEY_ENABLED = "liquid_glass"
        const val KEY_SHADE_BLUR = "qs_blur_enabled"
        const val KEY_STYLE = "liquid_glass_style"
        const val KEY_REFRACTION = "liquid_glass_refraction"
        const val KEY_DUAL_TONE = "liquid_glass_dual_tone"
        const val KEY_SLIDER_STYLE = "liquid_glass_slider_style"
        const val SLIDER_IOS = 1
        const val KEY_THUMBS = "liquid_glass_style_thumbs"
        const val STYLE_IOS = 0
        const val DEFAULT_REFRACTION = 60
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.VIEW_UNKNOWN
}
