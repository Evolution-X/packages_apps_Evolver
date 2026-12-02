/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.preferences

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.SeekBar
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.evolution.settings.preferences.seekbar.CometTrailSeekBar
import org.evolution.settings.preferences.seekbar.CosSeekBar
import org.evolution.settings.preferences.seekbar.GlowingSeekBar
import org.evolution.settings.preferences.seekbar.GradientWaveSeekBar
import org.evolution.settings.preferences.seekbar.SquigglyProgress
import org.evolution.settings.preferences.seekbar.WaveformSeekBar

/**
 * The media seek bar style list, with each style drawn next to its name in the picker by a copy
 * of the bar SystemUI uses. Only the picked style moves, so one bar animates at a time, and the
 * bars stop with the picker.
 */
class MediaSeekBarStylePreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SystemSettingListPreference(context, attrs) {

    private var dialog: ComposeDialogHandle? = null

    override fun onClick() {
        dialog?.dismiss()
        val entries = entries ?: return
        val values = entryValues ?: return
        if (entries.size != values.size) return
        val selected = findIndexOfValue(value).coerceAtLeast(0)
        val options =
            entries.mapIndexed { index, label ->
                val style = values[index].toString().toIntOrNull() ?: STYLE_DEFAULT
                PickerOption(
                    label = label.toString(),
                    trailing = { MediaSeekBarPreview(style, playing = index == selected) },
                )
            }
        dialog =
            context.showPickerDialog(
                title = dialogTitle ?: title,
                options = options,
                selectedIndex = selected,
                onClosed = { dialog = null },
            ) { position ->
                val newValue = values[position].toString()
                if (callChangeListener(newValue)) value = newValue
                true
            }
    }

    override fun onDetached() {
        dialog?.dismiss()
        dialog = null
        super.onDetached()
    }

    companion object {
        // Keep in sync with SystemUI's MediaSeekBarStyle.
        const val STYLE_DEFAULT = 0
        const val STYLE_WAVEFORM = 1
        const val STYLE_GLOWING = 2
        const val STYLE_GRADIENT_WAVE = 3
        const val STYLE_COS = 4
        const val STYLE_COMET_TRAIL = 5
    }
}

/** Where the preview bars sit, a little before the middle like a track in progress. */
private const val PREVIEW_MAX = 1000
private const val PREVIEW_PROGRESS = 420

/**
 * One style's seek bar, in the accent color. [playing] runs its playback motion; the others are
 * drawn still. Touches go to the picker row, not the bar.
 */
@Composable
private fun MediaSeekBarPreview(style: Int, playing: Boolean) {
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val track = MaterialTheme.colorScheme.outlineVariant.toArgb()
    AndroidView(
        modifier = Modifier.width(120.dp).height(28.dp).padding(start = 8.dp),
        factory = { context ->
            // Keeps every touch from the bar, so a tap selects the row like on any other option.
            object : FrameLayout(context) {
                    override fun onInterceptTouchEvent(ev: MotionEvent) = true

                    override fun onTouchEvent(event: MotionEvent) = false
                }
                .apply { addView(createPreviewBar(context, style)) }
        },
        update = { frame ->
            val bar = frame.getChildAt(0) as SeekBar
            bar.applyPreviewState(style, playing, accent, track)
        },
    )
}

private fun createPreviewBar(context: Context, style: Int): SeekBar {
    val bar =
        when (style) {
            MediaSeekBarStylePreference.STYLE_WAVEFORM -> WaveformSeekBar(context)
            MediaSeekBarStylePreference.STYLE_GLOWING -> GlowingSeekBar(context)
            MediaSeekBarStylePreference.STYLE_GRADIENT_WAVE -> GradientWaveSeekBar(context)
            MediaSeekBarStylePreference.STYLE_COS -> CosSeekBar(context)
            MediaSeekBarStylePreference.STYLE_COMET_TRAIL -> CometTrailSeekBar(context)
            else -> defaultPreviewBar(context)
        }
    return bar.apply {
        layoutParams =
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        max = PREVIEW_MAX
        progress = PREVIEW_PROGRESS
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        splitTrack = false
        setPadding(0, 0, 0, 0)
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

/** The stock media seek bar: a squiggly line with a pill thumb, as SystemUI's dimens draw it. */
private fun defaultPreviewBar(context: Context): SeekBar {
    val density = context.resources.displayMetrics.density
    return SeekBar(context).apply {
        thumb =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 2 * density
                setSize((4 * density).toInt(), (16 * density).toInt())
            }
        progressDrawable =
            SquigglyProgress().apply {
                waveLength = 20 * density
                lineAmplitude = 1.5f * density
                phaseSpeed = 8 * density
                strokeWidth = 2 * density
            }
        thumbOffset = (2 * density).toInt()
    }
}

private fun SeekBar.applyPreviewState(style: Int, playing: Boolean, accent: Int, track: Int) {
    val tint = ColorStateList.valueOf(accent)
    if (progressTintList != tint) {
        progressTintList = tint
        thumbTintList = tint
        progressBackgroundTintList = ColorStateList.valueOf(track)
    }
    when (this) {
        is WaveformSeekBar -> {
            setWaveformColor(accent)
            setThumbColor(accent)
            if (playing) startWaveAnimation() else stopWaveAnimation()
        }
        is GlowingSeekBar -> {
            setBarColor(accent)
            setPlaybackState(playing, animate = true)
        }
        is GradientWaveSeekBar -> {
            setTrackColor(accent)
            setPlaybackState(playing, animate = true)
        }
        is CosSeekBar -> {
            setBarColor(accent)
            setPlaybackState(playing, animate = true)
        }
        is CometTrailSeekBar -> {
            setBarColor(accent)
            setPlaybackState(playing, animate = true)
        }
        else -> (progressDrawable as? SquigglyProgress)?.animate = playing
    }
}
