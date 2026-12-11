package com.falan.liveoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleFormatterTest {
    private val sample = SubtitleMessage(
        original = "你好世界",
        pinyin = "nǐ hǎo shì jiè",
        translations = mapOf(
            "ru" to "привет мир",
            "en" to "hello world",
            "es" to "",
            "ja" to "",
            "ko" to ""
        )
    )

    // ---------------------------------------------------------------- detectFlag

    @Test
    fun `pure chinese is detected`() {
        assertEquals("🇨🇳 ", SubtitleFormatter.detectFlag("你好世界", hasPinyin = false))
    }

    @Test
    fun `chinese with a lot of latin text gets the mixed flag`() {
        assertEquals("🇨🇳🇺🇸 ", SubtitleFormatter.detectFlag("你好 hello", hasPinyin = false))
    }

    @Test
    fun `pure japanese kana is detected`() {
        assertEquals("🇯🇵 ", SubtitleFormatter.detectFlag("こんにちは", hasPinyin = false))
    }

    @Test
    fun `japanese mixed mostly with hanzi gets the mixed flag`() {
        assertEquals("🇨🇳🇯🇵 ", SubtitleFormatter.detectFlag("漢字漢字漢字カ", hasPinyin = false))
    }

    @Test
    fun `pure korean is detected`() {
        assertEquals("🇰🇷 ", SubtitleFormatter.detectFlag("안녕하세요", hasPinyin = false))
    }

    @Test
    fun `korean mixed mostly with hanzi gets the mixed flag`() {
        assertEquals("🇨🇳🇰🇷 ", SubtitleFormatter.detectFlag("漢字漢字漢字한", hasPinyin = false))
    }

    @Test
    fun `latin only is detected`() {
        assertEquals("🇺🇸 ", SubtitleFormatter.detectFlag("hello", hasPinyin = false))
    }

    @Test
    fun `text without letters has no flag`() {
        assertEquals("", SubtitleFormatter.detectFlag("123 !!!", hasPinyin = false))
    }

    @Test
    fun `pinyin hint switches latin text to the chinese flag`() {
        assertEquals("🇨🇳🇺🇸 ", SubtitleFormatter.detectFlag("abc", hasPinyin = true))
    }

    // -------------------------------------------------------------- buildSegments

    @Test
    fun `zh_ru mode shows original pinyin and russian`() {
        val segments = SubtitleFormatter.buildSegments(sample, mode = "zh_ru", showPinyin = true)
        assertEquals(
            listOf("🇨🇳 你好世界", "nǐ hǎo shì jiè", "привет мир"),
            segments.map { it.text }
        )
    }

    @Test
    fun `all mode prefixes every translation with its language`() {
        val segments = SubtitleFormatter.buildSegments(sample, mode = "all", showPinyin = true)
        assertEquals(
            listOf("🇨🇳 你好世界", "nǐ hǎo shì jiè", "[ru] привет мир", "[en] hello world"),
            segments.map { it.text }
        )
    }

    @Test
    fun `russian only mode hides the original but keeps pinyin`() {
        val segments = SubtitleFormatter.buildSegments(sample, mode = "ru", showPinyin = true)
        assertEquals(listOf("nǐ hǎo shì jiè", "привет мир"), segments.map { it.text })
    }

    @Test
    fun `pinyin toggle removes the pinyin segment`() {
        val segments = SubtitleFormatter.buildSegments(sample, mode = "zh_en", showPinyin = false)
        assertEquals(listOf("🇨🇳 你好世界", "hello world"), segments.map { it.text })
    }

    @Test
    fun `empty message produces no segments`() {
        val empty = SubtitleMessage("", "", emptyMap())
        assertTrue(SubtitleFormatter.buildSegments(empty, mode = "all", showPinyin = true).isEmpty())
    }

    @Test
    fun `segment styles use expected scale`() {
        val segments = SubtitleFormatter.buildSegments(sample, mode = "zh_ru", showPinyin = true)
        assertEquals(1f, segments[0].scale)
        assertEquals(0.85f, segments[1].scale)
        assertEquals(0.95f, segments[2].scale)
    }

    // ---------------------------------------------------------------- JSON parsing

    @Test
    fun `json payload is parsed into a message`() {
        val raw = """
            {"zh_raw":"你好","pinyin":"nǐ hǎo","ru":"привет","en":"hello","es":"hola","ja":"こんにちは","ko":"안녕"}
        """.trimIndent()
        val message = SubtitleMessage.fromJson(raw)
        assertEquals("你好", message?.original)
        assertEquals("nǐ hǎo", message?.pinyin)
        assertEquals("привет", message?.translations?.get("ru"))
        assertEquals("hello", message?.translations?.get("en"))
        assertNull(message?.translations?.get("fr"))
    }

    @Test
    fun `missing fields become empty strings`() {
        val message = SubtitleMessage.fromJson("{}")
        assertEquals("", message?.original)
        assertEquals("", message?.pinyin)
        assertEquals("", message?.translations?.get("ru"))
    }

    @Test
    fun `malformed json is rejected`() {
        assertNull(SubtitleMessage.fromJson("not json"))
    }
}
