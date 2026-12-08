package com.sahl.tasks

import org.junit.Assert.*
import org.junit.Test

class UpdaterTest {
    @Test fun comparesVersions() {
        assertTrue(Updater.compareVersions("v1.14", "v1.15")!! < 0)
        assertTrue(Updater.compareVersions("v1.14", "v1.14.1")!! < 0)
        assertEquals(0, Updater.compareVersions("v1.14", "1.14.0"))
        assertNull(Updater.compareVersions("v1.14-beta", "1.14"))
        assertNull(Updater.compareVersions("", "1.14"))
        assertNull(Updater.compareVersions("1.999999999999999999", "1.14"))
    }

    @Test fun parsesReleaseAndSelectsExpectedAsset() {
        val json = """{"tag_name":"v1.15","body":"# Changes\nBetter tasks","assets":[
            {"name":"other.apk","browser_download_url":"https://github.com/AliSherif1309/SahlTasks/releases/download/v1.15/other.apk"},
            {"name":"SahlTasks-v1.15.apk","state":"uploaded","browser_download_url":"https://github.com/AliSherif1309/SahlTasks/releases/download/v1.15/SahlTasks-v1.15.apk"}]}"""
        val r = Updater.parseRelease(json)
        assertEquals("v1.15", r.tag)
        assertTrue(r.apk.endsWith("/SahlTasks-v1.15.apk"))
        assertEquals("Better tasks", r.notes)
        assertThrows(Exception::class.java) { Updater.parseRelease(json.replace("https://github.com", "http://github.com")) }
        assertThrows(Exception::class.java) { Updater.parseRelease(json.replace("v1.15/SahlTasks-v1.15.apk", "v1.14/SahlTasks-v1.15.apk")) }
    }

    @Test fun rejectsUnsafeUrls() {
        val good = "https://github.com/AliSherif1309/SahlTasks/releases/download/v1.15/SahlTasks-v1.15.apk"
        assertTrue(Updater.validAsset(good))
        for (bad in listOf(good.replace("https:", "http:"), good.replace("github.com", "github.com.evil.test"),
                good.replace("github.com", "user@github.com"), good + "?x=1", good.replace("v1.15/", "%2e%2e/"))) {
            assertFalse(bad, Updater.validAsset(bad))
        }
    }

    @Test fun throttlesAutomaticChecks() {
        val interval = Updater.INTERVAL
        assertTrue(Updater.due(interval, 0))
        assertFalse(Updater.due(interval, 1))
        assertTrue(Updater.due(interval + 1, 1))
        assertTrue(Updater.due(10, 20))
    }
}
