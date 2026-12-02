/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.fragments.themes;

import android.content.ContentResolver;
import android.content.Context;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Bundle;
import android.os.SystemProperties;
import android.os.UserHandle;
import android.provider.Settings;

import androidx.preference.Preference;
import androidx.preference.Preference.OnPreferenceChangeListener;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;
import com.android.internal.util.evolution.ThemeUtils;
import com.android.internal.util.evolution.Utils;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.search.SearchIndexable;

import java.util.List;

import org.evolution.settings.fragments.themes.IconShapeController;
import org.evolution.settings.fragments.themes.fonts.EmojiController;
import org.evolution.settings.fragments.themes.fonts.FontController;
import org.evolution.settings.preferences.SoundPickerPreference;
import org.evolution.settings.preferences.SystemPropertySwitchPreference;
import org.evolution.settings.utils.DeviceUtils;
import org.evolution.settings.utils.PreferenceUtils;

@SearchIndexable
public class Themes extends SettingsPreferenceFragment {

    private static final String TAG = "Themes";

    private static final String KEY_ANIMATIONS_CATEGORY = "themes_visual_effects_category";
    private static final String KEY_BOOT_ANIMATION = "boot_animation";
    private static final String KEY_ICON_SHAPE = "android.theme.customization.adaptive_icon_shape";
    private static final String KEY_EMOJI = "persist.sys.ax_emoji_style";
    private static final String KEY_FONT = "system_font";
    private static final String KEY_ICONS_CATEGORY = "themes_icons_category";
    private static final String KEY_LOCK_SOUND = "lock_sound";
    private static final String KEY_NAVBAR_ICONS = "android.theme.customization.navbar";
    private static final String KEY_SHADE_COLOR_STYLE = "shade_color_style";
    private static final String KEY_UDFPS_ANIMATION = "udfps_animation";
    private static final String KEY_UDFPS_ICON = "udfps_icon";
    private static final String KEY_UNLOCK_SOUND = "unlock_sound";

    /** Value of {@link Settings.System#QS_PANEL_STYLE} for the ColorOS panel. */
    private static final int QS_PANEL_STYLE_COLOROS = 2;

    // The SystemUI settings that take the shade over from the shade style, as ShadeColors reads
    // them: the ColorOS shade (the ColorOS panel with the Shade part of the COS experience) and
    // Liquid Glass, which follows the shade blur.
    private static final String KEY_COS_MASTER = "cos_experience";
    private static final String KEY_COS_SHADE = "cos_shade";
    private static final String KEY_LIQUID_GLASS = "liquid_glass";
    private static final String KEY_SHADE_BLUR = "qs_blur_enabled";

    private Preference mNavbarIcons;
    private Preference mUdfpsAnimation;
    private Preference mUdfpsIcon;
    private PreferenceCategory mAnimationsCategory;
    private PreferenceCategory mIconsCategory;
    private SoundPickerPreference mLockSound;
    private SoundPickerPreference mUnlockSound;
    private SystemPropertySwitchPreference mSearchBar;
    private ThemeUtils mThemeUtils;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        addPreferencesFromResource(R.xml.evolution_settings_themes);
        mThemeUtils = ThemeUtils.getInstance(getContext());

        final Context context = getContext();
        final PreferenceScreen prefScreen = getPreferenceScreen();

        mLockSound = findPreference(KEY_LOCK_SOUND);
        if (mLockSound != null) {
            mLockSound.entries = getResources().getTextArray(R.array.themes_lock_unlock_sounds_entries);
            mLockSound.entryValues = getResources().getTextArray(R.array.themes_lock_sounds_values);
            mLockSound.settingKey = "lock_sound";
            mLockSound.defaultValue = "/product/media/audio/ui/Lock.ogg";
            mLockSound.applyConfig();
        }

        mUnlockSound = findPreference(KEY_UNLOCK_SOUND);
        if (mUnlockSound != null) {
            mUnlockSound.entries = getResources().getTextArray(R.array.themes_lock_unlock_sounds_entries);
            mUnlockSound.entryValues = getResources().getTextArray(R.array.themes_unlock_sounds_values);
            mUnlockSound.settingKey = "unlock_sound";
            mUnlockSound.defaultValue = "/product/media/audio/ui/Unlock.ogg";
            mUnlockSound.applyConfig();
        }

        mIconsCategory = findPreference(KEY_ICONS_CATEGORY);
        mNavbarIcons = findPreference(KEY_NAVBAR_ICONS);
        mUdfpsIcon = findPreference(KEY_UDFPS_ICON);
        mAnimationsCategory = findPreference(KEY_ANIMATIONS_CATEGORY);
        mUdfpsAnimation = findPreference(KEY_UDFPS_ANIMATION);

        FingerprintManager fingerprintManager = (FingerprintManager)
                getActivity().getSystemService(Context.FINGERPRINT_SERVICE);

        if (fingerprintManager == null || !fingerprintManager.isHardwareDetected()) {
            mIconsCategory.removePreference(mUdfpsIcon);
            mAnimationsCategory.removePreference(mUdfpsAnimation);
        } else {
            if (!Utils.isPackageInstalled(context, "org.evolution.udfps.icons")) {
                mIconsCategory.removePreference(mUdfpsIcon);
            }
            if (!Utils.isPackageInstalled(context, "org.evolution.udfps.animations")) {
                mAnimationsCategory.removePreference(mUdfpsAnimation);
            }
        }

        if (mNavbarIcons != null && isGestureNavigationEnabled(context)) {
            mIconsCategory.removePreference(mNavbarIcons);
        }

        updateBootAnimationSummary();
        updateFontSummary();
        updateEmojiSummary();
        updateIconShapeSummary();
        updateShadeStyleState();
    }

    private void updateShadeStyleState() {
        Preference pref = findPreference(KEY_SHADE_COLOR_STYLE);
        if (pref == null) return;
        // The ColorOS shade and Liquid Glass draw the shade themselves, so the style is locked
        // while either is on.
        final ContentResolver resolver = getContext().getContentResolver();
        final int summary;
        if (isColorOSShade(resolver)) {
            summary = R.string.shade_color_style_summary_coloros;
        } else if (isLiquidGlassShade(resolver)) {
            summary = R.string.shade_color_style_summary_liquid_glass;
        } else {
            summary = R.string.shade_color_style_summary;
        }
        pref.setEnabled(summary == R.string.shade_color_style_summary);
        pref.setSummary(summary);
    }

    // Without the shade blur no glass is drawn, and the shade style owns the shade.
    private static boolean isShadeBlurOn(ContentResolver resolver) {
        return Settings.Secure.getInt(resolver, KEY_SHADE_BLUR, 1) != 0;
    }

    private static boolean isColorOSShade(ContentResolver resolver) {
        if (!isShadeBlurOn(resolver)
                || Settings.System.getIntForUser(resolver, Settings.System.QS_PANEL_STYLE, 0,
                        UserHandle.USER_CURRENT) != QS_PANEL_STYLE_COLOROS) {
            return false;
        }
        // The Shade part follows the master switch until it is set, and is off until either is.
        final int all = Settings.Secure.getInt(resolver, KEY_COS_MASTER, 0);
        return Settings.Secure.getInt(resolver, KEY_COS_SHADE, all) == 1;
    }

    private static boolean isLiquidGlassShade(ContentResolver resolver) {
        return isShadeBlurOn(resolver) && Settings.Secure.getIntForUser(resolver,
                KEY_LIQUID_GLASS, 0, UserHandle.USER_CURRENT) != 0;
    }

    private void updateBootAnimationSummary() {
        Preference pref = findPreference(KEY_BOOT_ANIMATION);
        if (pref == null) return;
        pref.setSummary(new BootAnimationController(getContext(), KEY_BOOT_ANIMATION).getSummary());
    }

    private void updateFontSummary() {
        Preference pref = findPreference(KEY_FONT);
        if (pref == null) return;
        pref.setSummary(new FontController(getContext()).getSummary());
    }

    private void updateEmojiSummary() {
        Preference pref = findPreference(KEY_EMOJI);
        if (pref == null) return;
        new EmojiController(getContext()).bindSummary(pref);
    }

    private void updateIconShapeSummary() {
        Preference pref = findPreference(KEY_ICON_SHAPE);
        if (pref == null) return;
        pref.setSummary(new IconShapeController(getContext(), KEY_ICON_SHAPE).getSummary());
    }

    @Override
    public void onResume() {
        super.onResume();
        updateBootAnimationSummary();
        updateFontSummary();
        updateEmojiSummary();
        updateIconShapeSummary();
        updateShadeStyleState();
        PreferenceUtils.reloadCustomPrimarySwitches(getPreferenceScreen());
    }

    @Override
    public int getMetricsCategory() {
        return MetricsEvent.EVOLVER;
    }

    private static boolean isGestureNavigationEnabled(Context context) {
        return Settings.Secure.getIntForUser(context.getContentResolver(),
                Settings.Secure.NAVIGATION_MODE, 0, UserHandle.USER_CURRENT) == 2;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.evolution_settings_themes) {

                @Override
                public List<String> getNonIndexableKeys(Context context) {
                    List<String> keys = super.getNonIndexableKeys(context);

                    FingerprintManager fingerprintManager = (FingerprintManager)
                            context.getSystemService(Context.FINGERPRINT_SERVICE);

                    if (fingerprintManager == null || !fingerprintManager.isHardwareDetected()) {
                        keys.add(KEY_UDFPS_ICON);
                        keys.add(KEY_UDFPS_ANIMATION);
                    } else {
                        if (!Utils.isPackageInstalled(context, "org.evolution.udfps.icons")) {
                            keys.add(KEY_UDFPS_ICON);
                        }
                        if (!Utils.isPackageInstalled(context, "org.evolution.udfps.animations")) {
                            keys.add(KEY_UDFPS_ANIMATION);
                        }
                    }

                    if (isGestureNavigationEnabled(context)) {
                        keys.add(KEY_NAVBAR_ICONS);
                    }

                    return keys;
                }
            };
}
