package hoshi.card

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HoshiCardFieldsTest {
    @Test
    fun onlyTheListedNamesAreHoshiCardFields() {
        HoshiCardFields.All.forEach { assertTrue(it, HoshiCardFields.isReferencedBy("a {$it} b")) }
        listOf("{ae-definition}", "{ae-tags}", "{definitions}", "{definition-sources}", "{sentence}", "{pitch}", "definition")
            .forEach { assertFalse(it, HoshiCardFields.isReferencedBy(it)) }
    }

    @Test
    fun unknownHandlebarsAreLeftToTheHostRenderer() {
        val enrichment = CardEnrichment(mapOf("definition" to "x"))

        assertEquals("{ae-definition}|{glossary}|x", enrichment.fill(enrichment.protect("{ae-definition}|{glossary}|{definition}")))
    }

    @Test
    fun fieldPickerOffersSentencePitchOnlyWithASentenceModel() {
        assertEquals(
            listOf("{definition}", "{definition-source}", "{pitch-graph}", "{frequency-rank}", "{example-sentences}"),
            HoshiCardFields.fieldOptions(sentenceModelInstalled = false),
        )
        assertEquals("{sentence-pitch}", HoshiCardFields.fieldOptions(sentenceModelInstalled = true).last())
    }

    @Test
    fun aDefinitionAndItsSourceDoNotCollide() {
        val enrichment = CardEnrichment(mapOf("definition" to "D", "definition-source" to "S"))

        assertEquals("D/S", enrichment.fill(enrichment.protect("{definition}/{definition-source}")))
    }
}
