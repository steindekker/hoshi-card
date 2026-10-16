package hoshi.card.pack

import hoshi.card.HoshiCardFields
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import kotlinx.serialization.json.Json

/** In-memory format-2 pack with the builder's lookup semantics: exact reading first, else the term's first row. */
internal class FakePackSource(
    rows: List<Triple<String, String, Map<String, String>>>,
    version: String = "v1",
    format: Int = EnrichmentPackFormat.VERSION,
    defaults: Map<String, String> = mapOf(HoshiCardFields.Definition to "{glossary-first}"),
    fallbackKeys: Set<String> = setOf(
        HoshiCardFields.Definition,
        HoshiCardFields.DefinitionSource,
        HoshiCardFields.ExampleSentences,
    ),
) : PackSource {
    private val zdict = "<div class=\"aa-jj\" data-dict=\"sankoku8\">".repeat(4).toByteArray()
    private val encoded = rows.map { (term, reading, values) -> Triple(term, reading, compress(values)) }
    var closed = false
        private set

    override val meta = PackMeta(
        format = format,
        version = version,
        builtAt = "2026-10-08T08:35:05+00:00",
        entries = rows.size,
        zdict = zdict,
        defaults = defaults,
        fallbackKeys = fallbackKeys,
        keys = HoshiCardFields.PackKeys,
    )

    override fun row(term: String, reading: String): PackRow? {
        val candidates = encoded.filter { it.first == term }
        val pick = candidates.firstOrNull { it.second == reading } ?: candidates.firstOrNull() ?: return null
        return PackRow(pick.second, pick.third)
    }

    override fun close() {
        closed = true
    }

    private fun compress(values: Map<String, String>): ByteArray {
        val deflater = Deflater(9)
        deflater.setDictionary(zdict)
        deflater.setInput(Json.encodeToString(values).toByteArray())
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }
}
