/*
 * SPDX-FileCopyrightText: 2026 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.fragments.lockscreen

import android.content.Context
import android.os.UserHandle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.SoundEffectConstants
import android.view.View
import android.widget.Toast
import com.android.settings.R

object ClockUtils {

    /**
     * Applies a custom lock screen clock style.
     */
    @JvmStatic
    fun applyClockStyle(context: Context, clockStyle: Int) {
        Settings.Secure.putIntForUser(
            context.contentResolver,
            Settings.Secure.LOCK_SCREEN_CUSTOM_CLOCK_STYLE,
            clockStyle,
            UserHandle.USER_CURRENT
        )
    }

    @JvmStatic
    fun showClockAppliedToast(context: Context, clockStyle: Int) {
        val name = clockNameForId(clockStyle) ?: return
        val appContext = context.applicationContext
        Toast.makeText(
            appContext,
            appContext.getString(R.string.lockscreen_custom_clock_applied, name),
            Toast.LENGTH_SHORT
        ).show()
    }

    @JvmStatic
    @JvmOverloads
    fun performClickFeedback(view: View, confirm: Boolean = false, playSound: Boolean = false) {
        if (playSound) view.playSoundEffect(SoundEffectConstants.CLICK)
        view.performHapticFeedback(
            if (confirm) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        )
    }

    /**
     * A lockscreen clock style. The id is what gets stored in LOCK_SCREEN_CUSTOM_CLOCK_STYLE and is
     * the same id SystemUI's ClockStyle uses. It never changes and is never reused, so removing a
     * style retires its id instead of shifting the ones after it.
     *
     * Retired ids: 18 (Text clock, replaced by the Words clock plugin).
     */
    class ClockDef(val id: Int, val layout: Int, val name: String)

    val CLOCKS: List<ClockDef> = listOf(
        ClockDef(0, R.layout.keyguard_clock_default, "Default Clock"),
        ClockDef(1, R.layout.keyguard_clock_oos, "OnePlus Clock"),
        ClockDef(2, R.layout.keyguard_clock_oos2, "OnePlus Clock 2"),
        ClockDef(3, R.layout.keyguard_clock_center, "Center Clock"),
        ClockDef(4, R.layout.keyguard_clock_simple, "Simple Clock"),
        ClockDef(5, R.layout.keyguard_clock_miui, "MIUI Clock"),
        ClockDef(6, R.layout.keyguard_clock_ide, "IDE Clock"),
        ClockDef(7, R.layout.keyguard_clock_moto, "Moto Clock"),
        ClockDef(8, R.layout.keyguard_clock_stylish, "Stylish Clock"),
        ClockDef(9, R.layout.keyguard_clock_stylish2, "Stylish Clock 2"),
        ClockDef(10, R.layout.keyguard_clock_stylish3, "Stylish Clock 3"),
        ClockDef(11, R.layout.keyguard_clock_stylish4, "Stylish Clock 4"),
        ClockDef(12, R.layout.keyguard_clock_stylish5, "Stylish Clock 5"),
        ClockDef(13, R.layout.keyguard_clock_stylish6, "Stylish Clock 6"),
        ClockDef(14, R.layout.keyguard_clock_stylish7, "Stylish Clock 7"),
        ClockDef(15, R.layout.keyguard_clock_stylish8, "Stylish Clock 8"),
        ClockDef(16, R.layout.keyguard_clock_stylish9, "Stylish Clock 9"),
        ClockDef(17, R.layout.keyguard_clock_stylish10, "Stylish Clock 10"),
        ClockDef(19, R.layout.keyguard_clock_life, "LifeStyle Clock"),
        ClockDef(20, R.layout.keyguard_clock_a9, "Android 9 Vibe"),
        ClockDef(21, R.layout.keyguard_clock_nos1, "NothingOS 1 Clock"),
        ClockDef(22, R.layout.keyguard_clock_nos2, "NothingOS 2 Clock"),
        ClockDef(23, R.layout.keyguard_clock_num, "Stacked Clock"),
        ClockDef(24, R.layout.keyguard_clock_accent, "X Factor"),
        ClockDef(25, R.layout.keyguard_clock_analog, "Simple Analog"),
        ClockDef(26, R.layout.keyguard_clock_block, "Block"),
        ClockDef(27, R.layout.keyguard_clock_bubble, "Bubble"),
        ClockDef(28, R.layout.keyguard_clock_label, "Label Clock"),
        ClockDef(29, R.layout.keyguard_clock_ios, "iOS Clock"),
        ClockDef(30, R.layout.keyguard_clock_taden, "Taden Clock"),
        ClockDef(31, R.layout.keyguard_clock_mont, "Mont Clock"),
        ClockDef(32, R.layout.keyguard_clock_encode, "Encode Clock"),
        ClockDef(33, R.layout.keyguard_clock_nos3, "NOS Clock 3"),
        ClockDef(34, R.layout.keyguard_anci_clock_outline, "Anci Outline"),
        ClockDef(35, R.layout.keyguard_anci_clock_ovalium, "Anci Ovalium"),
        ClockDef(36, R.layout.keyguard_anci_clock_rectangle, "Anci Rectangle"),
        ClockDef(37, R.layout.keyguard_anci_clock_wallet, "Anci Wallet"),
        ClockDef(38, R.layout.keyguard_anci_clockdate_clavicula, "Anci Clavicula"),
        ClockDef(39, R.layout.keyguard_anci_clockdate_kln, "Anci KLN"),
        ClockDef(40, R.layout.keyguard_anci_clockdate_miring, "Anci Miring"),
        ClockDef(41, R.layout.keyguard_anci_clockdate_scapula, "Anci Scapula"),
        ClockDef(42, R.layout.keyguard_anci_clockdate_sternum, "Anci Sternum"),
        ClockDef(43, R.layout.keyguard_sparkCircle, "Spark Circle"),
        ClockDef(44, R.layout.keyguard_sparkList, "Spark List"),
        ClockDef(45, R.layout.keyguard_clock_miui2, "HyperOS Clock"),
        ClockDef(46, R.layout.keyguard_clock_ios2, "iOS 2"),
        ClockDef(47, R.layout.keyguard_clock_ios3, "iOS 3"),
        ClockDef(48, R.layout.keyguard_clock_ios4, "iOS 4"),
        ClockDef(49, R.layout.keyguard_clock_ios5, "iOS 5"),
        ClockDef(50, R.layout.keyguard_clock_ios6, "iOS 6"),
        ClockDef(51, R.layout.keyguard_clock_ios7, "iOS 7"),
        ClockDef(52, R.layout.keyguard_clock_ios8, "iOS 8"),
        ClockDef(53, R.layout.keyguard_clock_ios9, "iOS 9"),
        ClockDef(54, R.layout.keyguard_clock_ios10, "iOS 10"),
        ClockDef(55, R.layout.keyguard_clock_ios11, "iOS 11"),
        ClockDef(56, R.layout.keyguard_clock_ios12, "iOS 12"),
        ClockDef(57, R.layout.keyguard_clock_ios13, "iOS 13"),
        ClockDef(58, R.layout.keyguard_clock_ios14, "iOS 14"),
        ClockDef(59, R.layout.keyguard_clock_ios15, "iOS 15"),
        ClockDef(60, R.layout.keyguard_clock_ios16, "iOS 16"),
        ClockDef(61, R.layout.keyguard_clock_ios17, "iOS 17"),
        ClockDef(62, R.layout.keyguard_clock_ios18, "iOS 18"),
        ClockDef(63, R.layout.keyguard_clock_ios19, "iOS 19"),
        ClockDef(64, R.layout.keyguard_clock_big1, "Big 1"),
        ClockDef(65, R.layout.keyguard_clock_big2, "Big 2"),
        ClockDef(66, R.layout.keyguard_clock_big3, "Big 3"),
        ClockDef(67, R.layout.keyguard_clock_big4, "Big 4"),
        ClockDef(68, R.layout.keyguard_clock_sweet, "Sweet"),
        ClockDef(69, R.layout.keyguard_clock_pixel, "Pixel"),
        ClockDef(70, R.layout.keyguard_clock_samurai, "Samurai"),
        ClockDef(71, R.layout.keyguard_clock_gateway, "Gateway"),
        ClockDef(72, R.layout.keyguard_clock_tall, "Tall clock"),
        ClockDef(73, R.layout.keyguard_clock_gobold, "GoBold monet"),
        ClockDef(74, R.layout.keyguard_clock_gobold2, "GoBold"),
        ClockDef(75, R.layout.keyguard_clock_delirium, "Delirium"),
        ClockDef(76, R.layout.keyguard_clock_deliriumdual, "Delirium Dual"),
        ClockDef(77, R.layout.keyguard_clock_skewrom, "Skewrom"),
        ClockDef(78, R.layout.keyguard_clock_skewrom2, "Skewrom 2"),
        ClockDef(79, R.layout.keyguard_clock_taller, "Taller"),
        ClockDef(80, R.layout.keyguard_clock_taller2, "Taller 2"),
        ClockDef(81, R.layout.keyguard_clock_taller3, "Taller 3"),
        ClockDef(82, R.layout.keyguard_clock_modak, "Modak"),
        ClockDef(83, R.layout.keyguard_clock_galada, "Galada"),
        ClockDef(84, R.layout.keyguard_clock_cos1, "COS 1"),
        ClockDef(85, R.layout.keyguard_clock_cos2, "COS 2"),
        ClockDef(86, R.layout.keyguard_clock_neu, "Neu"),
        ClockDef(87, R.layout.keyguard_clock_neu2, "Neu2"),
        ClockDef(88, R.layout.keyguard_clock_neu3, "Neu3"),
        ClockDef(89, R.layout.keyguard_clock_badeen, "Badeen"),
        ClockDef(90, R.layout.keyguard_clock_space_age, "Space age"),
        ClockDef(91, R.layout.keyguard_clock_polyline, "Poly line"),
        ClockDef(92, R.layout.keyguard_clock_oppo, "Big clock"),
    )

    /** Position of the clock with this id in [CLOCKS], or -1 for an unknown or retired id. */
    @JvmStatic
    fun indexOfClock(id: Int): Int = CLOCKS.indexOfFirst { it.id == id }

    @JvmStatic
    fun clockNameForId(id: Int): String? = CLOCKS.firstOrNull { it.id == id }?.name
}
