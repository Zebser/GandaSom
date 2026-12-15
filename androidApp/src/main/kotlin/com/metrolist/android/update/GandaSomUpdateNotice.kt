/**
 * Ganda Som (fork of Metrolist) (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.update

import android.content.Context
import android.os.SystemClock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.BuildConfig
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.gs_update_available_message
import com.metrolist.shared.generated.resources.gs_update_available_title
import com.metrolist.shared.generated.resources.gs_update_download
import com.metrolist.shared.generated.resources.gs_update_later
import com.metrolist.shared.network.sharedOkHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.jetbrains.compose.resources.stringResource
import timber.log.Timber

private const val LATEST_RELEASE_API = "https://api.github.com/repos/Zebser/GandaSom/releases/latest"
private const val LATEST_APK_URL = "https://github.com/Zebser/GandaSom/releases/latest/download/GandaSom-foss.apk"
private const val RELEASE_TAG_PREFIX = "gs-"
private const val PREFS = "ganda_som_update_notice"
private const val DISMISSED_BUILD = "dismissed_build"
private const val RECHECK_INTERVAL_MS = 30 * 60 * 1000L
private const val MIN_CHECK_GAP_MS = 5 * 60 * 1000L

private var lastCheckAt = 0L

/**
 * Ganda Som releases are tagged gs-<GitHub run number>, and each APK carries the run number it was built in,
 * so a higher tag on GitHub means a newer APK. Shows a dialog with the download link once per new build,
 * checking on every return to the foreground and every half hour while open.
 */
@Composable
fun GandaSomUpdateNotice() {
    val installedBuild = BuildConfig.GS_BUILD_NUMBER
    if (installedBuild <= 0) return // Local and unnumbered builds have nothing to compare against.
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var newerBuild by remember { mutableStateOf<Int?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    // The app often stays alive in the background for days, so check again whenever it comes back to the
    // foreground and every half hour while it stays open, not only on a cold start.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                // GitHub allows 60 anonymous API calls an hour, so quick app switches reuse the last answer.
                val sinceLastCheck = SystemClock.elapsedRealtime() - lastCheckAt
                if (lastCheckAt > 0 && sinceLastCheck < MIN_CHECK_GAP_MS) delay(MIN_CHECK_GAP_MS - sinceLastCheck)
                lastCheckAt = SystemClock.elapsedRealtime()
                val latest = latestReleaseBuild()
                val dismissed = context.updatePrefs().getInt(DISMISSED_BUILD, 0)
                if (latest != null && latest > installedBuild && latest > dismissed) newerBuild = latest
                delay(RECHECK_INTERVAL_MS)
            }
        }
    }

    val build = newerBuild ?: return
    val dismiss = {
        context.updatePrefs().edit { putInt(DISMISSED_BUILD, build) }
        newerBuild = null
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(Res.string.gs_update_available_title)) },
        text = { Text(stringResource(Res.string.gs_update_available_message, build)) },
        confirmButton = {
            TextButton(onClick = {
                newerBuild = null
                uriHandler.openUri(LATEST_APK_URL)
            }) { Text(stringResource(Res.string.gs_update_download)) }
        },
        dismissButton = {
            TextButton(onClick = dismiss) { Text(stringResource(Res.string.gs_update_later)) }
        },
    )
}

private fun Context.updatePrefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

private suspend fun latestReleaseBuild(): Int? =
    withContext(Dispatchers.IO) {
        try {
            val request =
                Request
                    .Builder()
                    .url(LATEST_RELEASE_API)
                    .header("Accept", "application/vnd.github+json")
                    .build()
            sharedOkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body.string()
                Json
                    .parseToJsonElement(body)
                    .jsonObject["tag_name"]
                    ?.jsonPrimitive
                    ?.content
                    ?.removePrefix(RELEASE_TAG_PREFIX)
                    ?.toIntOrNull()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Timber.w(error, "Ganda Som update check failed")
            null
        }
    }
