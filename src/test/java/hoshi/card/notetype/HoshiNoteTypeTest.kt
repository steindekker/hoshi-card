package hoshi.card.notetype

import hoshi.card.HoshiCardFields
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HoshiNoteTypeTest {
    @Test
    fun specReadsTheCardDesignFromTheLibraryAssets() {
        val spec = HoshiNoteType.spec { path -> File("src/main/assets", path).readText() }

        assertEquals("Hoshi", spec.name)
        assertEquals(HoshiNoteType.Fields, spec.fields)
        assertTrue(spec.css.isNotBlank())
        val referenced = Regex("""\{\{[#^/]?([^}]+)}}""").findAll(spec.front + spec.back)
            .map { it.groupValues[1].substringAfterLast(':') }
            .toSet()
        assertTrue("Term" in referenced)
        assertEquals(emptySet<String>(), referenced - HoshiNoteType.Fields.toSet() - setOf("Tags", "FrontSide"))
    }

    @Test
    fun defaultMappingTargetsRealFieldsAndUsesEveryHoshiCardField() {
        assertTrue(HoshiNoteType.Fields.containsAll(HoshiNoteType.DefaultFieldMapping.keys))
        val used = HoshiNoteType.DefaultFieldMapping.values.flatMap { template ->
            HoshiCardFields.Token.findAll(template).map { it.groupValues[1] }.toList()
        }
        assertEquals(HoshiCardFields.All.toSet(), used.toSet())
        assertEquals("{sentence-pitch}", HoshiNoteType.DefaultFieldMapping["Sentence"])
    }
}
