package com.falan.liveoverlay

import org.json.JSONObject

/** A parsed subtitle payload from the SSE stream. */
data class SubtitleMessage(
    val original: String,
    val pinyin: String,
    val translations: Map<String, String>
) {
    companion object {
        val TRANSLATION_LANGS = listOf("ru", "en", "es", "ja", "ko")

        fun fromJson(raw: String): SubtitleMessage? = try {
            val json = JSONObject(raw)
            SubtitleMessage(
                original = json.optString("zh_raw", ""),
                pinyin = json.optString("pinyin", ""),
                translations = TRANSLATION_LANGS.associateWith { json.optString(it, "") }
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** One styled chunk of a rendered subtitle line. */
data class SubtitleSegment(
    val text: String,
    val color: Int,
    val scale: Float = 1f
)

/**
 * Pure subtitle formatting logic (no Android view types) so it can be
 * covered by plain JVM unit tests.
 */
object SubtitleFormatter {
    val COLOR_ORIGINAL = 0xFFFBBF24.toInt()
    val COLOR_PINYIN = 0xFFA78BFA.toInt()
    val COLOR_TRANSLATION = 0xFF34D399.toInt()

    /** Infers the language of the original text and returns a flag prefix. */
    fun detectFlag(text: String, hasPinyin: Boolean): String {
        val kana = text.count { it in '\u3040'..'\u30ff' }
        val hangul = text.count { it in '\uac00'..'\ud7af' }
        val hanzi = text.count { it in '\u4e00'..'\u9fff' }
        val latin = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        val total = kana + hangul + hanzi + latin
        if (total == 0) return ""
        if (kana > 0) {
            return if (kana.toDouble() / total >= 0.30 || hanzi == 0) "🇯🇵 " else "🇨🇳🇯🇵 "
        }
        if (hangul > 0) {
            return if (hangul.toDouble() / total >= 0.30 || hanzi == 0) "🇰🇷 " else "🇨🇳🇰🇷 "
        }
        if (hasPinyin || hanzi > 0) {
            return if (latin > 0 && latin.toDouble() / total >= 0.15) "🇨🇳🇺🇸 " else "🇨🇳 "
        }
        if (latin > 0) return "🇺🇸 "
        return ""
    }

    /**
     * Builds the ordered segments for [mode] ("zh_ru", "all", "ru", ...).
     * Keeps the original behaviour: the original line is only shown for
     * Chinese-containing modes, while pinyin follows the "show pinyin" toggle.
     */
    fun buildSegments(message: SubtitleMessage, mode: String, showPinyin: Boolean): List<SubtitleSegment> {
        val segments = mutableListOf<SubtitleSegment>()

        val showsChinese = mode == "zh" || mode == "all" || mode.startsWith("zh_")
        if (showsChinese && message.original.isNotBlank()) {
            val flag = detectFlag(message.original, message.pinyin.isNotBlank())
            segments += SubtitleSegment(flag + message.original, COLOR_ORIGINAL)
        }
        if (showPinyin && message.pinyin.isNotBlank()) {
            segments += SubtitleSegment(message.pinyin, COLOR_PINYIN, 0.85f)
        }
        for (lang in SubtitleMessage.TRANSLATION_LANGS) {
            if (mode != lang && mode != "zh_$lang" && mode != "all") continue
            val translation = message.translations[lang].orEmpty()
            if (translation.isBlank()) continue
            val prefix = if (mode == "all") "[$lang] " else ""
            segments += SubtitleSegment(prefix + translation, COLOR_TRANSLATION, 0.95f)
        }
        return segments
    }
}
