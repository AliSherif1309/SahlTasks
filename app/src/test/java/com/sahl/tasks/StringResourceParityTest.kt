package com.sahl.tasks

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StringResourceParityTest {
    @Test
    fun enAndArStringsHaveExactKeyParity() {
        val keyRe = Regex("""<string\s+name="([^"]+)"""")
        val enFile = File("src/main/res/values/strings.xml")
        val arFile = File("src/main/res/values-ar/strings.xml")
        assertTrue("EN strings.xml missing", enFile.isFile)
        assertTrue("AR strings.xml missing", arFile.isFile)
        val enKeys = keyRe.findAll(enFile.readText()).map { it.groupValues[1] }.toSet()
        val arKeys = keyRe.findAll(arFile.readText()).map { it.groupValues[1] }.toSet()
        assertEquals("EN/AR strings.xml keys must match 100%", enKeys, arKeys)
        val entry = Regex("""<string\s+name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        val placeholder = Regex("""%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z]""")
        fun formats(file: File) = entry.findAll(file.readText()).associate {
            it.groupValues[1] to placeholder.findAll(it.groupValues[2]).map { match -> match.value }.sorted().toList()
        }
        assertEquals("EN/AR format placeholders must match 100%", formats(enFile), formats(arFile))
    }
}
