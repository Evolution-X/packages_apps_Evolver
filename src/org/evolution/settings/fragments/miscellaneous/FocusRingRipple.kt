/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.fragments.miscellaneous

import androidx.compose.foundation.Indication
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape

/**
 * Ripple with the inset focus ring drawn along [shape], as SettingsLib does for its own rows.
 * Material components already draw the ring in SettingsTheme; use this for plain clickables, and
 * without [press] for text fields.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun focusRingRipple(shape: Shape, press: Boolean = true): Indication =
    ripple(
        focusRingShape = shape,
        enableFocusIndication = true,
        enablePressIndication = press,
    )
