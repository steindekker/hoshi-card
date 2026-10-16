package hoshi.card

/**
 * The hoshi-card handlebars. Five come from the enrichment pack; `{sentence-pitch}` is computed on
 * the device from the mining sentence. Matching is by this exact list, never by prefix.
 */
object HoshiCardFields {
    const val Definition = "definition"
    const val DefinitionSource = "definition-source"
    const val PitchGraph = "pitch-graph"
    const val FrequencyRank = "frequency-rank"
    const val ExampleSentences = "example-sentences"

    /** The mining sentence with JRP furigana and pitch markup, from the on-device sentence model. */
    const val SentencePitch = "sentence-pitch"

    /** Keys stored in a format-2 enrichment pack, in field-picker order. */
    val PackKeys: List<String> = listOf(Definition, DefinitionSource, PitchGraph, FrequencyRank, ExampleSentences)

    /** Every hoshi-card field name. */
    val All: List<String> = PackKeys + SentencePitch

    /** Matches `{name}` for exactly the names in [All]; group 1 is the name. */
    val Token: Regex = Regex("""\{(${All.joinToString("|") { Regex.escape(it) }})\}""")

    /** Whether [template] references any hoshi-card field. */
    fun isReferencedBy(template: String): Boolean = Token.containsMatchIn(template)

    /**
     * Field-picker entries as handlebars. `{sentence-pitch}` is offered once the sentence model is
     * installed, since without it the field only repeats the plain sentence.
     */
    fun fieldOptions(sentenceModelInstalled: Boolean): List<String> =
        (PackKeys + listOfNotNull(SentencePitch.takeIf { sentenceModelInstalled })).map { "{$it}" }

    /**
     * What a field renders from the installed dictionaries when no pack row supplies it. The values
     * are Yomitan-style handlebars that a host renderer understands (Hoshi Reader's names); a host
     * with different names passes its own map to [HoshiCardEnricher].
     */
    val DictionaryFallbacks: Map<String, String> = mapOf(
        Definition to "{glossary-first}",
        DefinitionSource to "{glossary-first-dictionary}",
        PitchGraph to "{pitch-accent-graphs}",
        FrequencyRank to "{frequency-harmonic-rank}",
        ExampleSentences to "",
    )
}
