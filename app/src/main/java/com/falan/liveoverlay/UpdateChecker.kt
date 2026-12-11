package com.falan.liveoverlay

import org.json.JSONObject

/** A newer release published on GitHub, together with its APK download URL. */
data class UpdateInfo(
    val versionName: String,
    val apkUrl: String
)

/**
 * Pure helpers for the self-update check: version comparison and parsing of the
 * GitHub "latest release" JSON. Kept free of Android types so the policy can be
 * covered by plain JVM unit tests.
 */
object UpdateChecker {
    private val VERSION_REGEX = Regex("""(\d+(?:\.\d+)*)""")

    fun parseVersion(raw: String?): List<Int>? {
        val match = VERSION_REGEX.find(raw.orEmpty()) ?: return null
        return match.groupValues[1].split('.').map { part ->
            part.toIntOrNull() ?: return null
        }
    }

    /** Returns true when [remote] is strictly newer than [current]. */
    fun isNewer(remote: String, current: String): Boolean {
        val remoteParts = parseVersion(remote) ?: return false
        val currentParts = parseVersion(current) ?: return false
        for (index in 0 until maxOf(remoteParts.size, currentParts.size)) {
            val remotePart = remoteParts.getOrElse(index) { 0 }
            val currentPart = currentParts.getOrElse(index) { 0 }
            if (remotePart != currentPart) return remotePart > currentPart
        }
        return false
    }

    /**
     * Extracts the version tag and the first APK asset from the GitHub release
     * JSON. Returns null for drafts, prereleases and releases without an APK.
     */
    fun parseRelease(raw: String): UpdateInfo? {
        return try {
            val json = JSONObject(raw)
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
            val tag = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
            val assets = json.optJSONArray("assets")
            var apkUrl: String? = null
            if (assets != null) {
                for (index in 0 until assets.length()) {
                    val asset = assets.optJSONObject(index) ?: continue
                    val name = asset.optString("name")
                    val url = asset.optString("browser_download_url")
                    if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                        apkUrl = url
                        break
                    }
                }
            }
            if (tag.isBlank() || apkUrl.isNullOrBlank()) null
            else UpdateInfo(versionName = tag, apkUrl = apkUrl)
        } catch (_: Exception) {
            null
        }
    }
}
