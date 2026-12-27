package com.jayesh.voltdex.utils

/**
 * Normalizes electrical search text and builds safe SQLite FTS4 MATCH queries.
 *
 * Key guarantees:
 * - Case-insensitive matching.
 * - Electrical terminology normalization (e.g. "6 amp" -> "6a", "2.5 mm" -> "2_5mm").
 * - Exact token matching for current ratings ("6a" will not match "16a" or "60a").
 * - Prefix matching for word tokens so partial searches like "swit" match "switch".
 * - Special characters and malformed FTS syntax are stripped safely.
 */
object SearchQueryBuilder {

    private val ampPattern = Regex("""\b(\d+(?:\.\d+)?)\s*(?:amps?|amperes?)\b""")
    private val wireSizePattern = Regex("""\b(\d+(?:\.\d+)?)\s*(?:sq\.?\s*mm|sqmm|mm2|mm)\b""")
    private val decimalPattern = Regex("""(\d+)\.(\d+)""")
    private val cleanPattern = Regex("""[^a-z0-9_\s]""")
    private val multiSpacePattern = Regex("""\s+""")
    private val currentRatingToken = Regex("""^\d+a$""")
    private val wireToken = Regex("""^\d+(?:_\d+)?mm$""")

    private val synonymMap = mapOf(
        "mcb" to "mcb",
        "mcbs" to "mcb",
        "rccb" to "rccb",
        "rccbs" to "rccb",
        "elcb" to "rccb",
        "db" to "distribution",
        "dbs" to "distribution",
        "switches" to "switch",
        "sockets" to "socket",
        "wires" to "wire",
        "cables" to "wire",
        "cable" to "wire",
        "regulators" to "regulator",
        "plates" to "plate",
        "lights" to "light",
        "boards" to "board",
        "accessories" to "accessory",
        "gray" to "grey",
        "color" to "colour"
    )

    /**
     * Normalizes text before inserting into the FTS4 index so that both
     * indexed content and user queries share identical token representations.
     */
    fun normalizeForIndex(raw: String): String {
        var text = raw.lowercase()
        text = ampPattern.replace(text) { "${it.groupValues[1]}a" }
        text = wireSizePattern.replace(text) { match ->
            val size = match.groupValues[1].replace('.', '_')
            "${size}mm"
        }
        text = decimalPattern.replace(text) { "${it.groupValues[1]}_${it.groupValues[2]}" }
        text = cleanPattern.replace(text, " ")
        text = multiSpacePattern.replace(text, " ").trim()
        return text
    }

    /**
     * Builds a safe FTS4 MATCH expression from a user's raw query.
     * Returns an empty string if no valid search tokens remain.
     */
    fun buildFtsQuery(rawQuery: String): String {
        if (rawQuery.isBlank()) return ""

        var text = rawQuery.lowercase()
        // Normalize electrical units before stripping punctuation
        text = ampPattern.replace(text) { "${it.groupValues[1]}a" }
        text = wireSizePattern.replace(text) { match ->
            val size = match.groupValues[1].replace('.', '_')
            "${size}mm"
        }
        text = decimalPattern.replace(text) { "${it.groupValues[1]}_${it.groupValues[2]}" }
        text = cleanPattern.replace(text, " ")
        text = multiSpacePattern.replace(text, " ").trim()

        if (text.isEmpty()) return ""

        val tokens = text.split(' ')
            .filter { it.isNotBlank() }
            .filterNot { it == "and" || it == "or" || it == "not" || it == "near" }
            .map { synonymMap[it] ?: it }
            .distinct()

        if (tokens.isEmpty()) return ""

        return tokens.joinToString(" ") { token ->
            when {
                // Exact token match for ratings like 6a, 16a, 32a, 63a and wire sizes like 2_5mm
                currentRatingToken.matches(token) || wireToken.matches(token) -> token
                // Prefix match for partial words/codes (e.g. "swit*", "hav*", "anc*")
                token.length >= 2 -> "$token*"
                else -> token
            }
        }
    }
}
