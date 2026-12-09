package com.sahl.tasks

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArabicStringsQualityTest {
    private fun strings(locale: String): Map<String, String> {
        val file = File("src/main/res/$locale/strings.xml")
        assertTrue("Missing $file", file.isFile)
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val nodes = factory.newDocumentBuilder().parse(file).getElementsByTagName("string")
        val result = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val key = node.attributes.getNamedItem("name").nodeValue
            assertTrue("Duplicate $locale key: $key", !result.containsKey(key))
            result[key] = node.textContent
        }
        return result
    }

    @Test
    fun keysAndFormatPlaceholdersMatch() {
        val en = strings("values")
        val ar = strings("values-ar")
        assertEquals("EN/AR keys", en.keys, ar.keys)
        val format = Regex("""%(?:\d+\$)?[-#+ 0,(<]*\d*(?:\.\d+)?(?:[tT][a-zA-Z]|[a-zA-Z%])""")
        for ((key, value) in en) {
            fun tokens(s: String) = format.findAll(s).map { it.value }.sorted().toList()
            assertEquals("Format placeholders: $key", tokens(value), tokens(ar.getValue(key)))
        }
    }

    @Test
    fun arabicOrthographyAndPunctuation() {
        val wrong = listOf(
            "اعدادات", "اشعارات", "اضافة", "الغاء", "اغلاق", "انشاء",
            "ايقاف", "اظهار", "اخفاء", "اعادة", "ارسال", "اذن", "امس",
            "او", "اكثر", "اقل", "افضل", "اسبوع", "اخرى",
            "علي", "الي", "حتي", "متي", "قائمه", "نسخه", "مهمه", "عاده"
        )
        // Match whole words, including common attached conjunctions and articles.
        // This is a targeted regression guard, not a general Arabic spell checker.
        val spelling = Regex("""(?<![\p{L}\p{M}])(?:[وف])?(?:[بل])?(?:ال)?(?:${wrong.joinToString("|")})(?![\p{L}\p{M}])""")
        val arabic = Regex("""\p{IsArabic}""")
        val errors = mutableListOf<String>()
        for ((key, value) in strings("values-ar")) {
            val plain = value.replace(Regex("""[\p{M}]"""), "")
            spelling.findAll(plain).forEach { errors += "$key: spelling: ${it.value}" }
            if (Regex("""[ \t]{2,}""").containsMatchIn(value))
                errors += "$key: repeated spaces"
            if (arabic.containsMatchIn(value) && Regex("""[,?;]""").containsMatchIn(value))
                errors += "$key: use Arabic punctuation in prose"
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }
}
