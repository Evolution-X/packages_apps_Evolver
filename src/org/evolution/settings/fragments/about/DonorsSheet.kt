/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.fragments.about

import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment

import com.android.settings.R
import com.android.settingslib.spa.framework.theme.SettingsTheme

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import org.evolution.settings.fragments.miscellaneous.expressiveVerticalScroll
import org.evolution.settings.utils.HttpCachePrefs
import org.evolution.settings.utils.NetworkUtils

import org.json.JSONArray
import org.json.JSONObject

import kotlin.random.Random

/** A donor role on Discord and the names of its members. */
private data class DonorTier(val name: String, val donors: List<String>)

/** Donor tiers published by the www_gitres donors workflow, cached for offline use. */
private class DonorsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val httpCache = HttpCachePrefs(prefs, CACHE_KEY)

    fun cached(): List<DonorTier> {
        val json = prefs.getString(PREF_TIERS_JSON, null) ?: return emptyList()
        return try {
            JSONArray(json).toTiers()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse donors cache", e)
            emptyList()
        }
    }

    /** Returns the new list, or null when the cached one should be kept. Blocking. */
    fun fetch(hasCache: Boolean): List<DonorTier>? {
        if (hasCache && !httpCache.isStale) return null
        // Without a list to fall back on, a 304 would leave the sheet empty.
        if (!hasCache) httpCache.invalidate()
        return try {
            val result = NetworkUtils.fetchWithStatus(
                DONORS_URL, httpCache.buildHeaders("application/json"))
            if (!result.isOk) {
                if (!result.isNotModified) Log.w(TAG, "Donors fetch: HTTP ${result.statusCode}")
                httpCache.touchLastCheck()
                return null
            }
            val json = JSONObject(result.bodyAsString()).getJSONArray("tiers")
            val tiers = json.toTiers()
            prefs.edit().putString(PREF_TIERS_JSON, json.toString()).apply()
            httpCache.write(result.etag, result.lastModified)
            tiers
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch donors", e)
            null
        }
    }

    private fun JSONArray.toTiers(): List<DonorTier> =
        (0 until length()).map { getJSONObject(it) }
            .map { DonorTier(it.getString("name"), it.getJSONArray("donors").toNames()) }
            .filter { it.donors.isNotEmpty() }

    private fun JSONArray.toNames(): List<String> =
        (0 until length()).map { optString(it).trim() }.filter { it.isNotEmpty() }.distinct()

    companion object {
        private const val TAG = "DonorsStore"
        private const val DONORS_URL =
            "https://raw.githubusercontent.com/Evolution-X/www_gitres/main/donors/donors.json"
        private const val PREFS_NAME = "about_donors_cache"
        private const val PREF_TIERS_JSON = "tiers_json"
        private const val CACHE_KEY = "donors"
    }
}

/** Hosts the donors [ModalBottomSheet], same setup as [CurrentMaintainersSheet]. */
class DonorsSheet : DialogFragment() {

    companion object {
        const val TAG = "DonorsSheet"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, android.R.style.Theme_Translucent_NoTitleBar)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            SettingsTheme {
                DonorsSheetContent(onDismiss = { dismissAllowingStateLoss() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DonorsSheetContent(onDismiss: () -> Unit) {
    val context = LocalContext.current
    // null while loading
    var tiers by remember { mutableStateOf<List<DonorTier>?>(null) }

    LaunchedEffect(Unit) {
        val store = DonorsStore(context.applicationContext)
        val cached = withContext(Dispatchers.IO) { store.cached() }
        if (cached.isNotEmpty()) tiers = cached
        tiers = withContext(Dispatchers.IO) { store.fetch(cached.isNotEmpty()) } ?: cached
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.about_donors_title),
                style = MaterialTheme.typography.headlineSmallEmphasized,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.about_donors_sheet_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))

            val current = tiers
            if (current.isNullOrEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (current == null) {
                        ContainedLoadingIndicator()
                    } else {
                        Text(
                            text = stringResource(R.string.about_donors_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                val seed = remember { Random.nextInt() }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .expressiveVerticalScroll()
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    current.forEach { tier ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = tier.name,
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            DonorCloud(tier.donors, seed)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Name cloud for one tier. Order, size and colour are random per opening, so nobody is ranked
 * within a tier. They derive from the name, so a refresh doesn't reshuffle an open sheet.
 */
@Composable
private fun DonorCloud(names: List<String>, seed: Int) {
    val shuffled = remember(names, seed) {
        names.map { it to Random(seed xor it.hashCode()).nextInt(Int.MAX_VALUE) }
            .sortedBy { it.second }
    }
    val typography = MaterialTheme.typography
    val scheme = MaterialTheme.colorScheme
    val styles = listOf(
        typography.titleMedium,
        typography.titleLarge,
        typography.headlineSmall,
        typography.headlineMedium,
    )
    val colors = listOf(scheme.primary, scheme.secondary, scheme.tertiary, scheme.onSurface)

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        shuffled.forEach { (name, pick) ->
            Text(
                text = name,
                modifier = Modifier.align(Alignment.CenterVertically),
                style = styles[pick % styles.size],
                color = colors[pick / styles.size % colors.size],
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
