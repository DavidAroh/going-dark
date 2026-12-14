package com.goingdark.app.domain

import org.junit.Assert.*
import org.junit.Test

class UpdateManagerTest {
    private fun github(tag: String) = requireNotNull(UpdateManager.parseManifest("""
        {"tag_name":"$tag","assets":[{"name":"going-dark.apk","browser_download_url":"https://example.org/app.apk"}]}
    """.trimIndent()))

    @Test fun sameReleaseIsNotAnUpgrade() {
        val same = github("v1.0.0")
        assertEquals(0, same.versionCode)
        assertFalse(UpdateManager.isNewer(same, 1, "1.0.0"))
        assertFalse(UpdateManager.isNewer(github("V1.0"), 1, "1.0.0"))
    }

    @Test fun tagComponentsCompareNumerically() {
        assertTrue(UpdateManager.isNewer(github("v1.10.0"), 35, "1.9.9"))
        assertFalse(UpdateManager.isNewer(github("v1.0.0"), 2, "1.0.1"))
    }

    @Test fun explicitAndroidCodesTakePriority() {
        val manifest = requireNotNull(UpdateManager.parseManifest("""
            {"versionName":"1.0.0","versionCode":4,"apkUrl":"https://example.org/app.apk"}
        """.trimIndent()))
        assertTrue(UpdateManager.isNewer(manifest, 3, "1.0.0"))
        assertFalse(UpdateManager.isNewer(manifest, 4, "0.9.0"))
    }
}
