package dev.airdesk.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for GitHub Releases OTA version comparison and release JSON parsing.
 */
class GitHubUpdaterTest {

    @Test
    fun versionComparisonDetectsNewerMinorAndPatchReleasesOnly() {
        assertEquals(listOf(0, 18), GitHubUpdater.parseVersionParts("v0.18"))
        assertEquals(listOf(0, 18, 2), GitHubUpdater.parseVersionParts("0.18.2-beta"))
        assertTrue(GitHubUpdater.isNewerVersion("v0.19", "0.18"))
        assertTrue(GitHubUpdater.isNewerVersion("0.18.1", "0.18"))
        assertTrue(GitHubUpdater.isNewerVersion("v1.0", "0.18"))
        assertFalse(GitHubUpdater.isNewerVersion("v0.18", "0.18"))
        assertFalse(GitHubUpdater.isNewerVersion("0.17", "0.18"))
        assertFalse(GitHubUpdater.isNewerVersion("v0.9", "0.18"))
    }

    @Test
    fun stableReleaseSupersedesSameVersionPreview() {
        assertTrue(GitHubUpdater.isNewerVersion("v0.25", "0.25-preview"))
        assertFalse(GitHubUpdater.isNewerVersion("v0.25-preview", "0.25-preview"))
        assertFalse(GitHubUpdater.isNewerVersion("v0.25-preview", "0.25"))
    }

    @Test
    fun releaseParserPicksApkAssetAndSkipsDrafts() {
        val json = """
            {
              "tag_name": "v0.19",
              "draft": false,
              "html_url": "https://github.com/web-enthusiast-prottoy/VYRA/releases/tag/v0.19",
              "body": "Auto update release",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://example.com/checksums.txt",
                  "size": 128
                },
                {
                  "name": "vyra-0.19.apk",
                  "browser_download_url": "https://example.com/vyra-0.19.apk",
                  "size": 180000000
                }
              ]
            }
        """.trimIndent()
        val parsed = GitHubUpdater.parseReleaseObject(json)
        assertNotNull(parsed)
        assertEquals("v0.19", parsed!!.tag)
        assertEquals("vyra-0.19.apk", parsed.apkName)
        assertEquals("https://example.com/vyra-0.19.apk", parsed.apkUrl)
        assertEquals(180000000L, parsed.apkBytes)

        val draftJson = json.replace("\"draft\": false", "\"draft\": true")
        assertNull(GitHubUpdater.parseReleaseObject(draftJson))
    }

    @Test
    fun webFallbackParsesRedirectAndExpandedAssets() {
        assertEquals(
            "v0.23",
            GitHubUpdater.parseTagFromRedirectUrl("https://github.com/web-enthusiast-prottoy/VYRA/releases/tag/v0.23"),
        )
        assertEquals(
            "v0.24",
            GitHubUpdater.parseTagFromRedirectUrl("/web-enthusiast-prottoy/VYRA/releases/tag/v0.24?foo=1"),
        )
        assertNull(GitHubUpdater.parseTagFromRedirectUrl("https://github.com/web-enthusiast-prottoy/VYRA/releases"))

        val html = """
            <ul>
              <li><a href="/web-enthusiast-prottoy/VYRA/releases/download/v0.23/checksums.txt">checksums</a></li>
              <li><a href="/web-enthusiast-prottoy/VYRA/releases/download/v0.23/vyra-v0.23.apk">vyra-v0.23.apk</a></li>
            </ul>
        """.trimIndent()
        val info = GitHubUpdater.parseExpandedAssetsHtml("v0.23", html)
        assertNotNull(info)
        assertEquals("v0.23", info!!.tag)
        assertEquals("vyra-v0.23.apk", info.apkName)
        assertEquals("https://github.com/web-enthusiast-prottoy/VYRA/releases/download/v0.23/vyra-v0.23.apk", info.apkUrl)
    }
}
