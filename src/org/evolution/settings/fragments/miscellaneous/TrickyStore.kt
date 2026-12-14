/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.fragments.miscellaneous

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemProperties
import android.os.UserHandle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.settings.core.SubSettingLauncher
import android.provider.Settings
import android.security.trickystore.KeyBoxManager
import android.security.trickystore.TrickyStoreService
import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.android.internal.logging.nano.MetricsProto
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class TrickyStore : SettingsPreferenceFragment() {

    private val ui = TsUiState()

    // ----- Revocation status enum -------------------------------------------

    private enum class RevocationStatus {
        UNKNOWN, CHECKING, VALID, REVOKED, SUSPENDED, EXPIRING_SOON,
        CHAIN_INVALID, UNTRUSTED_ROOT
    }

    // ---- State --------------------------------------------------------------

    private var currentRevocationStatus: RevocationStatus = RevocationStatus.UNKNOWN
    private var currentRevocationReason: String = ""   // e.g. "KEY_COMPROMISE"
    private var isCheckInProgress = false
    private var isKeyboxPickerOpen = false

    // Set by a manual keybox import; consumed once the revocation check that follows it
    // finishes, so the Play Store wipe prompt never competes with a keep/replace dialog.
    private var offerWipeAfterCheck = false

    // Revision of the last device RKP keybox seen by the poll loop.
    private var lastDuckRkpRevision = -1L
    private var detailsJob: Job? = null
    // Set once the framework has reported device RKP as unavailable on this device.
    private var duckRkpUnsupported = false

    // ---- Trust anchors (SHA-256 of DER-encoded cert) ------------------------

    companion object {
        private const val TAG = "TrickyStore"

        private val PACKAGE_REGEX = Regex("""[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)*""")
        private val TARGET_LINE_REGEX = Regex("""[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)*\s*[?!-]?""")

        // Mode strings TrickyStoreService.parseTargetsJson accepts; anything else there
        // falls back to AUTO, so the UI refuses it rather than let it degrade silently.
        private val VALID_TARGET_MODES = setOf("AUTO", "LEAF_HACK", "GENERATE", "SKIP")

        // Fallback trust anchors, used only if the live roots fetch fails and
        // no cached copy exists yet. Google may add/rotate roots at any time;
        // the live fetch from ROOTS_URL is the source of truth, this list
        // exists purely so first-run/offline behaviour degrades safely
        // instead of trusting nothing.
        // Google Hardware Attestation Root (RSA-4096), original 2019 issuance
        private const val FALLBACK_ROOT_RSA_2019_SHA256 =
            "1EF1A04B8BA58AB94589AC498C8982A783F24EA7307E0159A0C3A73B377D87CC"
        // Google Hardware Attestation Root (RSA-4096), reissued 2022
        private const val FALLBACK_ROOT_RSA_2022_SHA256 =
            "CEDB1CB6DC896AE5EC797348BCE9286753C2B38EE71CE0FBE34A9A1248800DFC"
        // Google Hardware Attestation Root (EC P-384) "Key Attestation CA1", 2025
        private const val FALLBACK_ROOT_EC_2025_SHA256 =
            "6D9DB4CE6C5C0B293166D08986E05774A8776CEB525D9E4329520DE12BA4BCC0"

        private const val ROOTS_URL = "https://android.googleapis.com/attestation/root"
        private const val ROOTS_CACHE_KEY       = "spoof_trickystore_cached_roots"
        private const val ROOTS_CACHED_AT_KEY   = "spoof_trickystore_roots_cached_at"
        private val ROOTS_CACHE_TTL_MS = TimeUnit.DAYS.toMillis(30)

        // Keys & setting names
        private const val KEYBOX_KEY                 = "spoof_trickystore_keybox"
        private const val KEYBOX_SOURCE_KEY          = "spoof_trickystore_keybox_source"
        private const val KEYBOX_SOURCE_OFFICIAL     = "official"
        private const val KEYBOX_SOURCE_USER         = "user"
        private const val TARGET_KEY                 = TrickyStoreAppSettings.TARGET_KEY
        private const val MAX_TARGETS_BYTES          = 256 * 1024
        internal const val PATCH_KEY                 = "spoof_trickystore_patch"
        // The patch level keys the framework reads, in both the text and the JSON format.
        private val PATCH_KEYS = setOf("system", "vendor", "boot", "all")
        private const val LAST_FETCHED_KEY           = "spoof_trickystore_last_fetched"
        private const val LAST_REVOCATION_CHECK_KEY  = "spoof_trickystore_last_revocation_check"
        private const val LAST_NO_VALID_KEY          = "spoof_trickystore_last_no_valid"
        private const val LAST_REVOCATION_STATUS_KEY = "spoof_trickystore_last_revocation_status"
        private const val LAST_REVOCATION_REASON_KEY = "spoof_trickystore_last_revocation_reason"

        private const val CACHED_REVOKED_SERIALS_KEY = "spoof_trickystore_cached_revoked_serials"
        private const val CACHED_REVOKED_AT_KEY       = "spoof_trickystore_cached_revoked_at"
        private val CACHE_TRUST_WINDOW_MS = TimeUnit.DAYS.toMillis(7)

        private const val TRICKYSTORE_ENABLED_KEY    = "spoof_trickystore_enabled"
        private const val TRICKYSTORE_DEFAULT_PROP   = "ro.evolution.spoof.trickystore"
        private const val AUTO_TARGET_KEY            = "spoof_trickystore_auto_target"
        private const val KEYBOX_ALERTS_KEY          = "spoof_trickystore_keybox_alerts"
        private const val DUCK_RKP_ENABLED_KEY       = "spoof_duck_rkp_enabled"

        private const val VENDING_PACKAGE            = "com.android.vending"
        private const val DROIDGUARD_PACKAGE         = "com.google.android.gms.unstable"
        private const val GMS_PACKAGE                = "com.google.android.gms"
        private const val GMS_PERSISTENT_PACKAGE     = "com.google.android.gms.persistent"
        private const val RKPD_PACKAGE               = "com.google.android.rkpdapp"
        private const val GSF_PACKAGE                = "com.google.android.gsf"
        private const val CONTACT_KEYS_PACKAGE       = "com.google.android.contactkeys"
        private const val SAFETY_CORE_PACKAGE        = "com.google.android.safetycore"
        private const val VELVET_PACKAGE             = "com.google.android.googlequicksearchbox"

        private const val REVOCATION_URL     =
            "https://android.googleapis.com/attestation/status?encrypted=0"
        private const val OFFICIAL_KEYBOX_URL =
            "https://gitea.com/Evolution-X/keybox/raw/branch/main/keybox.xml"

        /** Warn user when the leaf cert expires within this window. */
        private val EXPIRY_WARN_MS = TimeUnit.DAYS.toMillis(7)

        /**
         * Puts the spoofing settings back to a fresh-install state: the PIF
         * config, patch level and GameProps config are cleared and the
         * TrickyStore target list is reseeded with the defaults. The keybox is
         * kept, since it may be the user's own and the official one is kept
         * current by AxSpoofManager anyway. Mirrors AlwaysStrong's
         * reset_defaults.sh, which also keeps the keybox.
         *
         * Nothing is fetched here. AxSpoofManager watches the PIF config and,
         * a few seconds after it goes empty, refreshes the fingerprint and patch
         * level itself (from the built-in profiles when offline). Order matters
         * for that: the fetch cooldown is zeroed first and the PIF config is
         * cleared last, so the refresh sees a fully reset state.
         */
        @JvmStatic
        fun resetAllSpoofDefaults(context: Context) {
            val resolver = context.contentResolver
            Settings.Secure.putLong(resolver, PlayIntegrityFix.LAST_AUTO_FETCH_KEY, 0L)
            Settings.Secure.putString(
                resolver, TARGET_KEY, TrickyStoreAppSettings.buildDefaultTargetSeed())
            Settings.Secure.putString(resolver, PATCH_KEY, "")
            Settings.Secure.putString(resolver, Settings.Secure.SPOOF_GAMEPROPS_CONFIG, "")
            Settings.Secure.putString(resolver, PlayIntegrityFix.PIF_CONFIG_KEY, "")
        }
    }

    // ---- Properties ---------------------------------------------------------

    private val isTrickyStoreEnabled: Boolean
        get() = Settings.System.getInt(
            requireContext().contentResolver,
            TRICKYSTORE_ENABLED_KEY,
            if (SystemProperties.getBoolean(TRICKYSTORE_DEFAULT_PROP, true)) 1 else 0,
        ) != 0

    // ---- Activity-result launchers ------------------------------------------

    private val keyboxPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isKeyboxPickerOpen = false
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        result.data?.data?.let { uri -> importKeybox(uri) }
    }

    private val keyboxExport = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        val ctx = requireContext()
        val generated = ui.rkpActive
        lifecycleScope.launch {
            try {
                val xml = withContext(Dispatchers.IO) { exportableKeybox(ctx, generated) }
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(xml.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalArgumentException("Could not save the keybox")
                }
                if (isAdded) toast(getString(R.string.ts_keybox_exported))
            } catch (e: Exception) {
                if (isAdded) {
                    toast(getString(R.string.ts_keybox_extract_failed, e.message ?: ""))
                }
            }
        }
    }

    /**
     * The stored keybox, reduced to the document Tricky Store loads. The same
     * check runs on import, so a saved file is accepted on another phone.
     */
    private fun exportableKeybox(context: Context, generated: Boolean): String {
        // Device RKP keeps its keybox in the framework, not in Settings.
        val stored = if (generated) {
            ActivityManager.getService().spoofTrickyStoreKeyBox
        } else {
            Settings.Secure.getString(context.contentResolver, KEYBOX_KEY)
        }
        val decoded = TrickyStoreService.decodeKeybox(stored ?: "")
            ?: throw IllegalArgumentException("No keybox is stored")
        val xml = KeyBoxManager.extract(decoded.toByteArray(Charsets.UTF_8))
        val problem = KeyBoxManager.validate(xml)
        if (problem != null) throw IllegalArgumentException(problem)
        return xml
    }

    /**
     * Keybox management and Duck RKP share this importer. A plain keybox XML file
     * is stored as that document. A capture is reduced to the keybox XML inside it,
     * or to a keybox built from PEM keys and certificates, before the framework
     * loader checks it.
     */
    private fun importKeybox(uri: Uri) {
        val ctx = requireContext()
        lifecycleScope.launch {
            try {
                val xml = withContext(Dispatchers.IO) {
                    KeyBoxManager.extract(readCapture(ctx, uri))
                }
                // Dry run of the framework's own loader: refuse a keybox it would reject
                // instead of storing something that silently never takes effect.
                val problem = withContext(Dispatchers.IO) { KeyBoxManager.validate(xml) }
                if (!isAdded) return@launch
                if (problem != null) {
                    toast(getString(R.string.ts_keybox_extract_failed, problem))
                    return@launch
                }
                val encoded = Base64.encodeToString(
                    xml.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                putSecure(KEYBOX_KEY, encoded)
                Settings.Secure.putString(
                    ctx.contentResolver, KEYBOX_SOURCE_KEY, KEYBOX_SOURCE_USER)
                saveLastFetchedTimestamp()
                killGms()
                toast(getString(R.string.ts_keybox_imported))
                currentRevocationStatus = RevocationStatus.UNKNOWN
                currentRevocationReason = ""
                Settings.Secure.putString(
                    ctx.contentResolver, LAST_REVOCATION_STATUS_KEY, "")
                refreshStatus()
                offerWipeAfterCheck = true
                checkKeyboxRevocation()
            } catch (e: Exception) {
                if (isAdded) {
                    toast(getString(R.string.ts_keybox_extract_failed, e.message ?: ""))
                }
            }
        }
    }

    private fun readCapture(context: Context, uri: Uri): ByteArray {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                total += n
                if (total > 256 * 1024) {
                    throw IllegalArgumentException("Capture is larger than 256 KiB")
                }
                out.write(chunk, 0, n)
            }
            return out.toByteArray()
        }
        return ByteArray(0)
    }

    private fun readImport(uri: Uri, maxBytes: Int): String {
        val bytes = requireContext().contentResolver.openInputStream(uri)
            ?.use { it.readNBytes(maxBytes + 1) } ?: ByteArray(0)
        require(bytes.size <= maxBytes) { getString(R.string.ts_file_too_large) }
        return bytes.toString(StandardCharsets.UTF_8)
    }

    private fun putSecure(key: String, value: String) =
        check(Settings.Secure.putString(requireContext().contentResolver, key, value)) {
            getString(R.string.ts_write_failed)
        }

    private val targetPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        result.data?.data?.let { uri ->
            try {
                importTargets(readImport(uri, MAX_TARGETS_BYTES))
            } catch (e: Exception) {
                toast(getString(R.string.ts_failed, e.message ?: ""))
            }
        }
    }

    /**
     * Accepts the framework's two target formats: one package per line with an optional
     * mode suffix (`?` leaf, `!` cert, `-` skip, `#` comments), or a JSON array of
     * {"package", "mode"} objects. Anything else is refused instead of being stored.
     */
    private fun importTargets(raw: String) {
        val text = raw.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) {
            toast(getString(R.string.ts_target_list_invalid, "-"))
            return
        }
        if (text.startsWith("[")) {
            try {
                val array = JSONArray(text)
                for (i in 0 until array.length()) {
                    val obj = array.get(i) as JSONObject
                    val pkg = obj.getString("package")
                    require(PACKAGE_REGEX.matches(pkg)) { pkg }
                    obj.optString("mode").takeIf { it.isNotEmpty() }?.let { mode ->
                        require(mode.uppercase() in VALID_TARGET_MODES) { "mode: $mode" }
                    }
                }
            } catch (e: Exception) {
                toast(getString(R.string.ts_target_list_invalid, e.message ?: "JSON"))
                return
            }
        } else {
            val bad = text.lines().map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !TARGET_LINE_REGEX.matches(it) }
            if (bad != null) {
                toast(getString(R.string.ts_target_list_invalid, bad))
                return
            }
        }
        putSecure(TARGET_KEY, text)
        toast(getString(R.string.ts_target_list_imported))
        refreshStatus()
    }

    // ---- Lifecycle ----------------------------------------------------------

    private val actions = object : TsActions {
        override fun onEnabledChange(enabled: Boolean) {
            Settings.System.putInt(
                requireContext().contentResolver, TRICKYSTORE_ENABLED_KEY, if (enabled) 1 else 0)
            ui.enabled = enabled
            if (enabled) refreshStatus()
        }

        override fun onAutoTargetChange(enabled: Boolean) {
            Settings.System.putInt(
                requireContext().contentResolver, AUTO_TARGET_KEY, if (enabled) 1 else 0)
            ui.autoTarget = enabled
        }

        // Read by frameworks' KeyboxAlerts, which posts and clears the notifications.
        override fun onKeyboxAlertsChange(enabled: Boolean) {
            Settings.Secure.putInt(
                requireContext().contentResolver, KEYBOX_ALERTS_KEY, if (enabled) 1 else 0)
            ui.keyboxAlerts = enabled
        }

        override fun onFetchKeybox() = fetchOfficialKeybox()

        override fun onImportKeybox() {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            isKeyboxPickerOpen = true
            keyboxPicker.launch(intent)
        }

        override fun onExportKeybox() {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/xml"
                putExtra(Intent.EXTRA_TITLE, "keybox.xml")
            }
            keyboxExport.launch(intent)
        }

        override fun onDeleteKeybox() = showDeleteKeyboxDialog()

        override fun onCheckRevocation() = checkKeyboxRevocation()

        override fun onManageTargets() {
            SubSettingLauncher(requireContext())
                .setDestination(TrickyStoreAppSettings::class.java.name)
                .setTitleRes(R.string.ts_manage_target_apps)
                .setSourceMetricsCategory(getMetricsCategory())
                .launch()
        }

        override fun onImportTargets() {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/*"
            }
            targetPicker.launch(intent)
        }

        override fun onEditPatch() = showPatchDateDialog()

        override fun onConfirmDeleteKeybox() = deleteKeybox()

        // Explicit request: ignore the cooldown, keep the old keybox on failure
        override fun onReplaceKeybox() = fetchOfficialKeybox(silent = false)

        override fun onSavePatch(value: String): String? {
            if (value.isNotEmpty() && !isValidPatchContent(value)) {
                return getString(R.string.ts_invalid_patch_date)
            }
            Settings.Secure.putString(requireContext().contentResolver, PATCH_KEY, value)
            refreshStatus()
            return null
        }

        override fun onWipePlayStore(wipe: Boolean) {
            if (!wipe) return
            try {
                requireContext().packageManager.clearApplicationUserData(VENDING_PACKAGE, null)
            } catch (_: Exception) {}
        }

        override fun onRkpEnabledChange(enabled: Boolean) =
            changeDuckRkp { ActivityManager.getService().setDuckRkpEnabled(enabled) }

        override fun onRkpProvision() =
            changeDuckRkp { ActivityManager.getService().provisionDuckRkp() }

        override fun onRkpDiagnostics() {
            val report = ui.rkpDiagnostics ?: return
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_TEXT, report)
            }
            runCatching {
                startActivity(Intent.createChooser(intent, getString(R.string.ts_rkp_diagnostics)))
            }.onFailure { toast(getString(R.string.ts_rkp_action_failed)) }
        }

        override fun onDeletePatch() {
            Settings.Secure.putString(requireContext().contentResolver, PATCH_KEY, "")
            refreshStatus()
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
                TrickyStoreContent(state = ui, actions = actions)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requireActivity().title = getString(R.string.tricky_store_title)

        // Restore persisted status
        currentRevocationStatus = when (
            Settings.Secure.getString(
                requireContext().contentResolver, LAST_REVOCATION_STATUS_KEY)
        ) {
            "VALID"          -> RevocationStatus.VALID
            "REVOKED"        -> RevocationStatus.REVOKED
            "SUSPENDED"      -> RevocationStatus.SUSPENDED
            "EXPIRING_SOON"  -> RevocationStatus.EXPIRING_SOON
            "CHAIN_INVALID"  -> RevocationStatus.CHAIN_INVALID
            "UNTRUSTED_ROOT" -> RevocationStatus.UNTRUSTED_ROOT
            else             -> RevocationStatus.UNKNOWN
        }
        currentRevocationReason = Settings.Secure.getString(
            requireContext().contentResolver, LAST_REVOCATION_REASON_KEY) ?: ""

        refreshStatus()
        startDuckRkpPolling()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        if (!isTrickyStoreEnabled) return

        val lastChecked = Settings.Secure.getLong(
            requireContext().contentResolver, LAST_REVOCATION_CHECK_KEY, 0L)
        val overADay = System.currentTimeMillis() - lastChecked > TimeUnit.HOURS.toMillis(24)
        if (overADay && !isCheckInProgress && !isDuckRkpEnabled()) {
            checkKeyboxRevocation()
        } else {
            autoFetchIfNoKeybox()
        }
    }

    // ---- UI refresh ---------------------------------------------------------

    private fun refreshStatus() {
        val resolver = requireContext().contentResolver
        val keyboxExists = !Settings.Secure.getString(resolver, KEYBOX_KEY).isNullOrEmpty()

        // Count only installed targets: uninstalled defaults stay in the stored list so they
        // apply once installed, but they aren't "configured" from the user's view.
        val targets = TrickyStoreAppSettings.installedTargets(
            requireContext().packageManager,
            TrickyStoreAppSettings.parseTargetList(Settings.Secure.getString(resolver, TARGET_KEY)),
        )
        ui.enabled = isTrickyStoreEnabled
        ui.autoTarget = Settings.System.getInt(resolver, AUTO_TARGET_KEY, 0) != 0
        ui.keyboxAlerts = Settings.Secure.getInt(resolver, KEYBOX_ALERTS_KEY, 1) != 0
        ui.keyboxExists = keyboxExists
        ui.targetCount = targets.size

        val patchDate = Settings.Secure.getString(resolver, PATCH_KEY)
        ui.patchStale = !patchDate.isNullOrEmpty() && isPatchDateStale(patchDate)
        ui.patchSummary =
            if (!patchDate.isNullOrEmpty()) {
                if (ui.patchStale) getString(R.string.ts_patch_stale_warning, patchDate)
                else patchDate
            } else {
                getString(R.string.ts_no_patch)
            }

        ui.verificationSummary = buildVerificationSummary(targets)
        refreshKeyboxDetails()

        applyRevocationUi(currentRevocationStatus, currentRevocationReason)
        updateFetchButtonState(keyboxExists)
    }

    /**
     * Describes whichever keybox is in use. Device RKP keeps its generated keybox in
     * the framework, not in Settings, so it is read from there while RKP is active.
     */
    private fun refreshKeyboxDetails() {
        val ctx = context ?: return
        val generated = ui.rkpActive
        detailsJob?.cancel()
        detailsJob = lifecycleScope.launch {
            val details = withContext(Dispatchers.IO) {
                runCatching {
                    val stored = if (generated) {
                        ActivityManager.getService().spoofTrickyStoreKeyBox
                    } else {
                        Settings.Secure.getString(ctx.contentResolver, KEYBOX_KEY)
                    }
                    stored?.takeIf { it.isNotEmpty() }
                        ?.let { TrickyStoreService.decodeKeybox(it) }
                        ?.let { KeyboxDetails.analyze(it) }
                }.getOrNull()
            }
            if (isAdded) ui.details = details
        }
    }

    private fun applyRevocationUi(status: RevocationStatus, reason: String = "") {
        if (!isAdded) return

        val reasonSuffix = if (reason.isNotEmpty()) " ($reason)" else ""

        // Chip label, chip tone and the descriptive summary for each status.
        val (chip, tone, summary) = when (status) {
            RevocationStatus.VALID -> Triple(
                getString(R.string.ts_chip_valid), ExpressiveTone.Positive,
                getString(R.string.ts_revocation_valid))
            RevocationStatus.REVOKED -> Triple(
                getString(R.string.ts_revocation_revoked, ""), ExpressiveTone.Negative,
                getString(R.string.ts_revocation_revoked, reasonSuffix))
            RevocationStatus.SUSPENDED -> Triple(
                getString(R.string.ts_revocation_suspended, ""), ExpressiveTone.Warning,
                getString(R.string.ts_revocation_suspended, reasonSuffix))
            RevocationStatus.EXPIRING_SOON -> Triple(
                getString(R.string.ts_chip_expiring), ExpressiveTone.Warning,
                getString(R.string.ts_revocation_expiring_soon))
            RevocationStatus.CHAIN_INVALID -> Triple(
                getString(R.string.ts_chip_invalid), ExpressiveTone.Negative,
                getString(R.string.ts_revocation_chain_invalid))
            RevocationStatus.UNTRUSTED_ROOT -> Triple(
                getString(R.string.ts_chip_unknown_root), ExpressiveTone.Warning,
                getString(R.string.ts_revocation_untrusted_root))
            RevocationStatus.CHECKING -> Triple(
                getString(R.string.ts_chip_checking), ExpressiveTone.Neutral,
                getString(R.string.ts_revocation_checking))
            RevocationStatus.UNKNOWN -> Triple(
                getString(R.string.ts_chip_unchecked), ExpressiveTone.Neutral,
                if (!Settings.Secure.getString(
                        requireContext().contentResolver, KEYBOX_KEY).isNullOrEmpty())
                    getString(R.string.ts_revocation_not_yet_checked)
                else
                    getString(R.string.ts_revocation_no_keybox))
        }

        ui.revocationChip = chip
        ui.revocationTone = tone
        ui.revocationChecking = status == RevocationStatus.CHECKING
        val lastChecked = getLastRevocationCheckedFormatted()
        ui.revocationSummary = if (status == RevocationStatus.CHECKING || lastChecked == null)
            summary
        else
            "$summary\n${getString(R.string.ts_revocation_last_checked, lastChecked)}"
    }

    private fun updateFetchButtonState(keyboxExists: Boolean) {
        ui.fetching = false
        val isBlockingStatus = currentRevocationStatus == RevocationStatus.VALID

        if (isBlockingStatus) {
            ui.fetchEnabled = false
            ui.fetchSummary = getString(R.string.ts_fetch_keybox_blocked)
        } else {
            ui.fetchEnabled = true
            val timestamp = getLastFetchedFormatted()
            ui.fetchSummary = if (timestamp != null && keyboxExists)
                getString(R.string.ts_fetch_keybox_last_fetched, timestamp)
            else
                getString(R.string.ts_fetch_keybox_summary)
        }
    }

    // ---- Revocation check ---------------------------------------------------

    private fun checkKeyboxRevocation() {
        if (isCheckInProgress) return
        val raw = Settings.Secure.getString(requireContext().contentResolver, KEYBOX_KEY)
        if (raw.isNullOrEmpty()) {
            currentRevocationStatus = RevocationStatus.UNKNOWN
            currentRevocationReason = ""
            applyRevocationUi(RevocationStatus.UNKNOWN)
            updateFetchButtonState(keyboxExists = false)
            autoFetchIfNoKeybox()
            return
        }

        isCheckInProgress = true
        currentRevocationStatus = RevocationStatus.CHECKING
        applyRevocationUi(RevocationStatus.CHECKING)
        updateFetchButtonState(keyboxExists = true)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { performRevocationCheck(raw) }
            }
            isCheckInProgress = false
            if (!isAdded) return@launch

            result.fold(
                onSuccess = { (status, reason) ->
                    currentRevocationStatus = status
                    currentRevocationReason = reason

                    if (status != RevocationStatus.UNKNOWN) {
                        Settings.Secure.putLong(
                            requireContext().contentResolver,
                            LAST_REVOCATION_CHECK_KEY, System.currentTimeMillis())
                        Settings.Secure.putString(
                            requireContext().contentResolver,
                            LAST_REVOCATION_STATUS_KEY, status.name)
                        Settings.Secure.putString(
                            requireContext().contentResolver,
                            LAST_REVOCATION_REASON_KEY, reason)
                    }

                    applyRevocationUi(status, reason)
                    updateFetchButtonState(keyboxExists = true)
                    refreshStatus()  // update keybox-info row too

                    handleActionableStatus(status)
                    offerWipeIfPending(status)
                },
                onFailure = { e ->
                    ui.revocationChecking = false
                    ui.revocationSummary = getString(R.string.ts_revocation_error, e.message)
                    offerWipeIfPending(null)
                }
            )
        }
    }

    private fun handleActionableStatus(status: RevocationStatus) {
        when (status) {
            RevocationStatus.REVOKED, RevocationStatus.SUSPENDED -> {
                // Never wipe here: a revoked keybox may still be better than none.
                // fetchOfficialKeybox swaps it only once a non-revoked, unexpired
                // replacement has been fetched.
                toast(getString(
                    if (status == RevocationStatus.REVOKED)
                        R.string.ts_fetch_keybox_revoked_refetch
                    else
                        R.string.ts_fetch_keybox_suspended_refetch
                ))
                if (!isNoValidCooldownActive()) fetchOfficialKeybox(silent = true)
            }
            RevocationStatus.EXPIRING_SOON -> {
                showExpiringSoonDialog()
            }
            RevocationStatus.CHAIN_INVALID -> {
                if (isUserImportedKeybox()) showChainInvalidDialog()
                // else: official keybox with chain issues — leave it alone,
                // strong integrity may still pass
            }
            RevocationStatus.UNTRUSTED_ROOT -> {
                if (isUserImportedKeybox()) showUntrustedRootDialog()
                // else: same, leave official keybox in place
            }
            else -> Unit
        }
    }

    // ---- Core revocation logic (runs on IO dispatcher) ----------------------

    private fun performRevocationCheck(raw: String): Pair<RevocationStatus, String> {
        val xml = decodeKeyboxXml(raw)
            ?: return Pair(RevocationStatus.UNKNOWN, "")

        // 1. Parse the certificate chain of every <Key>. A keybox normally holds an ECDSA
        // and an RSA chain, which must be validated one at a time: as a single list the
        // EC root is checked against the RSA leaf and always fails.
        val chains = extractChains(xml)
        if (chains.isEmpty()) return Pair(RevocationStatus.UNKNOWN, "")

        // 2. Validate each chain: each cert must be signed by the next, root must be trusted
        val chainError = chains.firstNotNullOfOrNull { validateChain(it) }
        if (chainError != null) {
            val status = if (chainError == "UNTRUSTED_ROOT")
                RevocationStatus.UNTRUSTED_ROOT
            else
                RevocationStatus.CHAIN_INVALID
            return Pair(status, chainError)
        }

        // 4. Check leaf cert expiry, on whichever leaf runs out first
        val leafExpiry = chains.minOf { it.first().notAfter.time }
        val now = System.currentTimeMillis()
        if (leafExpiry < now) {
            // Already expired – treat like chain invalid so it gets replaced
            return Pair(RevocationStatus.CHAIN_INVALID, "CERT_EXPIRED")
        }
        val expiringStatus = if (leafExpiry - now < EXPIRY_WARN_MS)
            RevocationStatus.EXPIRING_SOON else null

        // 5. Fetch Google's revocation JSON
        val serials = serialKeys(chains.flatten())
        val revJson = fetchRevocationJson()
            ?: return checkCachedRevocation(serials)

        // 6. Check each serial against the revocation list
        val entries = revJson.optJSONObject("entries")
        if (entries != null) {
            for (serial in serials) {
                val entry = entries.optJSONObject(serial) ?: continue
                val status = entry.optString("status", "").uppercase()
                val reason = entry.optString("reason", "").uppercase()
                when (status) {
                    "REVOKED"   -> {
                        cacheRevokedSerial(serial)
                        return Pair(RevocationStatus.REVOKED, reason)
                    }
                    "SUSPENDED" -> {
                        cacheRevokedSerial(serial)
                        return Pair(RevocationStatus.SUSPENDED, reason)
                    }
                }
            }
        }
        // Live check passed cleanly — clear any stale cached bad-serial entry
        // for this keybox so a future offline fallback doesn't misfire.
        clearCachedRevokedSerials()

        // 7. If the cert is expiring soon, surface that now (it passed all other checks)
        if (expiringStatus != null) {
            val expiryFormatted = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                .format(Date(leafExpiry))
            return Pair(expiringStatus, expiryFormatted)
        }

        return Pair(RevocationStatus.VALID, "")
    }

    // ---- Certificate parsing ------------------------------------------------

    /** XML or base64 payload to XML text, decoded the way the framework decodes it. */
    private fun decodeKeyboxXml(payload: String): String? =
        TrickyStoreService.decodeKeybox(payload)

    /**
     * The certificate chain of each <Key>, leaf first. A document without <Key> blocks is
     * treated as one chain.
     */
    private fun extractChains(rawXml: String): List<List<X509Certificate>> {
        // Same cleanup the framework does before parsing: invisible characters inside a PEM
        // block would otherwise make its certificate silently disappear from the chain.
        val xml = KeyBoxManager.sanitizeXml(rawXml)
        val chains = Regex("<Key\\b[^>]*>([\\s\\S]*?)</Key>").findAll(xml)
            .map { orderChain(extractCertificates(it.groupValues[1])) }
            .filter { it.isNotEmpty() }
            .toList()
        if (chains.isNotEmpty()) return chains
        return orderChain(extractCertificates(xml)).let { if (it.isEmpty()) emptyList() else listOf(it) }
    }

    /**
     * Puts a chain in leaf-to-root order and drops exact duplicates, as KeyBoxManager does
     * when it loads the keybox. There is no private key to find the leaf with here, so the
     * leaf is the one certificate that issued none of the others. Anything that isn't a
     * single path is returned as found, for validateChain() to report.
     */
    private fun orderChain(certs: List<X509Certificate>): List<X509Certificate> {
        val unique = certs.distinct()
        if (unique.size < 2) return unique
        val leaves = unique.filter { c ->
            unique.none { it != c && it.issuerX500Principal == c.subjectX500Principal }
        }
        val ordered = mutableListOf(leaves.singleOrNull() ?: return unique)
        while (true) {
            val current = ordered.last()
            val next = unique.firstOrNull { c ->
                c !in ordered &&
                    c.subjectX500Principal == current.issuerX500Principal &&
                    runCatching { current.verify(c.publicKey) }.isSuccess
            } ?: break
            ordered.add(next)
        }
        return if (ordered.size == unique.size) ordered else unique
    }

    /**
     * The spellings a serial can have in Google's revocation list: lowercase hex without
     * leading zeros for 128-bit serials, plain decimal for the old 64-bit ones.
     */
    private fun serialKeys(certs: List<X509Certificate>): List<String> =
        certs.flatMap { listOf(it.serialNumber.toString(16), it.serialNumber.toString()) }
            .distinct()

    private fun extractCertificates(xml: String): List<X509Certificate> {
        val certs = mutableListOf<X509Certificate>()
        val factory = CertificateFactory.getInstance("X.509")
        val matcher = Pattern.compile(
            "-----BEGIN CERTIFICATE-----([\\s\\S]+?)-----END CERTIFICATE-----"
        ).matcher(xml)
        while (matcher.find()) {
            try {
                val der = Base64.decode(
                    matcher.group(1)!!.replace("\\s".toRegex(), ""), Base64.DEFAULT)
                certs.add(
                    factory.generateCertificate(ByteArrayInputStream(der)) as X509Certificate)
            } catch (_: Exception) {}
        }
        return certs
    }

    /**
     * Validates the certificate chain:
     * - Each cert[i] must be signed by cert[i+1]
     * - The last cert must be self-signed and its public-key fingerprint must
     *   match one of the known Google attestation root fingerprints.
     *
     * Returns null if the chain is valid, or a short error string on failure.
     */
    private fun validateChain(certs: List<X509Certificate>): String? {
        if (certs.size < 2) return "CHAIN_TOO_SHORT"

        // Verify each link: cert[i] signed by cert[i+1]
        for (i in 0 until certs.size - 1) {
            try {
                certs[i].verify(certs[i + 1].publicKey)
            } catch (_: Exception) {
                return "BAD_SIGNATURE_AT_$i"
            }
        }

        // Root must be self-signed
        val root = certs.last()
        try {
            root.verify(root.publicKey)
        } catch (_: Exception) {
            return "ROOT_NOT_SELF_SIGNED"
        }

        // Root must match a live-fetched Google attestation root, or (if the
        // live/cached fetch is unavailable) one of the fallback fingerprints.
        // Live anchors are compared by public key, not certificate hash: Google
        // reissues a root under a new certificate with the same key (the 2019 RSA
        // root became the 2022 one), so keyboxes still chaining to the old
        // certificate would never match by hash. The signature checks above tie
        // the chain to that key. Fallbacks are certificate hashes.
        val trustAnchors = getTrustAnchors()
        val rootFingerprint = sha256Hex(root.encoded)
        val trusted = if (trustAnchors.isNotEmpty()) {
            val rootKey = sha256Hex(root.publicKey.encoded)
            trustAnchors.any { sha256Hex(it.publicKey.encoded) == rootKey }
        } else {
            val fallbackRoots = setOf(
                normalise(FALLBACK_ROOT_RSA_2019_SHA256),
                normalise(FALLBACK_ROOT_RSA_2022_SHA256),
                normalise(FALLBACK_ROOT_EC_2025_SHA256),
            )
            rootFingerprint in fallbackRoots
        }
        if (!trusted) {
            Log.w(TAG, "untrusted root: fingerprint=$rootFingerprint " +
                "liveAnchors=${trustAnchors.size}")
            return "UNTRUSTED_ROOT"
        }

        return null  // chain is valid
    }

    // ---- Network helpers ----------------------------------------------------

    /**
     * Google's status list, or null when it could not be read. A response without an
     * "entries" object (error page, truncated body, format change) counts as no response:
     * it must neither clear the cached bad serials nor be taken as a clean answer.
     */
    private fun fetchRevocationJson(): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = openFreshConnection(REVOCATION_URL)
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                JSONObject(BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() })
                    .takeIf { it.optJSONObject("entries") != null }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Opens a connection with cache-busting so a stale CDN-cached 200 isn't
     * mistaken for a fresh answer. The android.googleapis.com/attestation
     * endpoints sit behind a CDN that can serve outdated data even past
     * their Cache-Control max-age.
     */
    private fun openFreshConnection(url: String): HttpURLConnection {
        val busted = url + (if ('?' in url) "&" else "?") + "_=${System.nanoTime()}"
        val conn = URL(busted).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("Cache-Control", "max-age=0")
        conn.setRequestProperty("Accept-Encoding", "identity")
        return conn
    }

    /**
     * Returns the current set of Google attestation root certificates.
     * Tries a live fetch from ROOTS_URL first; falls back to a cached copy
     * (however old) if the fetch fails; returns empty if there is no cache
     * at all, in which case the caller falls back to the hardcoded
     * FALLBACK_ROOT_*_SHA256 fingerprints.
     */
    private fun getTrustAnchors(): Set<X509Certificate> {
        val resolver = requireContext().contentResolver
        val cached = Settings.Secure.getString(resolver, ROOTS_CACHE_KEY)
        val cachedAt = Settings.Secure.getLong(resolver, ROOTS_CACHED_AT_KEY, 0L)
        val now = System.currentTimeMillis()
        val cacheIsFresh = !cached.isNullOrEmpty() &&
            cachedAt > 0L &&
            cachedAt <= now &&
            now - cachedAt <= ROOTS_CACHE_TTL_MS

        if (cacheIsFresh) {
            parseRootsJson(cached!!)?.let { return it }
        }

        val live = fetchTrustAnchorsLive()
        if (live != null) {
            cacheTrustAnchors(live.second)
            return live.first
        }

        if (!cached.isNullOrEmpty()) {
            parseRootsJson(cached)?.let { return it }
        }
        return emptySet()
    }

    /** Returns (parsed certs, raw json) on success, null on any failure. */
    private fun fetchTrustAnchorsLive(): Pair<Set<X509Certificate>, String>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = openFreshConnection(ROOTS_URL)
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val certs = parseRootsJson(raw)
                if (certs != null) {
                    Log.d(TAG, "fetched ${certs.size} live attestation root(s)")
                    Pair(certs, raw)
                } else {
                    Log.w(TAG, "roots fetch: response parsed to zero valid certs")
                    null
                }
            } else {
                Log.w(TAG, "roots fetch failed: HTTP ${conn.responseCode}")
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "roots fetch failed", e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseRootsJson(raw: String): Set<X509Certificate>? = try {
        val array = org.json.JSONArray(raw)
        val factory = CertificateFactory.getInstance("X.509")
        (0 until array.length()).mapNotNull { i ->
            try {
                val pem = array.getString(i)
                factory.generateCertificate(
                    ByteArrayInputStream(pem.toByteArray(Charsets.UTF_8))
                ) as X509Certificate
            } catch (_: Exception) { null }
        }.toSet().ifEmpty { null }
    } catch (_: Exception) { null }

    private fun cacheTrustAnchors(raw: String) {
        Settings.Secure.putString(requireContext().contentResolver, ROOTS_CACHE_KEY, raw)
        Settings.Secure.putLong(
            requireContext().contentResolver, ROOTS_CACHED_AT_KEY, System.currentTimeMillis())
    }

    // ---- Offline revocation cache --------------------------------------------

    /**
     * Records that [serial] was seen as revoked/suspended on a successful live
     * check, so a later fetch failure can still flag it. Downgrade-only: this
     * cache is never consulted to assert VALID, only REVOKED/SUSPENDED.
     */
    private fun cacheRevokedSerial(serial: String) {
        Settings.Secure.putString(
            requireContext().contentResolver, CACHED_REVOKED_SERIALS_KEY, serial)
        Settings.Secure.putLong(
            requireContext().contentResolver, CACHED_REVOKED_AT_KEY,
            System.currentTimeMillis())
    }

    private fun clearCachedRevokedSerials() {
        Settings.Secure.putString(
            requireContext().contentResolver, CACHED_REVOKED_SERIALS_KEY, "")
        Settings.Secure.putLong(
            requireContext().contentResolver, CACHED_REVOKED_AT_KEY, 0L)
    }

    /**
     * Fallback used when the live revocation fetch fails. Only ever returns
     * REVOKED/SUSPENDED (if a cached serial for this keybox is still within
     * the trust window) or UNKNOWN — never VALID, since we cannot confirm
     * that today without a successful live check.
     */
    private fun checkCachedRevocation(serials: List<String>): Pair<RevocationStatus, String> {
        val cachedAt = Settings.Secure.getLong(
            requireContext().contentResolver, CACHED_REVOKED_AT_KEY, 0L)
        if (cachedAt == 0L ||
            System.currentTimeMillis() - cachedAt > CACHE_TRUST_WINDOW_MS) {
            return Pair(RevocationStatus.UNKNOWN, "")
        }
        val cachedSerial = Settings.Secure.getString(
            requireContext().contentResolver, CACHED_REVOKED_SERIALS_KEY)
        return if (!cachedSerial.isNullOrEmpty() && serials.contains(cachedSerial)) {
            Pair(RevocationStatus.SUSPENDED, "CACHED_OFFLINE")
        } else {
            Pair(RevocationStatus.UNKNOWN, "")
        }
    }

    // ---- Auto-fetch ---------------------------------------------------------

    private fun autoFetchIfNoKeybox() {
        if (!isTrickyStoreEnabled) return
        if (isDuckRkpEnabled()) return
        if (isKeyboxPickerOpen) return
        if (isCheckInProgress) return
        if (isNoValidCooldownActive()) return

        val existing = Settings.Secure.getString(requireContext().contentResolver, KEYBOX_KEY)
        if (!existing.isNullOrEmpty()) {
            // Only replace when we have a definitively non-functional keybox
            if (currentRevocationStatus == RevocationStatus.REVOKED ||
                currentRevocationStatus == RevocationStatus.SUSPENDED) {
                fetchOfficialKeybox(silent = true)
            }
            return
        }
        fetchOfficialKeybox(silent = true)
    }

    // ---- Official keybox fetch ----------------------------------------------

    private fun fetchOfficialKeybox(silent: Boolean = false) {
        if (isDuckRkpEnabled()) {
            if (!silent) toast(getString(R.string.ts_rkp_fetch_disabled))
            return
        }
        if (!silent) {
            ui.fetching = true
            ui.fetchSummary = getString(R.string.ts_fetch_keybox_fetching)
        }

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = URL(OFFICIAL_KEYBOX_URL).openConnection() as HttpURLConnection
                    try {
                        conn.connectTimeout = 10_000
                        conn.readTimeout = 10_000
                        check(conn.responseCode == HttpURLConnection.HTTP_OK) {
                            "HTTP ${conn.responseCode}"
                        }
                        conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                    } finally {
                        conn.disconnect()
                    }
                }
            }

            if (!silent) updateFetchButtonState(keyboxExists = true)
            if (!isAdded) return@launch

            result.fold(
                onSuccess = { xml ->
                    if (!isTrickyStoreEnabled) return@fold
                    try {
                        // Deduplicate: don't install same content we already have
                        val existing = Settings.Secure.getString(
                            requireContext().contentResolver, KEYBOX_KEY)
                        val existingXml = if (!existing.isNullOrEmpty())
                            decodeKeyboxXml(existing) else null
                        if (existingXml != null && existingXml.trim() == xml.trim()) {
                            if (!silent) toast(getString(R.string.ts_fetch_keybox_same_file))
                            if (currentRevocationStatus == RevocationStatus.REVOKED ||
                                currentRevocationStatus == RevocationStatus.SUSPENDED) {
                                markNoValidKeyboxFound()
                            }
                            return@fold
                        }

                        val problem = withContext(Dispatchers.IO) { KeyBoxManager.validate(xml) }
                        if (problem != null) {
                            if (!silent) toast(getString(R.string.ts_fetch_keybox_failed, problem))
                            markNoValidKeyboxFound()
                            return@fold
                        }

                        val fetchedChains = extractChains(xml)
                        val fetchedCerts = fetchedChains.flatten()

                        // Earliest-expiring leaf, same as the status check
                        val leafExpiry = fetchedChains.minOfOrNull { it.first().notAfter.time }
                        val now = System.currentTimeMillis()
                        if (leafExpiry != null && leafExpiry < now) {
                            if (!silent) toast(getString(
                                R.string.ts_fetch_keybox_failed, "Cert already expired"))
                            markNoValidKeyboxFound()
                            return@fold
                        }

                        // Do not swap a keybox for one whose chain or root is bad. With
                        // nothing installed, anything beats no keybox, so only gate a swap.
                        if (!existing.isNullOrEmpty()) {
                            val chainError = withContext(Dispatchers.IO) {
                                fetchedChains.firstNotNullOfOrNull { validateChain(it) }
                            }
                            if (chainError != null) {
                                if (!silent) toast(getString(
                                    R.string.ts_fetch_keybox_failed, chainError))
                                markNoValidKeyboxFound()
                                return@fold
                            }
                        }

                        val fetchedSerials = serialKeys(fetchedCerts)

                        // Check revocation
                        val revocationJson = withContext(Dispatchers.IO) { fetchRevocationJson() }
                        val entries = revocationJson?.optJSONObject("entries")
                        var fetchedInvalid = false
                        if (entries != null) {
                            fetchedInvalid = fetchedSerials.any { serial ->
                                val e = entries.optJSONObject(serial)
                                val s = e?.optString("status", "")?.uppercase()
                                s == "REVOKED" || s == "SUSPENDED"
                            }
                        }

                        if (fetchedInvalid) {
                            toast(getString(R.string.ts_fetch_keybox_no_valid_found))
                            markNoValidKeyboxFound()
                            return@fold
                        }

                        clearNoValidKeyboxCooldown()

                        val encoded = Base64.encodeToString(
                            xml.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                        Settings.Secure.putString(
                            requireContext().contentResolver, KEYBOX_KEY, encoded)
                        Settings.Secure.putString(
                            requireContext().contentResolver, KEYBOX_SOURCE_KEY, KEYBOX_SOURCE_OFFICIAL)
                        saveLastFetchedTimestamp()
                        killGms()
                        toast(getString(
                            if (silent) R.string.ts_fetch_keybox_auto_replaced
                            else R.string.ts_fetch_keybox_success))
                        currentRevocationStatus = RevocationStatus.UNKNOWN
                        currentRevocationReason = ""
                        refreshStatus()
                        checkKeyboxRevocation()
                    } catch (e: Exception) {
                        if (!silent) toast(getString(R.string.ts_fetch_keybox_failed, e.message ?: ""))
                    }
                },
                onFailure = { e ->
                    if (!silent) toast(getString(R.string.ts_fetch_keybox_failed, e.message ?: ""))
                    else {
                        toast(getString(R.string.ts_fetch_keybox_no_valid_found))
                        markNoValidKeyboxFound()
                    }
                }
            )
        }
    }

    // ---- Cooldown helpers ---------------------------------------------------

    private fun isNoValidCooldownActive(): Boolean {
        val last = Settings.Secure.getLong(
            requireContext().contentResolver, LAST_NO_VALID_KEY, 0L)
        return last > 0L &&
               System.currentTimeMillis() - last < TimeUnit.HOURS.toMillis(24)
    }

    private fun markNoValidKeyboxFound() {
        Settings.Secure.putLong(
            requireContext().contentResolver, LAST_NO_VALID_KEY,
            System.currentTimeMillis())
    }

    private fun clearNoValidKeyboxCooldown() {
        Settings.Secure.putLong(
            requireContext().contentResolver, LAST_NO_VALID_KEY, 0L)
    }

    // ---- Timestamp helpers --------------------------------------------------

    private fun saveLastFetchedTimestamp() {
        Settings.Secure.putLong(
            requireContext().contentResolver, LAST_FETCHED_KEY,
            System.currentTimeMillis())
    }

    private fun getLastFetchedFormatted(): String? {
        val millis = Settings.Secure.getLong(
            requireContext().contentResolver, LAST_FETCHED_KEY, 0L)
        if (millis == 0L) return null
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    }

    private fun getLastRevocationCheckedFormatted(): String? {
        val millis = Settings.Secure.getLong(
            requireContext().contentResolver, LAST_REVOCATION_CHECK_KEY, 0L)
        if (millis == 0L) return null
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    }

    // ---- Verification-mode summary ------------------------------------------

    private fun buildVerificationSummary(targets: Map<String, TargetMode>): String {
        if (targets.isEmpty()) return getString(R.string.ts_verification_mode_auto)
        val counts = targets.values.groupingBy { it }.eachCount()
        return buildList {
            counts[TargetMode.AUTO]?.let { add(getString(R.string.ts_verification_auto_count, it)) }
            counts[TargetMode.CERT_GEN]?.let { add(getString(R.string.ts_verification_cert_count, it)) }
            counts[TargetMode.LEAF_HACK]?.let { add(getString(R.string.ts_verification_leaf_count, it)) }
            counts[TargetMode.SKIP]?.let { add(getString(R.string.ts_verification_skip_count, it)) }
        }.joinToString(" · ")
    }

    // ---- Dialogs ------------------------------------------------------------

    private fun showDeleteKeyboxDialog() {
        ui.dialog = TsDialog.DeleteKeybox
    }

    private fun deleteKeybox() {
        try {
            Settings.Secure.putString(
                requireContext().contentResolver, KEYBOX_KEY, "")
            Settings.Secure.putLong(
                requireContext().contentResolver, LAST_FETCHED_KEY, 0L)
            toast(getString(R.string.ts_keybox_deleted))
            currentRevocationStatus = RevocationStatus.UNKNOWN
            currentRevocationReason = ""
            Settings.Secure.putString(
                requireContext().contentResolver, LAST_REVOCATION_STATUS_KEY, "")
            Settings.Secure.putString(
                requireContext().contentResolver, LAST_REVOCATION_REASON_KEY, "")
            Settings.Secure.putString(
                requireContext().contentResolver, KEYBOX_SOURCE_KEY, "")
            clearNoValidKeyboxCooldown()
            Settings.Secure.putLong(
                requireContext().contentResolver, LAST_REVOCATION_CHECK_KEY, 0L)
            refreshStatus()
        } catch (e: Exception) {
            toast(getString(R.string.ts_failed, e.message ?: ""))
        }
    }

    /**
     * Offers to clear Play Store data once per manual keybox import, after its revocation check.
     * Skipped when the check raised its own dialog, or flagged the keybox revoked/suspended (it is
     * about to be replaced), and never for the silent auto-fetch, which only force-stops.
     */
    private fun offerWipeIfPending(status: RevocationStatus?) {
        if (!offerWipeAfterCheck) return
        offerWipeAfterCheck = false
        if (!isAdded || ui.dialog != null) return
        if (status == RevocationStatus.REVOKED || status == RevocationStatus.SUSPENDED) return
        ui.dialog = TsDialog.WipePlayStore
    }

    // The three prompts below are raised from the async revocation check. They never replace a
    // dialog that is already open, so a half-typed patch date is not lost; the status is
    // persisted and prompts again on the next check.

    private fun showUntrustedRootDialog() {
        if (!isAdded || ui.dialog != null) return
        ui.dialog = TsDialog.UntrustedRoot
    }

    private fun showChainInvalidDialog() {
        if (!isAdded || ui.dialog != null) return
        ui.dialog = TsDialog.ChainInvalid
    }

    private fun showExpiringSoonDialog() {
        if (!isAdded || ui.dialog != null) return
        val expiryStr = currentRevocationReason.ifEmpty { getString(R.string.ts_expiry_unknown) }
        ui.dialog = TsDialog.ExpiringSoon(expiryStr)
    }

    /**
     * Returns true if [value] is valid security_patch.txt content. Each value is checked by
     * the framework, so what is accepted here is what the framework will use. A key the
     * framework doesn't know is refused: it would skip it, and a typo such as "sytem=..."
     * would silently do nothing.
     * Accepts:
     *   - A single value: YYYY-MM-DD, YYYY-MM, a date with placeholders such as
     *     "YYYY-MM-05", or "today"
     *   - Multi-line per-package block format:
     *       [com.package.name]
     *       system=no
     *       all=2026-07-05
     *   - The JSON form of the same, which the framework also reads:
     *       {"all": "2026-07-05", "packages": {"com.package.name": {"system": "no"}}}
     */
    private fun isValidPatchContent(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.startsWith("{")) return isValidPatchJson(trimmed)
        if (TrickyStoreService.isValidPatchValue(trimmed)) return true
        return trimmed.lines()
            .filter { it.isNotBlank() && !it.trim().startsWith("#") }
            .all { line ->
                val t = line.trim()
                when {
                    t.startsWith("[") && t.endsWith("]") -> true  // section header
                    t.contains("=") ->
                        t.substringBefore("=").trim().lowercase() in PATCH_KEYS &&
                            TrickyStoreService.isValidPatchValue(t.substringAfter("=").trim())
                    else -> false
                }
            }
    }

    /**
     * Reads [text] with the parser and shape TrickyStoreService.parsePatchJson uses, but
     * refuses what it would skip (unknown keys) or fail on (a value that isn't a string or
     * number, a package entry that isn't an object), since the framework answers the latter
     * by silently keeping the previous patch levels.
     */
    private fun isValidPatchJson(text: String): Boolean {
        return try {
            JsonReader(StringReader(text)).use { reader ->
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        in PATCH_KEYS -> if (!isValidPatchJsonValue(reader)) return false
                        "packages" -> {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                reader.nextName()
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    if (reader.nextName() !in PATCH_KEYS ||
                                        !isValidPatchJsonValue(reader)) return false
                                }
                                reader.endObject()
                            }
                            reader.endObject()
                        }
                        else -> return false
                    }
                }
                reader.endObject()
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    // JsonReader.nextString() also reads a number, as the framework does.
    private fun isValidPatchJsonValue(reader: JsonReader): Boolean =
        when (reader.peek()) {
            JsonToken.STRING, JsonToken.NUMBER ->
                TrickyStoreService.isValidPatchValue(reader.nextString())
            else -> false
        }

    private fun showPatchDateDialog() {
        val current = Settings.Secure.getString(
            requireContext().contentResolver, PATCH_KEY) ?: ""
        ui.dialog = TsDialog.PatchDate(current)
    }

    private fun isUserImportedKeybox(): Boolean =
        Settings.Secure.getString(
            requireContext().contentResolver, KEYBOX_SOURCE_KEY) == KEYBOX_SOURCE_USER

    // ---- GMS kill -----------------------------------------------------------

    private fun killGms() {
        try {
            val am =
                requireContext().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            listOf(
                VENDING_PACKAGE, DROIDGUARD_PACKAGE, GMS_PACKAGE,
                GMS_PERSISTENT_PACKAGE, RKPD_PACKAGE, GSF_PACKAGE,
                CONTACT_KEYS_PACKAGE, SAFETY_CORE_PACKAGE, VELVET_PACKAGE
            ).forEach { am.forceStopPackage(it) }
            // Force-stop only, like AxSpoofManager.killGmsFamily(). Clearing Play Store data
            // on every keybox import/fetch (including the silent auto-replace) signed users out.
        } catch (_: Exception) {}
    }

    // ---- Crypto helpers -----------------------------------------------------

    /** SHA-256 of [input] bytes, returned as contiguous uppercase hex. */
    private fun sha256Hex(input: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return digest.joinToString("") { "%02X".format(it) }
    }

    /** Strip colons/spaces and uppercase for consistent comparison. */
    private fun normalise(fingerprint: String) =
        fingerprint.replace(":", "").replace(" ", "").uppercase()

    /**
     * Returns true if [patchDate] (a single YYYY-MM-DD value, not the
     * multi-line per-package block format) is more than 12 months old.
     * Unparsable input returns false — we don't warn on values we can't read.
     */
    private fun isPatchDateStale(patchDate: String): Boolean {
        val dateRe = Regex("""\d{4}-\d{2}-\d{2}""")
        val trimmed = patchDate.trim()
        if (!dateRe.matches(trimmed)) return false
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
            val patchMs = sdf.parse(trimmed)?.time ?: return false
            System.currentTimeMillis() - patchMs > TimeUnit.DAYS.toMillis(365)
        } catch (_: Exception) {
            false
        }
    }

    // ---- Device RKP (Duck V1) -----------------------------------------------

    /**
     * While device RKP is on, the framework serves a generated keybox and the online
     * keybox must not replace it, so the official fetch is skipped.
     */
    private fun isDuckRkpEnabled(): Boolean = !duckRkpUnsupported &&
        Settings.Secure.getInt(requireContext().contentResolver, DUCK_RKP_ENABLED_KEY, 0) != 0

    private fun startDuckRkpPolling() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    refreshDuckRkp()
                    delay(1500)
                }
            }
        }
    }

    private suspend fun refreshDuckRkp() {
        val next = withContext(Dispatchers.IO) {
            runCatching { ActivityManager.getService().duckRkpState }.getOrNull()
        }
        if (!isAdded) return
        val revision = next?.getLong("revision", 0L) ?: -1L
        val wasActive = ui.rkpActive
        applyDuckRkpState(next)
        if (revision != lastDuckRkpRevision || wasActive != ui.rkpActive) {
            refreshKeyboxDetails()
        }
        if (next != null && lastDuckRkpRevision != -1L && revision != lastDuckRkpRevision &&
            next.getBoolean("active") && !next.getBoolean("imported")) {
            // A new generated keybox was saved; cached attestation verdicts must go.
            withContext(Dispatchers.IO) { stopPlayPackages() }
        }
        lastDuckRkpRevision = revision
    }

    private fun applyDuckRkpState(state: Bundle?) {
        val owner = UserHandle.myUserId() == UserHandle.USER_SYSTEM
        ui.rkpSupported = state?.getBoolean("available") == true
        duckRkpUnsupported = state != null && !ui.rkpSupported
        ui.rkpAvailable = owner && ui.rkpSupported
        ui.rkpEnabled = ui.rkpSupported && state?.getBoolean("enabled") == true
        ui.rkpImported = state?.getBoolean("imported") == true
        ui.rkpBusy = state?.getBoolean("busy") == true
        ui.rkpActive = state?.getBoolean("active") == true
        ui.rkpCanProvision = ui.rkpAvailable && ui.rkpEnabled && !ui.rkpImported &&
            !ui.rkpBusy && state?.getBoolean("provisioning_blocked") != true &&
            (state?.getLong("retry_after_ms") ?: 0L) == 0L
        ui.rkpStatus = duckRkpStatus(state, owner)
        ui.rkpCertificates = duckRkpCertificates(state, owner)
        ui.rkpConflicts = when {
            !owner -> getString(R.string.ts_rkp_owner_only)
            state == null -> getString(R.string.ts_rkp_conflict_unavailable)
            else -> when (state.getString("conflict_scan")) {
                "detected" -> getString(R.string.ts_rkp_conflict_detected,
                    state.getStringArray("conflicting_modules")?.joinToString(", ") ?: "")
                "none_detected" -> getString(R.string.ts_rkp_conflict_none)
                else -> getString(R.string.ts_rkp_conflict_unavailable)
            }
        }
        ui.rkpDiagnostics = if (owner) state?.getString("diagnostics") else null
    }

    private fun duckRkpCertificates(state: Bundle?, owner: Boolean): String {
        if (!owner) return getString(R.string.ts_rkp_owner_only)
        if (state == null) return getString(R.string.ts_rkp_unavailable)
        val source = getString(when (state.getString("key_source")) {
            "generated" -> R.string.ts_rkp_source_generated
            "imported" -> R.string.ts_rkp_source_imported
            else -> R.string.ts_rkp_source_none
        })
        val validation = getString(when (state.getString("certificate_state")) {
            "valid" -> R.string.ts_rkp_chain_valid
            "expired" -> R.string.ts_rkp_chain_expired
            "not_yet_valid" -> R.string.ts_rkp_chain_not_yet_valid
            "invalid" -> R.string.ts_rkp_chain_invalid
            "checking" -> R.string.ts_rkp_chain_checking
            "imported_unverified" -> R.string.ts_rkp_chain_imported
            else -> R.string.ts_rkp_source_none
        })
        val revocation = getString(when (state.getString("revocation_status")) {
            "good" -> R.string.ts_rkp_revocation_good
            "revoked" -> R.string.ts_rkp_revocation_revoked
            "suspended" -> R.string.ts_rkp_revocation_suspended
            "stale" -> R.string.ts_rkp_revocation_stale
            else -> R.string.ts_rkp_revocation_unknown
        })
        return buildList {
            add(source)
            if (state.getBoolean("has_keybox")) {
                add(validation)
                add(revocation)
                val checkedAt = state.getLong("revocation_checked_at")
                if (checkedAt > 0) add(getString(
                    if (state.getBoolean("revocation_stale")) R.string.ts_rkp_revocation_old
                    else R.string.ts_rkp_revocation_checked,
                    formatTime(checkedAt)))
                val expiresAt = state.getLong("expires_at")
                if (state.getString("key_source") == "generated" && expiresAt > 0) {
                    add(getString(R.string.ts_rkp_chain_expiry, formatTime(expiresAt)))
                }
            }
        }.joinToString("\n")
    }

    private fun duckRkpStatus(state: Bundle?, owner: Boolean): String {
        if (!owner) return getString(R.string.ts_rkp_owner_only)
        if (state == null || !state.getBoolean("available")) {
            return getString(R.string.ts_rkp_unavailable)
        }
        if (state.getBoolean("imported")) return getString(R.string.ts_rkp_imported)
        if (!state.getBoolean("enabled")) return getString(R.string.ts_rkp_disabled)
        when (state.getString("request_state")) {
            "timed_out_worker_running" -> return getString(R.string.ts_rkp_worker_timed_out)
            "canceling_worker_running" -> return getString(R.string.ts_rkp_worker_canceling)
        }
        if (state.getBoolean("provisioning_blocked")) {
            val status = state.getInt("rejection_status")
            return getString(
                if (status == 444) R.string.ts_rkp_not_registered
                else R.string.ts_rkp_request_refused, status)
        }
        if (!state.getString("error").isNullOrEmpty()) {
            val error = duckRkpError(state)
            return when {
                state.getBoolean("automatic_paused") ->
                    getString(R.string.ts_rkp_auto_paused, error)
                state.getLong("next_automatic_at") > 0 -> getString(
                    R.string.ts_rkp_auto_retry, error,
                    formatTime(state.getLong("next_automatic_at")))
                else -> error
            }
        }
        if (state.getBoolean("busy")) {
            return getString(when (state.getString("stage")) {
                "fetching" -> R.string.ts_rkp_fetching
                "signing" -> R.string.ts_rkp_signing
                "validating", "saving" -> R.string.ts_rkp_validating
                else -> R.string.ts_rkp_hardware
            })
        }
        if (state.getString("request_state") == "complete") {
            return getString(R.string.ts_rkp_provision_complete)
        }
        if (state.getBoolean("active")) return getString(R.string.ts_rkp_stored)
        if (state.getBoolean("waiting_for_network")) {
            return getString(R.string.ts_rkp_waiting_network)
        }
        val expiresAt = state.getLong("expires_at")
        if (expiresAt in 1..System.currentTimeMillis()) return getString(R.string.ts_rkp_expired)
        return getString(R.string.ts_rkp_idle)
    }

    private fun duckRkpError(state: Bundle): String = when (state.getString("error")) {
        "hal_rejected", "native_rejected" ->
            getString(R.string.ts_rkp_hal_rejected, state.getInt("detail"))
        "native_unavailable" -> getString(R.string.ts_rkp_native_unavailable)
        "native_transport" -> getString(R.string.ts_rkp_native_transport)
        "invalid_hal_response" -> getString(R.string.ts_rkp_invalid_response)
        "http_error" -> getString(R.string.ts_rkp_http_error, state.getInt("detail"))
        "hal_unsupported", "hal_unavailable", "missing_eek" ->
            getString(R.string.ts_rkp_unsupported)
        "network_error" -> getString(R.string.ts_rkp_network_error)
        "submission_unknown" -> getString(R.string.ts_rkp_submission_unknown)
        "certificate_invalid", "stored_key_invalid" -> getString(R.string.ts_rkp_invalid_chain)
        "certificate_expired" -> getString(R.string.ts_rkp_certificate_expired)
        "certificate_not_yet_valid" -> getString(R.string.ts_rkp_certificate_not_yet_valid)
        "timeout", "native_timeout" -> getString(R.string.ts_rkp_timeout_finished)
        "canceled" -> getString(R.string.ts_rkp_canceled)
        "save_failed" -> getString(R.string.ts_rkp_save_failed)
        else -> getString(R.string.ts_rkp_action_failed)
    }

    private fun stopPlayPackages() {
        val am = ActivityManager.getService()
        for (pkg in listOf(VENDING_PACKAGE, GMS_PACKAGE)) {
            runCatching { am.forceStopPackage(pkg, UserHandle.USER_SYSTEM) }
        }
    }

    /** Runs one framework call off the main thread, then refreshes the status rows. */
    private fun changeDuckRkp(action: () -> Unit) {
        if (ui.rkpChanging) return
        ui.rkpChanging = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(action) }
            ui.rkpChanging = false
            if (!isAdded) return@launch
            if (result.isFailure) toast(getString(R.string.ts_rkp_action_failed))
            refreshDuckRkp()
        }
    }

    private fun formatTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

    // ---- Misc ---------------------------------------------------------------

    private fun toast(msg: String) =
        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.EVOLVER
}
