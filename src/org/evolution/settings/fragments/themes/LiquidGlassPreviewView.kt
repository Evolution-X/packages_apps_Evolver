/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */
package org.evolution.settings.fragments.themes

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider

import com.android.settings.R

/**
 * The SystemUI shade with Liquid Glass, drawn over a stand-in wallpaper. The style, the refraction
 * and the dual tone follow the liquid_glass_* secure settings. Sizes are SystemUI dp, drawn on a
 * 200 by 240 dp area and scaled to the view; mini mode drops the margins for thumbnails. The
 * look follows LiquidGlass in SystemUI, keep them in step.
 */
class LiquidGlassPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val inner = RectF()
    private val outerPath = Path()
    private val innerPath = Path()
    private val ring = Path()
    private val density = resources.displayMetrics.density
    private val cardRadius = resources.getDimension(R.dimen.preview_card_corner_radius)
    private val primary = context.getColor(android.R.color.system_accent1_200)
    private val accent = context.getColor(android.R.color.system_accent1_500)
    private val onPrimary = context.getColor(android.R.color.system_accent1_800)
    private val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

    private var glassOn = true
    private var style = STYLE_IOS
    private var refraction = 60
    private var dualTone = false
    private var iosSliders = false
    private var mini = false
    private var scale = 1f
    private var originX = 0f
    private var originY = 0f

    init {
        // The thumbnails round themselves; the full preview is clipped by its PreviewStage.
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cardRadius)
            }
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setGlassOn(on: Boolean) = update { glassOn = on }

    fun setGlassStyle(value: Int) = update { style = value }

    fun setRefraction(percent: Int) = update { refraction = percent.coerceIn(0, 100) }

    fun setDualTone(on: Boolean) = update { dualTone = on }

    fun setIosSliders(on: Boolean) = update { iosSliders = on }

    fun setMini(value: Boolean) {
        mini = value
        clipToOutline = value
        invalidateOutline()
        invalidate()
    }

    private inline fun update(change: () -> Unit) {
        change()
        invalidate()
    }

    private fun d(value: Float) = value * scale

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        drawBackdrop(canvas, w, h)

        val pad = (if (mini) 8 else 16) * density
        scale = minOf((w - pad * 2) / AREA_WIDTH, (h - pad * 2) / AREA_HEIGHT)
        originX = (w - AREA_WIDTH * scale) / 2f
        originY = (h - AREA_HEIGHT * scale) / 2f
        canvas.save()
        canvas.translate(originX, originY)
        drawShade(canvas)
        canvas.restore()

        if (isSelected) {
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f * density
            paint.color = primary
            rect.set(0f, 0f, w.toFloat(), h.toFloat())
            rect.inset(1.25f * density, 1.25f * density)
            val r = cardRadius - density
            canvas.drawRoundRect(rect, r, r, paint)
            paint.style = Paint.Style.FILL
        }
    }

    /** A wallpaper with bright shapes, so what the glass bends at its rim can be seen. */
    private fun drawBackdrop(canvas: Canvas, w: Int, h: Int) {
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, w * .4f, h.toFloat(), 0xFF3B2440.toInt(),
            0xFF101527.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = RadialGradient(w * .25f, h * .15f, maxOf(w, h) * .8f,
            withAlpha(accent, .75f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = RadialGradient(w * .85f, h * .8f, maxOf(w, h) * .6f, 0x99FF7A59.toInt(),
            Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = 0x66FFFFFF
        canvas.drawCircle(w * .72f, h * .28f, w * .09f, paint)
        paint.color = 0x55FFD166
        canvas.drawCircle(w * .18f, h * .62f, w * .12f, paint)
        paint.color = 0x4DFFFFFF
        paint.strokeWidth = w * .035f
        for (i in 0..3) {
            val x = w * (.1f + i * .27f)
            canvas.drawLine(x, 0f, x + w * .2f, h.toFloat(), paint)
        }
    }

    private fun drawShade(canvas: Canvas) {
        // Header
        glass(canvas, 12f, 12f, 52f, 12f, 6f)
        glass(canvas, 164f, 10f, 16f, 16f, 8f)
        glass(canvas, 184f, 10f, 4f, 16f, 2f)

        // Tiles
        for (row in 0..1) {
            for (col in 0..1) {
                val x = 8f + col * 98f
                val y = 34f + row * 52f
                glass(canvas, x, y, 90f, 44f, 16f)
                fill(canvas, x + 12f, y + 12f, 20f, 20f, 10f, 0xE6FFFFFF.toInt())
                fill(canvas, x + 38f, y + 14f, 40f, 6f, 3f, 0xCCFFFFFF.toInt())
                fill(canvas, x + 38f, y + 25f, 26f, 5f, 2.5f, 0x80FFFFFF.toInt())
            }
        }

        // Sliders: the theme look keeps the Monet colors, the iOS one is a white fill with the
        // icon in an accent color, yellow for the brightness and blue for the volume.
        slider(canvas, 136f, .64f, 0xFFFFCC00.toInt())
        slider(canvas, 160f, .42f, 0xFF32ADE6.toInt())

        // Dual tone tints the part under Quick Settings, where the notifications sit.
        if (glassOn && dualTone) {
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.color = 0x38000000
            rect.set(d(0f), d(186f), d(200f), d(240f))
            canvas.drawRect(rect, paint)
        }

        // Notifications
        for (i in 0..1) {
            val y = 190f + i * 26f
            glass(canvas, 8f, y, 184f, 22f, 11f)
            fill(canvas, 20f, y + 5f, 80f, 5f, 2.5f, 0xF2FFFFFF.toInt())
            fill(canvas, 20f, y + 13f, 120f, 4f, 2f, 0x99FFFFFF.toInt())
        }
    }

    private fun slider(canvas: Canvas, y: Float, level: Float, accentIos: Int) {
        glass(canvas, 8f, y, 184f, 20f, 10f)
        val width = 184f * level
        val fill = if (iosSliders && glassOn) 0xF2FFFFFF.toInt() else primary
        fill(canvas, 8f, y, width, 20f, 10f, fill)
        // The icon sits at the start of the fill.
        val icon = when {
            !glassOn -> onPrimary
            iosSliders -> accentIos
            else -> onPrimary
        }
        fill(canvas, 15f, y + 6f, 8f, 8f, 4f, icon)
    }

    private fun fill(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = color
        rect.set(d(x), d(y), d(x + w), d(y + h))
        canvas.drawRoundRect(rect, d(r), d(r), paint)
    }

    /** One surface: stock when glass is off, else the iOS glass or the frosted ColorOS one. */
    private fun glass(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float) {
        rect.set(d(x), d(y), d(x + w), d(y + h))
        val radius = d(r)
        paint.shader = null
        paint.style = Paint.Style.FILL
        if (!glassOn) {
            paint.color = if (night) 0xFF3A3A44.toInt() else 0xFFD9D9E2.toInt()
            canvas.drawRoundRect(rect, radius, radius, paint)
            return
        }
        if (style == STYLE_COLOR_OS) {
            // Frosted dark glass in both themes, with a faint rim and no refraction.
            paint.color = 0x4D000000
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.shader = LinearGradient(rect.left, rect.top, rect.left, rect.bottom, 0x24FFFFFF,
                0x0AFFFFFF, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = .6f * density
            paint.color = 0x40FFFFFF
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.style = Paint.Style.FILL
            return
        }
        paint.color = 0x59121216
        canvas.drawRoundRect(rect, radius, radius, paint)
        drawRefraction(canvas, radius)
        // The lit rim, brighter toward the light at the top left.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(.8f * density, d(1.1f))
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, 0xB3FFFFFF.toInt(),
            0x1AFFFFFF, Shader.TileMode.CLAMP)
        val half = paint.strokeWidth / 2f
        inner.set(rect)
        inner.inset(half, half)
        canvas.drawRoundRect(inner, radius - half, radius - half, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    /**
     * The rim of the glass shows the wallpaper bent: a band along the edge where it is drawn again,
     * magnified around the center of the surface by the refraction.
     */
    private fun drawRefraction(canvas: Canvas, radius: Float) {
        if (refraction == 0) return
        val band = minOf(rect.width(), rect.height()) * .22f
        outerPath.reset()
        outerPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
        inner.set(rect)
        inner.inset(band, band)
        innerPath.reset()
        innerPath.addRoundRect(inner, maxOf(radius - band, 0f), maxOf(radius - band, 0f),
            Path.Direction.CW)
        ring.set(outerPath)
        ring.op(innerPath, Path.Op.DIFFERENCE)
        canvas.save()
        canvas.clipPath(ring)
        // Back to view coordinates, where the wallpaper was drawn.
        canvas.translate(-originX, -originY)
        val s = 1f + .35f * refraction / 100f
        canvas.scale(s, s, rect.centerX() + originX, rect.centerY() + originY)
        drawBackdrop(canvas, width, height)
        canvas.drawColor(0x59121216)
        canvas.restore()
    }

    private fun withAlpha(color: Int, alpha: Float) =
        Color.argb((alpha * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        const val STYLE_IOS = 0
        const val STYLE_COLOR_OS = 1
        private const val AREA_WIDTH = 200f
        private const val AREA_HEIGHT = 240f
    }
}
