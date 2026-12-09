package studio.alans.meallog

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import org.json.JSONObject

/**
 * The shared glance status (9 Dec 2026): the same word and colour as the watch, FX Watcher's widget and the Garmin
 * faces, worked out by the Glucose MCP (glance.py) and passed on by meal-sync (GET /app/glance, and `glance` in
 * /app/hypo/view). Meal Log never works out its own trend word for "now" when it has this. Pure (tests).
 */
data class Glance(val label: String, val key: String, val level: String?, val trend: String?, val arrow: String?,
                  val value: Double?, val lowInMin: Int?) {
    /** Index into [BandColors]: low and low_soon red, low_side amber, ok green, high orange, very_high purple. */
    val band: Int? get() = band(key)

    companion object {
        fun band(key: String?): Int? = when (key) {
            "low", "low_soon" -> 0; "low_side" -> 1; "ok" -> 2; "high" -> 3; "very_high" -> 4; else -> null
        }

        fun of(j: JSONObject?): Glance? {
            j ?: return null
            fun s(k: String) = if (j.has(k) && !j.isNull(k)) j.optString(k).trim().ifBlank { null } else null
            val label = s("label") ?: return null
            val key = s("key") ?: return null
            if (key == "none") return null
            return Glance(label, key, s("level"), s("trend"), s("arrow"),
                if (j.has("value") && !j.isNull("value")) j.optDouble("value").takeIf { !it.isNaN() } else null,
                if (j.has("low_in_min") && !j.isNull("low_in_min")) j.optInt("low_in_min") else null)
        }
    }
}

/** One low episode from the shared low tiers (GET /app/lows, `lows` in /app/hypo/view). Pure (tests). */
data class LowEpisode(val tier: String, val words: String, val label: String, val lowest: Double?, val lowestAt: Long?,
                      val minutesUnder: Int?, val ongoing: Boolean) {
    companion object {
        fun of(j: JSONObject?): LowEpisode? {
            j ?: return null
            val tier = j.optString("tier").takeIf { it in LowTier.TIERS } ?: return null
            val words = j.optString("words").ifBlank { LowTier.word(tier) }
            val lowest = if (j.has("lowest") && !j.isNull("lowest")) j.optDouble("lowest").takeIf { !it.isNaN() } else null
            return LowEpisode(tier, words, j.optString("label").takeIf { it.isNotBlank() && it != "null" }
                ?: (words + (lowest?.let { " to %.1f".format(java.util.Locale.US, it) } ?: "")),
                lowest, Api.parseStamp(j.optString("lowest_at")),
                if (j.has("minutes_under") && !j.isNull("minutes_under")) j.optInt("minutes_under") else null,
                j.optBoolean("ongoing"))
        }
    }
}

/**
 * The shared low tier names and colours (9 Dec 2026, approved by Alan; nightscout mcp/lows.py): dip amber, low red,
 * significant and severe low deep red. Always with the word, never colour alone.
 */
object LowTier {
    val TIERS = listOf("dip", "low", "significant", "severe")
    private val LIGHT = mapOf("dip" to 0xFFC48A00, "low" to 0xFFD0312D, "significant" to 0xFF8E1622, "severe" to 0xFF8E1622)
    private val DARK = mapOf("dip" to 0xFFC29000, "low" to 0xFFE8506E, "significant" to 0xFFFF8095, "severe" to 0xFFFF8095)

    fun word(tier: String): String = when (tier) { "significant" -> "significant low"; "severe" -> "severe low"; else -> tier }

    /** The tier a phrase names: "significant low" -> significant, "dip" -> dip. */
    fun tierOf(phrase: String): String? = when (phrase.lowercase()) {
        "severe low" -> "severe"; "significant low" -> "significant"; "dip" -> "dip"; "low" -> "low"; else -> null
    }

    fun color(tier: String, dark: Boolean): Color = Color((if (dark) DARK else LIGHT)[tier] ?: LIGHT.getValue("low"))

    @Composable
    fun color(tier: String): Color = color(tier, isSystemInDarkTheme())

    /**
     * Tier names in a sentence that name a past low: "significant low" and "severe low" anywhere, "dip" anywhere,
     * "low" only next to a reading ("the 3.6 low", "low to 3.2", "low at 19:31"), so "Treat a low" stays plain.
     */
    val PHRASE = Regex("""(?i)\b(severe low|significant low|dips?|(?<=\d\s)low|low(?=\s+(?:to|at|of)\s+\d))\b""")

    /** The phrases to colour: (start, end, tier). Pure (tests). */
    fun spans(text: String): List<Triple<Int, Int, String>> = PHRASE.findAll(text).mapNotNull { m ->
        tierOf(m.value.removeSuffix("s").removeSuffix("S"))?.let { Triple(m.range.first, m.range.last + 1, it) }
    }.toList()

    fun annotate(text: String, dark: Boolean): AnnotatedString = buildAnnotatedString {
        var at = 0
        spans(text).forEach { (s, e, tier) ->
            append(text.substring(at, s))
            withStyle(SpanStyle(color = color(tier, dark), fontWeight = FontWeight.SemiBold)) { append(text.substring(s, e)) }
            at = e
        }
        append(text.substring(at))
    }

    @Composable
    fun annotate(text: String): AnnotatedString = annotate(text, isSystemInDarkTheme())
}
