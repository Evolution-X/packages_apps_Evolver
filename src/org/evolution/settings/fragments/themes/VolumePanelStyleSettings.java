/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.fragments.themes;

import android.content.ContentResolver;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import androidx.preference.ListPreference;
import androidx.preference.Preference;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.search.SearchIndexable;
import com.android.settingslib.widget.LayoutPreference;

/**
 * Picks the style of the volume panel. The ColorOS style is the cos_volume part of the ColorOS
 * experience, which SystemUI reads ahead of volume_panel_style, so picking it turns that part on
 * and picking any other style turns it off.
 */
@SearchIndexable
public class VolumePanelStyleSettings extends SettingsPreferenceFragment implements
        Preference.OnPreferenceChangeListener {

    private static final String KEY_VOLUME_PANEL_STYLE = "volume_panel_style";
    private static final String KEY_VOLUME_PANEL_STYLE_THUMBS = "volume_panel_style_thumbs";
    private static final String KEY_COS_EXPERIENCE = "cos_experience";
    private static final String KEY_COS_VOLUME = "cos_volume";
    private static final int UNSET = -1;

    private ListPreference mStylePref;
    private VolumePanelPreviewView mPreview;
    private final VolumePanelPreviewView[] mThumbs =
            new VolumePanelPreviewView[VolumePanelPreviewView.PLASMA + 1];

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        addPreferencesFromResource(R.xml.evolution_settings_volume_panel_style);

        mStylePref = findPreference(KEY_VOLUME_PANEL_STYLE);
        mStylePref.setOnPreferenceChangeListener(this);
        final int style = currentStyle();
        mStylePref.setValue(String.valueOf(style));
        bindThumbs(style);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        // The pinned header sits above the list, so the preview stays in view while the options
        // below it scroll.
        final View header = setPinnedHeaderView(R.layout.volume_panel_style_preview_pinned);
        mPreview = header.findViewById(R.id.volume_panel_style_preview);
        mPreview.setStyle(currentStyle());
    }

    private void bindThumbs(int style) {
        final LayoutPreference thumbsPref = findPreference(KEY_VOLUME_PANEL_STYLE_THUMBS);
        if (thumbsPref == null) {
            return;
        }
        final int[] thumbIds = {
            R.id.volume_panel_thumb_stock, R.id.volume_panel_thumb_expandable,
            R.id.volume_panel_thumb_oneui, R.id.volume_panel_thumb_myui,
            R.id.volume_panel_thumb_coloros, R.id.volume_panel_thumb_nothingos,
            R.id.volume_panel_thumb_motorola, R.id.volume_panel_thumb_plasma,
        };
        final int[] titleIds = {
            R.id.volume_panel_thumb_stock_title, R.id.volume_panel_thumb_expandable_title,
            R.id.volume_panel_thumb_oneui_title, R.id.volume_panel_thumb_myui_title,
            R.id.volume_panel_thumb_coloros_title, R.id.volume_panel_thumb_nothingos_title,
            R.id.volume_panel_thumb_motorola_title, R.id.volume_panel_thumb_plasma_title,
        };
        for (int i = 0; i < mThumbs.length; i++) {
            final int thumbStyle = i;
            final VolumePanelPreviewView thumb = thumbsPref.findViewById(thumbIds[i]);
            final TextView title = thumbsPref.findViewById(titleIds[i]);
            thumb.setMini(true);
            thumb.setStyle(thumbStyle);
            thumb.setSelected(thumbStyle == style);
            thumb.setContentDescription(title.getText());
            thumb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            thumb.setOnClickListener(v -> selectStyle(thumbStyle));
            mThumbs[i] = thumb;
        }
    }

    /** The style SystemUI draws: ColorOS when its part is on, else volume_panel_style. */
    private int currentStyle() {
        final ContentResolver resolver = getContext().getContentResolver();
        int cos = Settings.Secure.getIntForUser(resolver, KEY_COS_VOLUME, UNSET,
                UserHandle.USER_CURRENT);
        if (cos == UNSET) {
            cos = Settings.Secure.getIntForUser(resolver, KEY_COS_EXPERIENCE, 0,
                    UserHandle.USER_CURRENT);
        }
        if (cos == 1) {
            return VolumePanelPreviewView.COLOR_OS;
        }
        final int style = Settings.Secure.getIntForUser(resolver, KEY_VOLUME_PANEL_STYLE, 0,
                UserHandle.USER_CURRENT);
        return style >= 0 && style <= VolumePanelPreviewView.PLASMA
                && style != VolumePanelPreviewView.COLOR_OS ? style : VolumePanelPreviewView.STOCK;
    }

    private void applyStyle(int style) {
        final ContentResolver resolver = getContext().getContentResolver();
        final boolean colorOs = style == VolumePanelPreviewView.COLOR_OS;
        Settings.Secure.putIntForUser(resolver, KEY_COS_VOLUME, colorOs ? 1 : 0,
                UserHandle.USER_CURRENT);
        if (!colorOs) {
            Settings.Secure.putIntForUser(resolver, KEY_VOLUME_PANEL_STYLE, style,
                    UserHandle.USER_CURRENT);
        }
        if (mPreview != null) {
            mPreview.setStyle(style);
        }
        for (int i = 0; i < mThumbs.length; i++) {
            if (mThumbs[i] != null) {
                mThumbs[i].setSelected(i == style);
            }
        }
    }

    /** Picks a style from a thumbnail, as the list preference does. */
    private void selectStyle(int style) {
        final String value = String.valueOf(style);
        if (value.equals(mStylePref.getValue())) {
            return;
        }
        if (mStylePref.callChangeListener(value)) {
            mStylePref.setValue(value);
        }
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (preference == mStylePref) {
            applyStyle(Integer.parseInt((String) newValue));
            return true;
        }
        return false;
    }

    @Override
    public int getMetricsCategory() {
        return MetricsEvent.EVOLVER;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.evolution_settings_volume_panel_style);
}
