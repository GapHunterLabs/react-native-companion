package dev.gaphunter.reactnativecompanion.logs

/**
 * Named log filters saved per project, stored as one string each in the
 * IDE's project settings: `name<US>LEVEL<US>text`, with the ASCII unit
 * separator, which can't be typed into either field (control characters
 * are rejected on save). A stored value that doesn't decode is skipped,
 * never a crash.
 */
data class SavedFilter(val name: String, val filter: LogFilter)

object SavedFilters {
    const val MAX_SAVED = 20
    const val MAX_NAME = 40
    private const val SEP = '\u001F'

    class InvalidFilter(message: String) : Exception(message)

    fun validate(name: String, filter: LogFilter) {
        if (name.isBlank() || name.length > MAX_NAME) throw InvalidFilter("A filter name must be 1 to $MAX_NAME characters.")
        if (name.any { it.isISOControl() }) throw InvalidFilter("A filter name can't contain control characters.")
        if (filter.text.length > LogFilter.MAX_TEXT) throw InvalidFilter("Filter text must be at most ${LogFilter.MAX_TEXT} characters.")
        if (filter.text.any { it.isISOControl() }) throw InvalidFilter("Filter text can't contain control characters.")
    }

    fun encode(saved: SavedFilter): String {
        validate(saved.name, saved.filter)
        return listOf(saved.name, saved.filter.minimum.name, saved.filter.text).joinToString(SEP.toString())
    }

    fun decode(value: String): SavedFilter? {
        val parts = value.split(SEP)
        if (parts.size != 3) return null
        val level = LogLevel.entries.firstOrNull { it.name == parts[1] } ?: return null
        val saved = SavedFilter(parts[0], LogFilter(level, parts[2]))
        return runCatching { validate(saved.name, saved.filter); saved }.getOrNull()
    }

    /** Adds or replaces (same name, ignoring case) and keeps the newest [MAX_SAVED]. */
    fun upsert(existing: List<SavedFilter>, added: SavedFilter): List<SavedFilter> {
        validate(added.name, added.filter)
        val rest = existing.filterNot { it.name.equals(added.name, ignoreCase = true) }
        return (rest + added).takeLast(MAX_SAVED)
    }
}
