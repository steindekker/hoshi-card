package hoshi.card

/**
 * Values for the hoshi-card fields of one card, applied around a host's own handlebar renderer:
 *
 * 1. [protect] each template before rendering. A field with a value becomes a brace-free
 *    placeholder (renderers usually blank handlebars they do not know); a field without one is
 *    replaced by its default, which may itself be a host handlebar such as `{glossary-first}` and
 *    then renders as usual.
 * 2. Render the protected template with the host renderer.
 * 3. [fill] the rendered text, which puts the values back. Values are never re-parsed as
 *    handlebars, so dictionary HTML or JRP markup with braces is safe.
 */
class CardEnrichment(
    private val values: Map<String, String>,
    private val defaults: Map<String, String> = emptyMap(),
) {
    /** The value for [key] (a [HoshiCardFields] name), without defaults. */
    fun value(key: String): String? = values[key]

    fun protect(template: String): String =
        HoshiCardFields.Token.replace(template) { match ->
            val key = match.groupValues[1]
            if (key in values) placeholder(key) else defaults[key].orEmpty()
        }

    fun fill(rendered: String): String =
        if (PlaceholderOpen !in rendered) {
            rendered
        } else {
            values.entries.fold(rendered) { acc, (key, value) -> acc.replace(placeholder(key), value) }
        }

    fun with(key: String, value: String): CardEnrichment = CardEnrichment(values + (key to value), defaults)

    /** Defaults for keys without a value. Keys that already have a value or a default are left alone. */
    fun withDefaults(extra: Map<String, String>): CardEnrichment =
        CardEnrichment(values, defaults + extra.filterKeys { it !in values && it !in defaults })

    override fun equals(other: Any?): Boolean =
        other is CardEnrichment && other.values == values && other.defaults == defaults

    override fun hashCode(): Int = values.hashCode() * 31 + defaults.hashCode()

    override fun toString(): String = "CardEnrichment(values=${values.keys}, defaults=${defaults.keys})"

    private fun placeholder(key: String): String = "$PlaceholderOpen$key$PlaceholderClose"

    companion object {
        /** Private-use characters that never occur in a template or a rendered dictionary entry. */
        private const val PlaceholderOpen = '\uE000'
        private const val PlaceholderClose = '\uE001'

        val Empty = CardEnrichment(emptyMap())
    }
}

/** Produces the hoshi-card field values for one card. */
fun interface CardEnricher {
    /**
     * Values for the card of [expression] read as [reading], mined from [sentence]. [templates] are
     * the field and tag templates the card uses; fields none of them reference are not computed.
     * Blocking: call off the main thread.
     */
    fun enrich(expression: String, reading: String, sentence: String, templates: Collection<String>): CardEnrichment

    companion object {
        val None = CardEnricher { _, _, _, _ -> CardEnrichment.Empty }
    }
}
