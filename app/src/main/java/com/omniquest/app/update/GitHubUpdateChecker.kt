package com.omniquest.app.update

import android.content.SharedPreferences
import com.omniquest.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val GITHUB_REPOSITORY_URL = "https://github.com/Mashiro000/OmniQuest"

internal sealed interface UpdateResult {
    data object Checking : UpdateResult
    data object UpToDate : UpdateResult
    data object Unavailable : UpdateResult
    data class Available(
        val tag: String,
        val apk: ReleaseApk?,
        val releaseName: String = "",
        val changelog: String = "",
        val publishedAt: String = ""
    ) : UpdateResult {
        val releaseUrl = "$GITHUB_REPOSITORY_URL/releases/tag/$tag"
    }
}

internal data class ReleaseApk(val name: String, val url: String)

internal class GitHubUpdateChecker(
    client: OkHttpClient,
    private val scope: CoroutineScope,
    private val preferences: SharedPreferences
) {
    private val client = client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    private val _automaticChecksEnabled = MutableStateFlow(
        preferences.getBoolean("automatic_checks_enabled", true)
    )
    val automaticChecksEnabled = _automaticChecksEnabled.asStateFlow()
    private val _availableUpdate = MutableStateFlow<UpdateResult.Available?>(null)
    val availableUpdate = _availableUpdate.asStateFlow()
    private val _manualResult = MutableStateFlow<UpdateResult?>(null)
    val manualResult = _manualResult.asStateFlow()
    private var checking = false
    private var automaticCheckRequested = false

    fun setAutomaticChecksEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("automatic_checks_enabled", enabled).apply()
        _automaticChecksEnabled.value = enabled
        if (!enabled) {
            automaticCheckRequested = false
            dismiss()
        }
    }

    // Called on the main thread by MainActivity and the settings UI.
    fun check(manual: Boolean = false) {
        if (manual) {
            _manualResult.value = UpdateResult.Checking
        } else {
            if (!_automaticChecksEnabled.value || _availableUpdate.value != null) return
            automaticCheckRequested = true
        }
        if (checking) return

        checking = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { fetchLatest() }
                val wasManual = _manualResult.value == UpdateResult.Checking
                if (wasManual) _manualResult.value = result
                if ((automaticCheckRequested || wasManual) && result is UpdateResult.Available) {
                    _availableUpdate.value = result
                }
            } finally {
                checking = false
                automaticCheckRequested = false
            }
        }
    }

    fun dismiss() {
        _availableUpdate.value = null
    }

    private fun findReleaseApk(release: JSONObject, tag: String): ReleaseApk? {
        val assets = release.optJSONArray("assets") ?: return null
        val apks = buildList {
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                val name = asset.optString("name")
                if (asset.optString("state") != "uploaded" || !apkName.matches(name)) continue
                val url = "$GITHUB_REPOSITORY_URL/releases/download/$tag/$name"
                if (asset.optString("browser_download_url") == url) add(ReleaseApk(name, url))
            }
        }
        return apks.singleOrNull { it.name.startsWith("omniquest", ignoreCase = true) }
            ?: apks.singleOrNull()
    }

    private fun fetchLatest(): UpdateResult {
        val result = fetchApi()
        if (result != UpdateResult.Unavailable) return result
        return fetchLatestPage(client, BuildConfig.VERSION_NAME)
    }

    private fun fetchApi(): UpdateResult {
        val request = Request.Builder()
            .url("https://api.github.com/repos/Mashiro000/OmniQuest/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "OmniQuest/${BuildConfig.VERSION_NAME}")
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return UpdateResult.Unavailable
                val body = response.body?.string() ?: return UpdateResult.Unavailable
                val release = JSONObject(body)
                if (release.optBoolean("draft") || release.optBoolean("prerelease")) {
                    return UpdateResult.Unavailable
                }
                val tag = release.getString("tag_name")
                val comparison = compareReleaseVersions(tag, BuildConfig.VERSION_NAME)
                    ?: return UpdateResult.Unavailable
                if (comparison > 0) {
                    val releaseName = release.optString("name", "").trim()
                    val changelog = release.optString("body", "").trim()
                    val publishedAt = release.optString("published_at", "").take(10)
                    UpdateResult.Available(
                        tag = tag,
                        apk = findReleaseApk(release, tag),
                        releaseName = releaseName,
                        changelog = changelog,
                        publishedAt = publishedAt
                    )
                } else {
                    UpdateResult.UpToDate
                }
            }
        } catch (_: IOException) {
            UpdateResult.Unavailable
        } catch (_: JSONException) {
            UpdateResult.Unavailable
        }
    }
}

internal fun fetchLatestPage(client: OkHttpClient, installed: String): UpdateResult {
    val request = Request.Builder()
        .url("$GITHUB_REPOSITORY_URL/releases/latest")
        .header("User-Agent", "OmniQuest/$installed")
        .build()
    val prefix = "$GITHUB_REPOSITORY_URL/releases/tag/"
    val (tag, pageHtml) = try {
        client.newCall(request).execute().use { response ->
            val url = response.request.url.toString()
            if (!response.isSuccessful || !url.startsWith(prefix)) return UpdateResult.Unavailable
            url.removePrefix(prefix) to response.body?.string().orEmpty()
        }
    } catch (_: IOException) {
        return UpdateResult.Unavailable
    }
    val comparison = compareReleaseVersions(tag, installed) ?: return UpdateResult.Unavailable
    if (comparison <= 0) return UpdateResult.UpToDate

    val changelog = extractHtmlReleaseNotes(pageHtml)

    // Keep the browser action available even when the asset fragment cannot load.
    val assets = request.newBuilder().url("$GITHUB_REPOSITORY_URL/releases/expanded_assets/$tag").build()
    val apk = try {
        client.newCall(assets).execute().use { response ->
            if (!response.isSuccessful || response.request.url != assets.url) return@use null
            val html = response.body?.string() ?: return@use null
            val path = assets.url.encodedPath.substringBefore("/expanded_assets/") + "/download/$tag/"
            Regex("""href="([^"]+)"""").findAll(html)
                .map { it.groupValues[1] }
                .filter { it.startsWith(path) }
                .map { it.removePrefix(path) }
                .filter { apkName.matches(it) && it.startsWith("omniquest", true) }
                .filterNot { it.contains("debug", true) || it.contains("test", true) || it.contains("omnispace", true) }
                .singleOrNull()?.let { ReleaseApk(it, "$GITHUB_REPOSITORY_URL/releases/download/$tag/$it") }
        }
    } catch (_: IOException) {
        null
    }
    return UpdateResult.Available(tag = tag, apk = apk, changelog = changelog)
}

private fun extractHtmlReleaseNotes(html: String): String {
    if (html.isBlank()) return ""
    val block = Regex("""<div[^>]*class="[^"]*markdown-body[^"]*"[^>]*>(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        .find(html)?.groupValues?.getOrNull(1) ?: return ""
    return block
        .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("""</(p|div|li|h[1-6]|tr)>""", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("""<li[^>]*>""", RegexOption.IGNORE_CASE), "- ")
        .replace(Regex("""<[^>]+>"""), "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()
}

private val apkName = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*\\.apk", RegexOption.IGNORE_CASE)
private val releaseVersion = Regex("v?([0-9]+)\\.([0-9]+)\\.([0-9]+)")

internal fun compareReleaseVersions(remote: String, installed: String): Int? {
    val remoteParts = releaseVersion.matchEntire(remote)?.groupValues ?: return null
    val installedParts = releaseVersion.matchEntire(installed.removeSuffix("-debug"))?.groupValues
        ?: return null
    for (index in 1..3) {
        val remotePart = remoteParts[index].toLongOrNull() ?: return null
        val installedPart = installedParts[index].toLongOrNull() ?: return null
        val comparison = remotePart.compareTo(installedPart)
        if (comparison != 0) return comparison
    }
    return 0
}
