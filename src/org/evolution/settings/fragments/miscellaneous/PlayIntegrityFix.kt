/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.fragments.miscellaneous

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.internal.logging.nano.MetricsProto
import com.android.internal.util.evolution.PixelDeviceRepository
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.evolution.settings.fragments.miscellaneous.TrickyStore
import org.json.JSONObject

class PlayIntegrityFix : SettingsPreferenceFragment() {

    private val ui = PifUiState()

    private val isPifEnabled: Boolean
        get() = Settings.System.getInt(
            requireContext().contentResolver,
            PIF_ENABLED_KEY,
            if (android.os.SystemProperties.getBoolean(PIF_DEFAULT_PROP, true)) 1 else 0,
        ) != 0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activeConfigData: Map<String, String> = emptyMap()

    /** Profiles behind the open [PifDialog.DevicePicker], in the same order as its rows. */
    private var pickerProfiles: List<PixelDeviceRepository.PixelProfile> = emptyList()

    /** Runs once the [PifDialog.WipePlayStore] prompt is answered, whichever way. */
    private var pendingWipeDone: (() -> Unit)? = null

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                try {
                    val bytes = requireContext().contentResolver.openInputStream(uri)?.use { input ->
                        input.readNBytes(MAX_IMPORT_BYTES + 1)
                    } ?: ByteArray(0)
                    require(bytes.size <= MAX_IMPORT_BYTES) { getString(R.string.pif_file_too_large) }
                    // Strict decode so binary files are refused.
                    val content = try {
                        StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                    } catch (_: CharacterCodingException) {
                        throw IllegalArgumentException(getString(R.string.pif_not_a_config))
                    }
                    val normalized = normalizePifPayload(content)
                    val fp = JSONObject(normalized).optString("FINGERPRINT", "")
                    require(fp.isNotEmpty()) { getString(R.string.pif_not_a_config) }
                    require(PixelDeviceRepository.isValidFingerprint(fp)) {
                        getString(R.string.pif_invalid_fingerprint)
                    }
                    val stamped = JSONObject(normalized).apply {
                        put("manually_imported", true)
                    }.toString(2)
                    check(Settings.Secure.putString(
                        requireContext().contentResolver,
                        PIF_CONFIG_KEY,
                        stamped
                    )) { getString(R.string.pif_write_failed) }
                    try {
                        val patch = JSONObject(normalized).optString("SECURITY_PATCH")
                        if (patch.isNotEmpty()) {
                            updatePatchDateIfSimple(requireContext().contentResolver, patch)
                        }
                    } catch (_: Exception) {}
                    killGmsWithConfirmation {
                        toast(getString(R.string.pif_imported_as, PIF_CONFIG_NAME))
                        refreshStatus()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to import config", e)
                    toast(getString(R.string.pif_failed, e.message ?: ""))
                }
            }
        }
    }

    private val actions = object : PifActions {
        override fun onEnabledChange(enabled: Boolean) {
            Settings.System.putInt(
                requireContext().contentResolver, PIF_ENABLED_KEY, if (enabled) 1 else 0)
            ui.enabled = enabled
            if (enabled) autoFetchIfStale()
        }

        override fun onFetch() {
            ui.dialog = PifDialog.Channel(CHANNELS.indexOf(activeChannel()).coerceAtLeast(0))
        }

        override fun onPickChannel(index: Int) =
            fetchDevicesForChannel(CHANNELS.getOrElse(index) { PixelDeviceRepository.CHANNEL_CANARY })

        override fun onImport() {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            importLauncher.launch(intent)
        }

        override fun onDelete() = showDeleteDialog()

        override fun onResetAdvanced() = showResetAdvancedDialog()

        override fun onFixMismatches() = fixMismatches()

        override fun onFlagChange(name: String, value: Boolean) =
            updateConfigValue(name, if (value) "1" else "0")

        override fun onVendingFingerChange(value: String) =
            updateConfigValue("spoofVendingFinger", value)

        // The framework reads this as a level: 1 = SDK 32, N > 1 = SDK N, capped at the
        // real SDK. The switch writes 1 or 0.
        override fun onVendingSdkChange(value: Boolean) =
            updateConfigValue("spoofVendingSdk", if (value) "1" else "0")

        override fun onEditValue(key: String, value: String): String? = validateAndSaveEdit(key, value)

        override fun onConfirmResetAdvanced() = resetAdvanced()

        override fun onConfirmDelete() = deleteConfig()

        override fun onPickDevice(index: Int) {
            pickerProfiles.getOrNull(index)?.let { saveProfileAsPif(it) }
        }

        override fun onWipePlayStore(wipe: Boolean) {
            val done = pendingWipeDone
            pendingWipeDone = null
            if (wipe) wipeVendingData()
            done?.invoke()
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {}

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ExpressiveTheme {
                PlayIntegrityFixContent(state = ui, actions = actions)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requireActivity().title = getString(R.string.play_integrity_fix_title)
        refreshStatus()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        if (isPifEnabled && !isAutoFetchCooldownActive()) autoFetchIfStale()
    }

    private fun isAutoFetchCooldownActive(): Boolean {
        val last = Settings.Secure.getLong(
            requireContext().contentResolver, LAST_AUTO_FETCH_KEY, 0L)
        return last > 0L && System.currentTimeMillis() - last < 24 * 60 * 60 * 1000L
    }

    private fun markAutoFetchDone() {
        Settings.Secure.putLong(
            requireContext().contentResolver, LAST_AUTO_FETCH_KEY,
            System.currentTimeMillis()
        )
    }

    private fun clearAutoFetchCooldown() {
        Settings.Secure.putLong(
            requireContext().contentResolver, LAST_AUTO_FETCH_KEY, 0L)
    }

    private fun autoFetchIfStale() {
        if (!isPifEnabled) return
        val content = Settings.Secure.getString(
            requireContext().contentResolver, PIF_CONFIG_KEY
        )
        val config = try { JSONObject(content ?: "") } catch (_: Exception) { JSONObject() }

        // Same rules as AxSpoofManager.refreshPixelFingerprintIfStale(): manual configs
        // never, Canary once near expiry, Beta when a newer OTA is out, always on the
        // config's own channel. Not due — don't burn the daily cooldown.
        if (!PixelDeviceRepository.isRefreshDue(config)) return

        markAutoFetchDone()
        scope.launch {
            try {
                val ctx = requireContext()
                val matched = withContext(Dispatchers.IO) {
                    PixelDeviceRepository.findRefreshProfile(ctx, config)
                } ?: return@launch

                // Nothing to do when it is already the current fingerprint, or an older one.
                if (matched.fingerprint == config.optString("FINGERPRINT", "") ||
                    PixelDeviceRepository.isDowngrade(config, matched)) return@launch

                val toSave = buildProfileConfig(content, matched)
                Settings.Secure.putString(
                    requireContext().contentResolver,
                    PIF_CONFIG_KEY,
                    toSave.toString(2)
                )
                updatePatchDateIfSimple(requireContext().contentResolver, matched.securityPatch)
                // Background auto-fetch shouldn't interrupt with a dialog — stop GMS
                // only, skip the Play Store data wipe prompt.
                stopGmsPackages()
                refreshStatus()
            } catch (_: Exception) {}
        }
    }

    private fun refreshStatus() {
        val content = Settings.Secure.getString(requireContext().contentResolver, PIF_CONFIG_KEY)
        activeConfigData = if (!content.isNullOrEmpty()) readConfigData(content) else emptyMap()
        ui.enabled = isPifEnabled
        ui.config = activeConfigData
        ui.mismatches = findMismatches(activeConfigData)
        ui.patchAgeDays = PixelDeviceRepository
            .getPatchAgeDays(activeConfigData["SECURITY_PATCH"] ?: "")
        ui.daysLeft = activeConfigData["_canary_month"]?.takeIf { it.isNotEmpty() }?.let {
            PixelDeviceRepository.getDaysUntilExpiry(it, activeConfigData["_canary_release_date"])
        }
        ui.beta = activeChannel() == PixelDeviceRepository.CHANNEL_BETA
        val qpr = activeConfigData[PixelDeviceRepository.CONFIG_QPR_KEY]?.toIntOrNull() ?: 0
        ui.release = activeConfigData[PixelDeviceRepository.CONFIG_ANDROID_VERSION_KEY]
            ?.toIntOrNull()?.takeIf { it > 0 }
            ?.let { releaseLabel(it, qpr) }
    }

    /** Channel the active config was fetched from; Canary when it names none. */
    private fun activeChannel(): String =
        if (activeConfigData[PixelDeviceRepository.CONFIG_CHANNEL_KEY] ==
                PixelDeviceRepository.CHANNEL_BETA) {
            PixelDeviceRepository.CHANNEL_BETA
        } else {
            PixelDeviceRepository.CHANNEL_CANARY
        }

    /** "Android 17" or "Android 17 QPR1". */
    private fun releaseLabel(version: Int, qpr: Int): String =
        if (qpr > 0) getString(R.string.pif_android_version_qpr, version, qpr)
        else getString(R.string.pif_android_version, version)

    /** Drops every spoof* flag so the framework's defaults apply again. Keeps the fingerprint. */
    private fun showResetAdvancedDialog() {
        ui.dialog = PifDialog.ResetAdvanced
    }

    private fun resetAdvanced() {
        try {
            val existing = Settings.Secure.getString(
                requireContext().contentResolver, PIF_CONFIG_KEY)
            val json = JSONObject(existing ?: return)
            json.keys().asSequence().filter { it.startsWith("spoof") }.toList()
                .forEach { json.remove(it) }
            Settings.Secure.putString(
                requireContext().contentResolver, PIF_CONFIG_KEY, json.toString(2))
            stopGmsPackages()
            refreshStatus()
        } catch (e: Exception) {
            toast(getString(R.string.pif_failed, e.message ?: ""))
        }
    }

    /** Drops the mismatched keys, the framework then takes them from the fingerprint. */
    private fun fixMismatches() {
        try {
            val json = JSONObject(Settings.Secure.getString(
                requireContext().contentResolver, PIF_CONFIG_KEY) ?: return)
            findMismatches(activeConfigData).forEach { json.remove(it) }
            Settings.Secure.putString(
                requireContext().contentResolver, PIF_CONFIG_KEY, json.toString(2))
            stopGmsPackages()
            refreshStatus()
        } catch (e: Exception) {
            toast(getString(R.string.pif_failed, e.message ?: ""))
        }
    }

    /** Validates a hand-edited config value. Returns an error message, or null once saved. */
    private fun validateAndSaveEdit(key: String, raw: String): String? {
        val intKeys = setOf("DEVICE_INITIAL_SDK_INT", "SDK_INT")
        val v = raw.trim()
        if (v.isEmpty()) return "Value cannot be empty"
        if (key in intKeys && v.toIntOrNull() == null) return "Must be a valid integer"
        if (key == "FINGERPRINT" && !PixelDeviceRepository.isValidFingerprint(v)) {
            return getString(R.string.pif_invalid_fingerprint)
        }
        updateConfigValue(key, v, manualEdit = true)
        return null
    }

    private fun showDeleteDialog() {
        ui.dialog = PifDialog.Delete(PIF_CONFIG_NAME)
    }

    private fun deleteConfig() {
        try {
            Settings.Secure.putString(
                requireContext().contentResolver,
                PIF_CONFIG_KEY,
                null
            )
            clearAutoFetchCooldown()
            toast(getString(R.string.pif_deleted, PIF_CONFIG_NAME))
            refreshStatus()
        } catch (e: Exception) {
            toast(getString(R.string.pif_failed, e.message ?: ""))
        }
    }

    private fun fetchDevicesForChannel(channel: String) {
        ui.fetching = true

        scope.launch {
            try {
                val ctx = requireContext()
                val profiles = withContext(Dispatchers.IO) {
                    PixelDeviceRepository.getProfilesForChannel(ctx, channel, true)
                }

                if (profiles.isEmpty()) {
                    toast(getString(R.string.pif_failed, getString(R.string.pif_no_devices_found)))
                    return@launch
                }

                // The framework's order (chain kind, own device, freshness), so the
                // list matches what the auto-refresh would pick.
                val sortedProfiles = PixelDeviceRepository.sortProfiles(ctx, profiles)
                val recommended =
                    PixelDeviceRepository.getDefaultPifCodename(ctx, sortedProfiles)
                val suggested = suggestedDevices(sortedProfiles, currentInitialSdk())
                val modelNames = sortedProfiles.map {
                    val name = if (it.codename == recommended) {
                        "${it.model} — ${getString(R.string.pif_recommended_suffix)}"
                    } else {
                        it.model
                    }
                    if (it.device in suggested) getString(R.string.pif_device_suggested, name)
                    else name
                }
                // The release the channel is on goes above the list; a row only names its
                // own when it differs (an older beta kept for a dropped device, or a stable
                // build standing in for a device with no canary yet).
                val newest = sortedProfiles.filter { it.androidVersion > 0 }
                    .maxWithOrNull(compareBy({ it.androidVersion }, { it.qpr }))
                val summaries = sortedProfiles.map {
                    when {
                        it.source == PixelDeviceRepository.SOURCE_STABLE ->
                            getString(R.string.pif_stable_build)
                        it.androidVersion > 0 && newest != null &&
                            (it.androidVersion != newest.androidVersion || it.qpr != newest.qpr) ->
                            releaseLabel(it.androidVersion, it.qpr)
                        else -> null
                    }
                }
                // Preselect the device the active config already spoofs if it is on this
                // channel and still offered; otherwise the recommended one.
                val preselectedIndex = sortedProfiles
                    .indexOfFirst { channel == activeChannel() && it.device == activeConfigData["DEVICE"] }
                    .takeIf { it >= 0 }
                    ?: sortedProfiles.indexOfFirst { it.codename == recommended }
                        .let { if (it < 0) 0 else it }

                pickerProfiles = sortedProfiles
                ui.dialog = PifDialog.DevicePicker(
                    names = modelNames,
                    selected = preselectedIndex,
                    summaries = summaries,
                    subtitle = newest?.let { releaseLabel(it.androidVersion, it.qpr) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isAdded) toast(getString(R.string.pif_failed, e.message ?: ""))
            } finally {
                ui.fetching = false
            }
        }
    }

    private fun saveProfileAsPif(profile: PixelDeviceRepository.PixelProfile) {
        ui.fetching = true

        scope.launch {
            try {
                if (!isPifEnabled) return@launch
                if (!PixelDeviceRepository.isValidFingerprint(profile.fingerprint)) {
                    toast(getString(R.string.pif_failed, getString(R.string.pif_invalid_fingerprint)))
                    return@launch
                }
                val pifJson = buildProfileConfig(
                    Settings.Secure.getString(requireContext().contentResolver, PIF_CONFIG_KEY),
                    profile,
                )
                withContext(Dispatchers.IO) {
                    Settings.Secure.putString(
                        requireContext().contentResolver,
                        PIF_CONFIG_KEY,
                        pifJson.toString(2)
                    )
                    updatePatchDateIfSimple(requireContext().contentResolver, profile.securityPatch)
                }
                killGmsWithConfirmation {
                    toast(getString(R.string.pif_fetched_model, profile.model))
                    refreshStatus()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isAdded) toast(getString(R.string.pif_failed, e.message ?: ""))
            } finally {
                ui.fetching = false
            }
        }
    }

    /**
     * Updates a key-value pair in the active config stored in Settings.Secure.
     * If no config exists yet, creates a new JSON object with just this value.
     */
    private fun updateConfigValue(key: String, value: String, manualEdit: Boolean = false) {
        try {
            val existing = Settings.Secure.getString(requireContext().contentResolver, PIF_CONFIG_KEY)
            val json = try { JSONObject(existing ?: "") } catch (e: Exception) { JSONObject() }
            json.put(key, value)
            if (key == "FINGERPRINT") {
                // These describe the old fingerprint. Drop them so the framework derives them
                // from the new one (PlayIntegritySpoofService.deriveFieldsFromFingerprint).
                // MODEL and MANUFACTURER can't be derived and stay as edited.
                listOf("BRAND", "PRODUCT", "DEVICE", "ID", "INCREMENTAL", "TYPE", "TAGS",
                    "RELEASE", "_canary_month", "_canary_release_date",
                    PixelDeviceRepository.CONFIG_ANDROID_VERSION_KEY,
                    PixelDeviceRepository.CONFIG_QPR_KEY).forEach { json.remove(it) }
            }
            // A hand-edited field must survive the auto-refresh, which skips manually_imported.
            if (manualEdit) json.put("manually_imported", true)
            Settings.Secure.putString(
                requireContext().contentResolver,
                PIF_CONFIG_KEY,
                json.toString(2)
            )
            stopGmsPackages()
            refreshStatus()
        } catch (e: Exception) {
            toast(getString(R.string.pif_failed, e.message ?: ""))
        }
    }

    private fun stopGmsPackages() {
        try {
            val am = requireContext().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.forceStopPackage(VENDING_PACKAGE)
            am.forceStopPackage(DROIDGUARD_PACKAGE)
            am.forceStopPackage(GMS_PACKAGE)
            am.forceStopPackage(GMS_PERSISTENT_PACKAGE)
            am.forceStopPackage(RKPD_PACKAGE)
            am.forceStopPackage(GSF_PACKAGE)
            am.forceStopPackage(CONTACT_KEYS_PACKAGE)
            am.forceStopPackage(SAFETY_CORE_PACKAGE)
            am.forceStopPackage(VELVET_PACKAGE)
        } catch (_: Exception) {}
    }

    private fun wipeVendingData() {
        try {
            requireContext().packageManager.clearApplicationUserData(
                VENDING_PACKAGE, null)
        } catch (_: Exception) {}
    }

    /**
     * Force-stops the GMS/Vending package family immediately (no data loss, safe
     * to run without confirmation), then prompts before wiping Play Store app data,
     * since that's destructive (signed-in state, download queue, etc.) and the
     * fingerprint/config change itself doesn't strictly require it.
     */
    private fun killGmsWithConfirmation(onDone: () -> Unit) {
        stopGmsPackages()
        pendingWipeDone = onDone
        ui.dialog = PifDialog.WipePlayStore
    }

    private fun toast(msg: String) {
        val ctx = context ?: return
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.EVOLVER

    companion object {
        private const val TAG = "PlayIntegrityFix"
        private const val MAX_IMPORT_BYTES = 64 * 1024
        internal const val PIF_CONFIG_KEY = "spoof_pif_config"
        private const val PIF_CONFIG_NAME = "pif.json"
        private const val VENDING_PACKAGE           = "com.android.vending"
        private const val DROIDGUARD_PACKAGE        = "com.google.android.gms.unstable"
        private const val GMS_PACKAGE               = "com.google.android.gms"
        private const val GMS_PERSISTENT_PACKAGE    = "com.google.android.gms.persistent"
        private const val RKPD_PACKAGE              = "com.google.android.rkpdapp"
        private const val GSF_PACKAGE               = "com.google.android.gsf"
        private const val CONTACT_KEYS_PACKAGE      = "com.google.android.contactkeys"
        private const val SAFETY_CORE_PACKAGE       = "com.google.android.safetycore"
        private const val VELVET_PACKAGE            = "com.google.android.googlequicksearchbox"
        private const val PIF_ENABLED_KEY = "spoof_pif_enabled"
        private const val PIF_DEFAULT_PROP = "ro.evolution.spoof.pif"
        internal const val LAST_AUTO_FETCH_KEY = "spoof_pif_last_auto_fetch"

        /** Rows of the [PifDialog.Channel] picker, in order. */
        private val CHANNELS = listOf(
            PixelDeviceRepository.CHANNEL_CANARY,
            PixelDeviceRepository.CHANNEL_BETA,
        )

        /** Lowest launch SDK of any Pixel offered; older phones are matched to it. */
        private const val MIN_PIXEL_INITIAL_SDK = 31

        /** The SDK level this phone first shipped with. */
        private fun currentInitialSdk(): Int =
            Build.VERSION.DEVICE_INITIAL_SDK_INT.takeIf { it > 0 } ?: Build.VERSION.SDK_INT

        /**
         * Codenames in [profiles] whose launch SDK best matches [deviceInitialSdk]: the
         * closest level offered, the lower one on a tie. Phones at or below 31 are matched
         * as 31, so oriole/raven are preferred, then bluejay. Display only: it never
         * changes the order or which device is recommended.
         */
        private fun suggestedDevices(
            profiles: List<PixelDeviceRepository.PixelProfile>,
            deviceInitialSdk: Int,
        ): Set<String> {
            val levels = profiles.associate {
                it.device to PixelDeviceRepository.getInitialSdkInt(it.device).toIntOrNull()
            }
            val offered = levels.values.filterNotNull().distinct()
            if (offered.isEmpty()) return emptySet()
            val target = deviceInitialSdk.coerceAtLeast(MIN_PIXEL_INITIAL_SDK)
            val best = offered.minWith(compareBy<Int>({ abs(it - target) }, { it }))
            return levels.filterValues { it == best }.keys
        }

        /** Furthest the security patch may be from the date in the build ID. */
        private const val MAX_PATCH_DISTANCE_DAYS = 60

        /**
         * Keys of [config] that say something else than its fingerprint, which happens when
         * one of them is edited or imported alone. Missing keys are fine, the framework
         * derives them. MODEL can't be checked, the fingerprint doesn't carry it.
         */
        private fun findMismatches(config: Map<String, String>): List<String> {
            // brand/product/device:release/id/incremental:type/tags
            val parts = config["FINGERPRINT"].orEmpty().split('/', ':')
            if (parts.size != 8) return emptyList()
            val expected = listOf(
                "BRAND" to parts[0], "PRODUCT" to parts[1], "DEVICE" to parts[2],
                "ID" to parts[4], "INCREMENTAL" to parts[5], "TYPE" to parts[6],
                "TAGS" to parts[7],
            )
            val result = expected.filter { (key, value) ->
                val configured = config[key]
                !configured.isNullOrEmpty() && configured != value
            }.map { it.first }.toMutableList()

            val patchAge = PixelDeviceRepository.getPatchAgeDays(config["SECURITY_PATCH"].orEmpty())
            val buildAge = PixelDeviceRepository.securityPatchFromBuildId(parts[4])
                ?.let { PixelDeviceRepository.getPatchAgeDays(it) }
            if (patchAge != null && buildAge != null &&
                abs(patchAge - buildAge) > MAX_PATCH_DISTANCE_DAYS) {
                result += "SECURITY_PATCH"
            }
            return result
        }

        private data class Flag(val name: String, val default: Boolean)

        // PIFork's advanced flags with the framework's defaults (PlayIntegritySpoofService).
        // spoofProvider is off there, where PIFork defaults it to on, because it would bypass
        // the keybox attestation done in the same call.
        // PIXEL_DEVICE_GENERATION removed — use PixelDeviceRepository.GENERATION_ORDER

        /**
         * Config for [profile]. Only the spoof flags (spoofVendingFinger,
         * spoofVendingSdk, ...) and log settings are carried over from [existing],
         * so picking or refreshing a fingerprint doesn't silently put them back to
         * the service's defaults; everything describing the old fingerprint is
         * dropped.
         */
        private fun buildProfileConfig(
            existing: String?,
            profile: PixelDeviceRepository.PixelProfile,
        ): JSONObject {
            val old = try { JSONObject(existing ?: "") } catch (_: Exception) { JSONObject() }
            return JSONObject().apply {
                old.keys().asSequence()
                    .filter { it.startsWith("spoof") || it == "verboseLogs" || it == "DEBUG" }
                    .forEach { put(it, old.get(it)) }
                put("MANUFACTURER", profile.brand.replaceFirstChar { it.uppercase() })
                put("BRAND", profile.brand)
                put("MODEL", profile.model)
                put("PRODUCT", profile.product)
                put("DEVICE", profile.device)
                put("FINGERPRINT", profile.fingerprint)
                put("SECURITY_PATCH", profile.securityPatch)
                put("DEVICE_INITIAL_SDK_INT", PixelDeviceRepository.getInitialSdkInt(profile.device))
                // Channel, release and canary expiry, shared with AxSpoofManager.
                PixelDeviceRepository.putProfileMetadata(this, profile)
                put("manually_imported", false)
            }
        }

        /**
         * Writes [patch] to PATCH_KEY only when the existing value is empty or
         * a plain YYYY-MM-DD date. Per-package block content (lines containing
         * '[', '=', or 'system=no') is preserved unchanged so that TEE-SIM
         * style configs are not overwritten by canary auto-fetch.
         */
        private fun updatePatchDateIfSimple(
            resolver: android.content.ContentResolver,
            patch: String,
        ) {
            val existing = Settings.Secure.getString(resolver, TrickyStore.PATCH_KEY) ?: ""
            val isSimple = existing.isEmpty() ||
                existing.trim().matches(Regex("""\d{4}-\d{2}-\d{2}"""))
            if (isSimple) {
                Settings.Secure.putString(resolver, TrickyStore.PATCH_KEY, patch)
            }
        }

        /**
         * Given a canary month string (YYYY-MM), estimates the expiry date as
         * ~6 weeks from the 1st of that month (or from [releaseDate] when known)
         * and returns a human-readable string: "expires YYYY-MM-DD" or
         * "expired YYYY-MM-DD" if past.
         */
        private fun getCanaryExpiryString(canaryMonth: String, releaseDate: String? = null): String? {
            val daysLeft = PixelDeviceRepository.getDaysUntilExpiry(canaryMonth, releaseDate) ?: return null
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val expiry = java.util.Date(System.currentTimeMillis() + daysLeft * 24 * 60 * 60 * 1000)
            val expiryStr = sdf.format(expiry)
            return if (daysLeft < 0) "expired $expiryStr" else "expires $expiryStr"
        }

        /**
         * Reads the config from a JSON string (stored in Settings.Secure).
         * Also handles legacy prop-format strings in case an old value is present.
         */
        private fun readConfigData(content: String): Map<String, String> {
            return try {
                val result = mutableMapOf<String, String>()
                val trimmed = content.trim()
                if (trimmed.startsWith("{")) {
                    val json = JSONObject(trimmed)
                    json.keys().forEach { key -> result[key] = json.optString(key, "") }
                } else {
                    trimmed.lines().forEach { line ->
                        val l = line.trim()
                        if (l.isNotEmpty() && !l.startsWith("#") && !l.startsWith("//")) {
                            val eq = l.indexOf('=')
                            if (eq > 0) {
                                result[l.substring(0, eq).trim()] =
                                    l.substring(eq + 1).substringBefore('#').trim()
                            }
                        }
                    }
                }
                result
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read config", e)
                emptyMap()
            }
        }

        /**
         * Validates an imported PIF payload (JSON or prop-format) and normalises it
         * to a JSON string for Settings.Secure. Throws if the payload is empty or
         * malformed, so a broken file is never stored.
         */
        private fun normalizePifPayload(raw: String): String {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "Config file is empty" }

            val json = if (trimmed.startsWith("{")) {
                JSONObject(trimmed)
            } else {
                JSONObject().apply {
                    trimmed.lines().forEach { line ->
                        val stripped = line.trim()
                        if (stripped.isEmpty() || stripped.startsWith("#") || stripped.startsWith("//")) return@forEach
                        val eq = stripped.indexOf('=')
                        if (eq > 0) {
                            val key = stripped.substring(0, eq).trim()
                            val value = stripped.substring(eq + 1).trim().substringBefore('#').trim()
                            if (key.isNotEmpty()) put(key, value)
                        }
                    }
                }
            }

            require(json.length() > 0) { "Config file has no valid entries" }
            return json.toString(2)
        }
    }
}
