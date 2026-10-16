package hoshi.card.pack

import hoshi.card.HoshiCardFields
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackLookupTest {
    @Test
    fun decodesRowsCompressedAgainstThePresetDictionary() {
        // A zlib stream with a preset dictionary, the way hoshi-pack-builder writes rows.
        val decoder = Base64.getDecoder()
        val zdict = decoder.decode(
            "ZGljdD0ic2Fua29rdTgiPjxkaXYgY2xhc3M9ImFhLWpqIiBkYXRhLWRpY3Q9InNhbmtva3U4Ij48ZGl2IGNsYXNzPSJhYS1qaiIgZGF0YS1kaWN0PSJzYW5rb2t1OCI+PGRpdiBjbGFzcz0iYWEtamoiIGRhdGEtZGljdD0ic2Fua29rdTgiPjxkaXYgY2xhc3M9ImFhLWpqIiBkYXRhLWRpY3Q9InNhbmtva3U4Ij48ZGl2IGNsYXNzPSJhYS1qaiIgZGF0YS1kaWN0PSJzYW5rb2t1OCI+PGRpdiBjbGFzcz0iYWEtamoiIGRhdGEtZGljdD0ic2Fua29rdTgiPjxkaXYgY2xhc3M9ImFhLWpqIiBkYXRhLWRpY3Q9InNhbmtva3U4Ij48ZGl2IGNsYXNzPSJhYS1qaiIgZGF0YS0=",
        )
        val blob = decoder.decode(
            "ePnX9Wu5q1ZKSU3LzMssyczPU7JSQlIWA1EXg2xgDNzEGCW7lw3NjxsnPW3f9bhxZnVFrY0+UK+dko5SWlFqYWlqXnKlbhFQMdBQI2MzQ6VaAEIOJ5E=",
        )

        assertEquals(
            mapOf(
                "definition" to """<div class="aa-jj" data-dict="sankoku8">逃げ出す{x}</div>""",
                "frequency-rank" to "2361",
            ),
            EnrichmentPackFormat.decode(blob, zdict),
        )
    }

    @Test
    fun exactReadingGivesEveryValue() {
        val pack = FakePackSource(listOf(Triple("生", "なま", mapOf("definition" to "raw", "pitch-graph" to "<svg/>"))))

        val enrichment = pack.lookup("生", "なま")

        assertEquals("raw|<svg/>", enrichment.fill(enrichment.protect("{definition}|{pitch-graph}")))
    }

    @Test
    fun otherReadingKeepsOnlyReadingIndependentValues() {
        val pack = FakePackSource(listOf(Triple("生", "なま", mapOf("definition" to "raw", "pitch-graph" to "<svg/>"))))

        val enrichment = pack.lookup("生", "いき")

        assertEquals("raw|", enrichment.fill(enrichment.protect("{definition}|{pitch-graph}")))
    }

    @Test
    fun unknownTermUsesPackDefaultsBeforeRendering() {
        val pack = FakePackSource(emptyList())

        val enrichment = pack.lookup("ぴえん", "ぴえん")

        assertEquals("{glossary-first}|", enrichment.protect("{definition}|{example-sentences}"))
    }

    @Test
    fun packManifestParsesFormatTwoWithItsSentenceModel() {
        val manifest = PackManifest.parse(
            """{"format":2,"version":"v9","file":"hoshi-pack.sqlite","size":12,"sha256":"ab","built_at":"x","entries":3,
               "sentence":{"format":1,"accent":{"file":"a","version":"1","size":1,"sha256":"c"},
               "dictionary":{"file":"d","version":"2","size":2,"sha256":"e"}}}""",
        )

        assertEquals(2, manifest.format)
        assertEquals(3, manifest.entries)
        assertEquals(listOf("a", "d"), manifest.sentence?.parts()?.map { it.second.file })
        assertNull(manifest.copy(sentence = manifest.sentence?.copy(format = 2)).sentence?.parts())
    }

    @Test
    fun everyPackKeyIsAHoshiCardField() {
        assertTrue(HoshiCardFields.All.containsAll(HoshiCardFields.PackKeys))
        assertEquals(HoshiCardFields.PackKeys.toSet(), HoshiCardFields.DictionaryFallbacks.keys)
    }
}
