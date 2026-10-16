package hoshi.card

import hoshi.card.jrp.SentenceModelPart
import hoshi.card.pack.EnrichmentPack
import hoshi.card.pack.EnrichmentPackFormat
import hoshi.card.pack.FakePackSource
import hoshi.card.pack.InMemoryPackSettings
import hoshi.card.pack.PackSource
import hoshi.card.pack.testSentenceModel
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HoshiCardEnricherTest {
    private val directory: File = Files.createTempDirectory("hoshi-card").toFile()

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun missingPackFillsFieldsFromTheInstalledDictionaries() {
        val enrichment = HoshiCardEnricher(pack()).enrich(
            expression = "食べる",
            reading = "たべる",
            sentence = "パンを食べる。",
            templates = listOf("{definition}", "{definition-source}", "{pitch-graph}", "{frequency-rank}"),
        )

        assertEquals(
            "{glossary-first}|{glossary-first-dictionary}|{pitch-accent-graphs}|{frequency-harmonic-rank}|",
            enrichment.protect("{definition}|{definition-source}|{pitch-graph}|{frequency-rank}|{example-sentences}"),
        )
    }

    @Test
    fun packValuesSurviveTheHostRendererVerbatim() {
        installPack(
            FakePackSource(
                listOf(Triple("逃れる", "のがれる", mapOf("definition" to "<div>にげ出す。{x}</div>", "frequency-rank" to "2361"))),
            ),
        )
        val enrichment = HoshiCardEnricher(pack()).enrich("逃れる", "のがれる", "", listOf("{definition}{frequency-rank}"))

        // A renderer that blanks every handlebar it does not know.
        val rendered = Regex("""\{[^{}]*\}""").replace(enrichment.protect("{definition}|{frequency-rank}|{glossary}"), "")

        assertEquals("<div>にげ出す。{x}</div>|2361|", enrichment.fill(rendered))
    }

    @Test
    fun templatesWithoutHoshiCardFieldsSkipTheLookup() {
        var opened = 0
        installPack(FakePackSource(emptyList()))
        val enricher = HoshiCardEnricher(pack(openPack = { opened++; FakePackSource(emptyList()) }))

        assertSame(CardEnrichment.Empty, enricher.enrich("猫", "ねこ", "猫。", listOf("{expression}", "{ae-definition}")))
        assertEquals(1, opened) // the pack info read at start-up only
    }

    @Test
    fun sentencePitchGetsJrpMarkupFromTheInstalledModel() {
        val opened = mutableListOf<String>()
        val model = testSentenceModel(directory, opened) { text ->
            if (text == "難を逃れる。") "{[難|なん];1}を{[逃|のが]れる;3}。" else text
        }
        installSentenceModel(model)
        val enricher = HoshiCardEnricher(pack(), sentenceModel = model)

        val enrichment = enricher.enrich("逃れる", "のがれる", "難を逃れる。", listOf("{sentence-pitch}"))

        assertEquals("{[難|なん];1}を{[逃|のが]れる;3}。", enrichment.fill(enrichment.protect("{sentence-pitch}")))
        assertEquals(listOf("acc", "dic"), opened)
        enricher.enrich("逃れる", "のがれる", "難を逃れる。", listOf("{sentence-pitch}"))
        assertEquals(2, opened.size) // opened once, kept open
    }

    @Test
    fun sentencePitchFallsBackToThePlainSentence() {
        val notInstalled = HoshiCardEnricher(pack(), sentenceModel = testSentenceModel(directory) { error("unused") })
        notInstalled.enrich("", "", "難を逃れる。", listOf("{sentence-pitch}")).let {
            assertEquals("難を逃れる。", it.fill(it.protect("{sentence-pitch}")))
        }

        val failingModel = testSentenceModel(directory) { error("tokenizer exploded") }
        installSentenceModel(failingModel)
        HoshiCardEnricher(pack(), sentenceModel = failingModel).enrich("逃れる", "のがれる", "難を逃れる。", listOf("{sentence-pitch}")).let {
            assertEquals("難を逃れる。", it.fill(it.protect("{sentence-pitch}")))
        }
    }

    @Test
    fun hostFallbacksReplaceTheDefaults() {
        val enricher = HoshiCardEnricher(null, sentenceModel = null, fallbacks = mapOf("definition" to "{glossary}"))

        val enrichment = enricher.enrich("猫", "ねこ", "猫だ。", listOf("{definition}{sentence-pitch}"))

        assertEquals("{glossary}|猫だ。", enrichment.fill(enrichment.protect("{definition}|{sentence-pitch}")))
    }

    private fun installPack(source: FakePackSource) {
        File(directory, EnrichmentPackFormat.FILE_NAME).writeText(source.meta.version)
    }

    private fun installSentenceModel(model: hoshi.card.jrp.JrpSentenceModel) {
        for ((part, content) in listOf(SentenceModelPart.Accent to "acc", SentenceModelPart.Dictionary to "dic")) {
            val staged = File(directory, part.fileName + ".staged").apply { writeText(content) }
            model.install(part, staged, "1")
        }
    }

    private fun pack(
        openPack: (File) -> PackSource = { FakePackSource(
            listOf(Triple("逃れる", "のがれる", mapOf("definition" to "<div>にげ出す。{x}</div>", "frequency-rank" to "2361"))),
        ) },
    ) = EnrichmentPack(
        directory = directory,
        settings = InMemoryPackSettings(),
        scope = CoroutineScope(Dispatchers.Unconfined),
        ioDispatcher = Dispatchers.Unconfined,
        sentenceModel = testSentenceModel(directory) { it },
        openPack = openPack,
    )
}
