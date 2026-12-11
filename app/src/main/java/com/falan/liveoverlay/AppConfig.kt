package com.falan.liveoverlay

/**
 * Single source of truth for defaults, preference keys and API paths.
 * Guest build: read-only access to the public subtitle stream.
 */
object AppConfig {
    const val DEFAULT_SERVER_URL = "https://henan007.youpta.com"
    const val STREAM_PATH = "/api/stream"

    const val PREFS_NAME = "overlay_prefs"

    const val KEY_SERVER_URL = "server_url"
    const val KEY_LANG_MODE = "lang_mode"
    const val KEY_SHOW_PINYIN = "show_pinyin"
    const val KEY_FONT_SIZE = "font_size"
    const val KEY_BG_ALPHA = "bg_alpha"

    const val DEFAULT_LANG_MODE = "zh_ru"
    const val DEFAULT_FONT_SIZE = 16
    const val DEFAULT_BG_ALPHA = 200

    /**
     * Trims whitespace and trailing slashes so endpoints can be appended safely.
     * Falls back to [DEFAULT_SERVER_URL] when the value is blank.
     */
    fun normalizeBaseUrl(raw: String?): String {
        val trimmed = raw?.trim()?.trimEnd('/').orEmpty()
        return trimmed.ifBlank { DEFAULT_SERVER_URL }
    }
}
