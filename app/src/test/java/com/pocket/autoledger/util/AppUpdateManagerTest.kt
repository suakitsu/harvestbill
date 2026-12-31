package com.pocket.autoledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun compareVersions_handlesSemanticAndPrereleaseCorrectly() {
        assertTrue(AppUpdateManager.compareVersions("v2.4.2", "2.4.1") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.10.0", "2.4.9") > 0)
        assertTrue(AppUpdateManager.compareVersions("3.0.0", "2.99.99") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.4.1", "2.4.1-beta.1") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.4.1-alpha.10", "2.4.1-alpha.2") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.4.1-alpha.beta", "2.4.1-alpha.10") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.4.1-alpha.2", "2.4.1-alpha.2.1") < 0)
        assertEquals(0, AppUpdateManager.compareVersions("2.4.1+build.9", "2.4.1+build.1"))
        assertEquals(0, AppUpdateManager.compareVersions("v2.4.1", "2.4.1"))
        assertEquals(0, AppUpdateManager.compareVersions("2.4", "2.4.0"))
        assertTrue(AppUpdateManager.compareVersions("2.4.0", "2.4.1") < 0)
    }

    @Test
    fun isAllowedDownloadUrl_onlyAllowsHttpsGithubHosts() {
        assertTrue(
            AppUpdateManager.isAllowedDownloadUrl(
                "https://github.com/suakitsu/harvestbill/releases/download/v2.4.1/harvestbill.apk"
            )
        )
        assertTrue(
            AppUpdateManager.isAllowedDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-123/harvestbill.apk"
            )
        )
        assertTrue(
            AppUpdateManager.isAllowedDownloadUrl(
                "https://release-assets.githubusercontent.com/abc/harvestbill.apk"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedDownloadUrl(
                "http://github.com/suakitsu/harvestbill/releases/download/v2.4.1/harvestbill.apk"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedDownloadUrl(
                "https://github.com.evil.example/harvestbill.apk"
            )
        )
        assertFalse(
            AppUpdateManager.isAllowedDownloadUrl(
                "https://evil.example/harvestbill.apk"
            )
        )
    }

    @Test
    fun parseLatestAndroidRelease_skipsIosOnlyAndDraftReleasesAndParsesDigest() {
        val sha = "f0776b886b59b0d1e57cc0e50cb64f652870a3b276cfd0bc1ade5827925e129e"
        val json = """
            [
              {
                "tag_name": "v2.5.0",
                "name": "Draft",
                "draft": true,
                "prerelease": false,
                "body": "draft",
                "html_url": "https://github.com/suakitsu/harvestbill/releases/tag/v2.5.0",
                "assets": [
                  {
                    "name": "harvestbill.apk",
                    "size": 1000,
                    "browser_download_url": "https://github.com/suakitsu/harvestbill/releases/download/v2.5.0/harvestbill.apk"
                  }
                ]
              },
              {
                "tag_name": "ios-v2.4.5",
                "name": "iOS Only",
                "draft": false,
                "prerelease": false,
                "body": "ios only",
                "html_url": "https://github.com/suakitsu/harvestbill/releases/tag/ios-v2.4.5",
                "assets": [
                  {
                    "name": "HarvestBill-unsigned.ipa",
                    "size": 550000,
                    "browser_download_url": "https://github.com/suakitsu/harvestbill/releases/download/ios-v2.4.5/HarvestBill-unsigned.ipa"
                  }
                ]
              },
              {
                "tag_name": "v2.4.2",
                "name": "v2.4.2 更新",
                "draft": false,
                "prerelease": false,
                "body": "- 新增应用内检查更新",
                "html_url": "https://github.com/suakitsu/harvestbill/releases/tag/v2.4.2",
                "assets": [
                  {
                    "name": "HarvestBill-unsigned.ipa",
                    "size": 549516,
                    "browser_download_url": "https://github.com/suakitsu/harvestbill/releases/download/v2.4.2/HarvestBill-unsigned.ipa"
                  },
                  {
                    "name": "harvestbill.apk",
                    "size": 23339648,
                    "digest": "sha256:$sha",
                    "browser_download_url": "https://github.com/suakitsu/harvestbill/releases/download/v2.4.2/harvestbill.apk"
                  }
                ]
              },
              {
                "tag_name": "v2.4.1",
                "name": "v2.4.1",
                "draft": false,
                "prerelease": false,
                "body": "older",
                "html_url": "https://github.com/suakitsu/harvestbill/releases/tag/v2.4.1",
                "assets": [
                  {
                    "name": "harvestbill.apk",
                    "size": 23339648,
                    "browser_download_url": "https://github.com/suakitsu/harvestbill/releases/download/v2.4.1/harvestbill.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val release = AppUpdateManager.parseLatestAndroidRelease(json)
        assertNotNull(release)
        assertEquals("v2.4.2", release!!.tagName)
        assertEquals("2.4.2", release.versionName)
        assertEquals("harvestbill.apk", release.apkName)
        assertEquals(23339648L, release.apkSizeBytes)
        assertEquals(sha, release.apkSha256)
        assertEquals("- 新增应用内检查更新", release.releaseNotes)
    }

    @Test
    fun parseLatestAndroidRelease_rejectsUntrustedApkUrl() {
        val json = """
            [
              {
                "tag_name": "v9.9.9",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "harvestbill.apk",
                    "size": 1234,
                    "browser_download_url": "https://evil.example/harvestbill.apk"
                  }
                ]
              }
            ]
        """.trimIndent()
        assertNull(AppUpdateManager.parseLatestAndroidRelease(json))
    }

    @Test
    fun formatBytes_rendersHumanReadableUnits() {
        assertEquals("0 B", AppUpdateManager.formatBytes(0L))
        assertEquals("537 KB", AppUpdateManager.formatBytes(549_516L))
        assertEquals("22.3 MB", AppUpdateManager.formatBytes(23_339_648L))
    }
}
