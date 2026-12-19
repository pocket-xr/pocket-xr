package com.hayeco.flipspaces

import com.hayeco.flipspaces.core.whatsnew.WhatsNew
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unreleased: the What's New screen in every language Pocket XR speaks. Each language has every one of its strings, none
 * empty or left in English, with the same %1$s places, and every topic in core's catalogue has its three lines.
 */
class WhatsNewTranslationsTest {
    private val res = sequenceOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val string = Regex("""<string name="([^"]*)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
    private val place = Regex("""%\d+\$[sd]""")

    private fun read(folder: String): Map<String, String> =
        string.findAll(File(res, "$folder/whats_new_strings.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }

    private val english = read("values")
    private val translated = res.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && File(f, "strings.xml").isFile }!!.map { it.name }.sorted()

    @Test
    fun everyTopicHasItsWords() {
        val topics = WhatsNew.RELEASES.flatMap { r -> r.notes.map { it.topic } }
        for (t in topics) for (part in listOf("title", "body", "tried")) {
            assertTrue("$t $part", english.containsKey("whats_new_${t.name.lowercase()}_$part"))
        }
    }

    @Test
    fun everyLanguageHasEveryString() {
        assertEquals(13, translated.size)
        for (folder in translated) assertEquals("$folder: the What's New strings", english.keys, read(folder).keys)
    }

    @Test
    fun theSamePlacesAndNothingEmpty() {
        for (folder in translated) {
            val t = read(folder)
            for ((key, text) in english) {
                assertEquals("$folder $key", place.findAll(text).map { it.value }.sorted().toList(), place.findAll(t.getValue(key)).map { it.value }.sorted().toList())
                assertTrue("$folder $key is empty", t.getValue(key).isNotBlank())
            }
        }
    }

    @Test
    fun theSentencesAreTranslatedNotCopied() {
        val sentences = english.filter { it.value.count { c -> c == ' ' } >= 4 }
        for (folder in translated) {
            val t = read(folder)
            for ((key, text) in sentences) assertTrue("$folder $key is still English", t.getValue(key) != text)
        }
    }

    @Test
    fun theTwoNamesOfALanguageSayTheSame() {
        assertEquals(read("values-b+zh+Hans"), read("values-zh-rCN"))
        assertEquals(read("values-b+zh+Hant"), read("values-zh-rTW"))
        assertEquals(read("values-pt"), read("values-pt-rBR"))
    }
}
