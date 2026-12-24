package com.audiostream.ai.ui

object ShareIntentParser {
    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ')', ';', '!', '?', '"', '\'')

    fun extractFirstUrl(sharedText: String?): String? {
        if (sharedText.isNullOrBlank()) return null
        val match = URL_REGEX.find(sharedText) ?: return null
        return match.value.trimEnd(*TRAILING_PUNCTUATION).takeIf { it.startsWith("http", ignoreCase = true) }
    }
}
