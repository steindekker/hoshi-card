package hoshi.card

import hoshi.card.jrp.JrpSentenceModel
import hoshi.card.pack.EnrichmentPack

/**
 * The hoshi-card field set: pack values for the term, `{sentence-pitch}` from the on-device
 * sentence model, and [fallbacks] (host handlebars) for fields the pack does not fill.
 *
 * ```
 * val enrichment = enricher.enrich(expression, reading, sentence, fieldTemplates + tagTemplate)
 * val value = enrichment.fill(render(enrichment.protect(template)))
 * ```
 */
class HoshiCardEnricher(
    private val pack: EnrichmentPack?,
    private val sentenceModel: JrpSentenceModel? = pack?.sentenceModel,
    private val fallbacks: Map<String, String> = HoshiCardFields.DictionaryFallbacks,
) : CardEnricher {
    override fun enrich(
        expression: String,
        reading: String,
        sentence: String,
        templates: Collection<String>,
    ): CardEnrichment {
        if (templates.none(HoshiCardFields::isReferencedBy)) return CardEnrichment.Empty
        val fromPack = pack?.lookup(expression, reading) ?: CardEnrichment.Empty
        val sentenceToken = "{${HoshiCardFields.SentencePitch}}"
        val withSentence = if (templates.none { sentenceToken in it }) {
            fromPack
        } else {
            fromPack.with(HoshiCardFields.SentencePitch, sentenceModel?.markup(sentence) ?: sentence)
        }
        return withSentence.withDefaults(fallbacks)
    }
}
