package com.audiostream.ai.data.local

enum class DownloadDeletePolicy(val id: String, val label: String) {
    USE_GLOBAL("USE_GLOBAL", "Global"),
    NEVER("NEVER", "Never"),
    AFTER_PLAYED("AFTER_PLAYED", "After Played"),
    AFTER_24_HOURS("AFTER_24_HOURS", "24 Hours"),
    AFTER_7_DAYS("AFTER_7_DAYS", "7 Days"),
    AFTER_30_DAYS("AFTER_30_DAYS", "30 Days"),
    KEEP_LIMIT_ONLY("KEEP_LIMIT_ONLY", "Over Limit");

    companion object {
        val GLOBAL_OPTIONS: List<DownloadDeletePolicy> = entries.filter { it != USE_GLOBAL }
        val CHANNEL_OPTIONS: List<DownloadDeletePolicy> = entries.toList()

        fun fromId(id: String?): DownloadDeletePolicy {
            return entries.firstOrNull { it.id == id } ?: USE_GLOBAL
        }
    }
}
