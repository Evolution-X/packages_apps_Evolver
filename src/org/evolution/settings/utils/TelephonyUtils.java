/*
 * SPDX-FileCopyrightText: 2016 The CyanogenMod Project
 * SPDX-FileCopyrightText: 2023 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package org.evolution.settings.utils;

import android.content.Context;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import androidx.annotation.NonNull;

public class TelephonyUtils {

    private static final String TAG = TelephonyUtils.class.getSimpleName();

    /**
     * Returns whether the device is voice-capable (meaning, it is also a phone).
     */
    public static boolean isVoiceCapable(@NonNull Context context) {
        TelephonyManager telephony = context.getSystemService(TelephonyManager.class);
        return telephony != null && telephony.isVoiceCapable();
    }

    /**
     * Returns whether at least two subscriptions are active. SystemUI stacks the mobile signal
     * icons in that case.
     */
    public static boolean hasMultipleActiveSubscriptions(@NonNull Context context) {
        SubscriptionManager subscriptions = context.getSystemService(SubscriptionManager.class);
        if (subscriptions == null) {
            return false;
        }
        try {
            return subscriptions.getActiveSubscriptionInfoCount() >= 2;
        } catch (SecurityException e) {
            return false;
        }
    }
}
