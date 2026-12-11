package com.falan.liveoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun parsesVersionFromTag() {
        assertEquals(listOf(1, 2, 3), UpdateChecker.parseVersion("v1.2.3"))
        assertEquals(listOf(1, 0), UpdateChecker.parseVersion("1.0"))
        assertEquals(listOf(1, 10, 0), UpdateChecker.parseVersion("release-1.10.0"))
        assertNull(UpdateChecker.parseVersion("no digits here"))
    }

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(UpdateChecker.isNewer("1.0.2", "1.0.1"))
        assertTrue(UpdateChecker.isNewer("1.10", "1.9"))
        assertTrue(UpdateChecker.isNewer("2", "1.9.9"))
        assertTrue(UpdateChecker.isNewer("1.0.1", "1.0"))
        assertFalse(UpdateChecker.isNewer("1.0.1", "1.0.1"))
        assertFalse(UpdateChecker.isNewer("1.0", "1.0.1"))
        assertFalse(UpdateChecker.isNewer("garbage", "1.0"))
    }

    @Test
    fun parsesReleaseWithApkAsset() {
        val json = """
            {
              "tag_name": "v1.0.2",
              "draft": false,
              "prerelease": false,
              "assets": [
                {"name": "notes.txt", "browser_download_url": "https://example.com/notes.txt"},
                {"name": "app-release.apk", "browser_download_url": "https://example.com/app.apk"}
              ]
            }
        """.trimIndent()

        val info = UpdateChecker.parseRelease(json)
        assertEquals("1.0.2", info?.versionName)
        assertEquals("https://example.com/app.apk", info?.apkUrl)
    }

    @Test
    fun ignoresPrereleasesAndReleasesWithoutApk() {
        val prerelease = """
            {"tag_name":"v1.0.3","prerelease":true,
             "assets":[{"name":"app.apk","browser_download_url":"https://example.com/app.apk"}]}
        """.trimIndent()
        assertNull(UpdateChecker.parseRelease(prerelease))

        val noApk = """
            {"tag_name":"v1.0.3",
             "assets":[{"name":"source.zip","browser_download_url":"https://example.com/source.zip"}]}
        """.trimIndent()
        assertNull(UpdateChecker.parseRelease(noApk))

        val noTag = """
            {"assets":[{"name":"app.apk","browser_download_url":"https://example.com/app.apk"}]}
        """.trimIndent()
        assertNull(UpdateChecker.parseRelease(noTag))

        assertNull(UpdateChecker.parseRelease("not json"))
    }
}
