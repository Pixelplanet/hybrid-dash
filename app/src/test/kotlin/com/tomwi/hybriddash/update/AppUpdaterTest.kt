package com.tomwi.hybriddash.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    @Test fun `semantic version comparison handles v prefixes and patch bumps`() {
        assertTrue(AppUpdater.compareVersions("v0.2.0", "0.1.0") > 0)
        assertTrue(AppUpdater.compareVersions("0.10.0", "0.2.1") > 0)
        assertEquals(0, AppUpdater.compareVersions("v0.2.0", "0.2.0"))
        assertTrue(AppUpdater.compareVersions("0.1.9", "0.2.0") < 0)
    }

    @Test fun `parseReleaseJson picks matching flavor apk asset`() {
        val json = """
            {
              "tag_name": "v0.2.0",
              "body": "HV battery 10-block screen + TPMS sweep",
              "assets": [
                {
                  "name": "app-personal-debug.apk",
                  "size": 12500000,
                  "url": "https://api.github.com/repos/Pixelplanet/hybrid-dash/releases/assets/101",
                  "browser_download_url": "https://github.com/Pixelplanet/hybrid-dash/releases/download/v0.2.0/app-personal-debug.apk"
                },
                {
                  "name": "app-public-debug.apk",
                  "size": 11200000,
                  "url": "https://api.github.com/repos/Pixelplanet/hybrid-dash/releases/assets/102",
                  "browser_download_url": "https://github.com/Pixelplanet/hybrid-dash/releases/download/v0.2.0/app-public-debug.apk"
                }
              ]
            }
        """.trimIndent()

        val pub = AppUpdater.parseReleaseJson(json, "public")
        assertEquals("0.2.0", pub.version)
        assertNotNull(pub.asset)
        assertEquals("app-public-debug.apk", pub.asset!!.name)

        val pers = AppUpdater.parseReleaseJson(json, "personal")
        assertEquals("app-personal-debug.apk", pers.asset!!.name)
    }

    @Test fun `parseReleaseJson matches versioned HybridDash apk filenames`() {
        val json = """
            {
              "tag_name": "v0.4.0",
              "body": "Versioned APKs and persistent backups",
              "assets": [
                {
                  "name": "HybridDash-personal-v0.4.0.apk",
                  "size": 12600000,
                  "url": "https://api.github.com/repos/Pixelplanet/hybrid-dash/releases/assets/201",
                  "browser_download_url": "https://github.com/Pixelplanet/hybrid-dash/releases/download/v0.4.0/HybridDash-personal-v0.4.0.apk"
                },
                {
                  "name": "HybridDash-public-v0.4.0.apk",
                  "size": 11300000,
                  "url": "https://api.github.com/repos/Pixelplanet/hybrid-dash/releases/assets/202",
                  "browser_download_url": "https://github.com/Pixelplanet/hybrid-dash/releases/download/v0.4.0/HybridDash-public-v0.4.0.apk"
                }
              ]
            }
        """.trimIndent()

        val pub = AppUpdater.parseReleaseJson(json, "public")
        assertEquals("HybridDash-public-v0.4.0.apk", pub.asset!!.name)

        val pers = AppUpdater.parseReleaseJson(json, "personal")
        assertEquals("HybridDash-personal-v0.4.0.apk", pers.asset!!.name)
    }
}
