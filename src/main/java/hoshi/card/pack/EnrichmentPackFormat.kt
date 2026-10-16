package hoshi.card.pack

import hoshi.card.CardEnrichment
import hoshi.card.internal.CardJson
import hoshi.card.internal.int
import hoshi.card.internal.obj
import hoshi.card.internal.parseObject
import hoshi.card.internal.requireInt
import hoshi.card.internal.requireLong
import hoshi.card.internal.requireString
import hoshi.card.jrp.SentenceModelPart
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.util.zip.Inflater
import kotlinx.serialization.json.JsonObject

/**
 * The enrichment pack, format 2, as written by hoshi-pack-builder. A SQLite file:
 *
 * - `meta(key, value)`: `format` ("2"), `version`, `built_at`, `entries`, `zdict` (blob, the
 *   shared zlib preset dictionary), `keys` (JSON list of the keys rows carry), `fallback_keys`
 *   (JSON list of reading-independent keys) and `defaults` (JSON map, `{"definition": "{glossary-first}"}`).
 * - `entries(term, reading, data)`: `data` is a zlib stream, compressed against `zdict`, of a JSON
 *   object from [hoshi.card.HoshiCardFields.PackKeys] to finished field HTML.
 *
 * Every enrichment rule lives in the builder; the device only looks rows up.
 */
object EnrichmentPackFormat {
    const val VERSION = 2

    /** File name of the installed pack inside the data directory. */
    const val FILE_NAME = "hoshi-pack.sqlite"

    /** Conventional data directory (under the app's files dir) for the pack and the sentence model. */
    const val DIRECTORY = "enrich"

    /** Inflates one row compressed against the pack's shared preset dictionary [zdict]. */
    fun decode(blob: ByteArray, zdict: ByteArray): Map<String, String> {
        val inflater = Inflater()
        val out = ByteArrayOutputStream(blob.size * 4)
        val buffer = ByteArray(8192)
        try {
            inflater.setInput(blob)
            while (!inflater.finished()) {
                val read = inflater.inflate(buffer)
                if (read == 0) {
                    when {
                        inflater.needsDictionary() -> inflater.setDictionary(zdict)
                        inflater.needsInput() -> error("Truncated enrichment pack row.")
                    }
                }
                out.write(buffer, 0, read)
            }
        } finally {
            inflater.end()
        }
        return CardJson.decodeFromString(out.toString(Charsets.UTF_8.name()))
    }
}

data class PackMeta(
    val format: Int,
    val version: String,
    val builtAt: String,
    val entries: Int,
    val zdict: ByteArray,
    val defaults: Map<String, String>,
    val fallbackKeys: Set<String>,
    val keys: List<String> = emptyList(),
) {
    override fun equals(other: Any?): Boolean =
        other is PackMeta && other.format == format && other.version == version && other.builtAt == builtAt &&
            other.entries == entries && other.zdict.contentEquals(zdict) && other.defaults == defaults &&
            other.fallbackKeys == fallbackKeys && other.keys == keys

    override fun hashCode(): Int = version.hashCode() * 31 + zdict.contentHashCode()
}

class PackRow(val reading: String, val data: ByteArray)

/** An opened pack file. [SqlitePackSource] on Android; tests use an in-memory source. */
interface PackSource : Closeable {
    val meta: PackMeta

    /** The term's row for [reading] if present, else its first row in chain order, else null. */
    fun row(term: String, reading: String): PackRow?
}

/**
 * The pack's lookup contract: the exact (term, reading) row gives every value; another reading of
 * the term gives only the reading-independent [PackMeta.fallbackKeys]; an unknown term gives nothing.
 * The pack's defaults always apply to keys without a value.
 */
fun PackSource.lookup(term: String, reading: String): CardEnrichment {
    val row = row(term, reading) ?: return CardEnrichment(emptyMap(), meta.defaults)
    val values = EnrichmentPackFormat.decode(row.data, meta.zdict)
    val usable = if (row.reading == reading) values else values.filterKeys { it in meta.fallbackKeys }
    return CardEnrichment(usable, meta.defaults)
}

/** The server's `pack.json`. */
data class PackManifest(
    val format: Int,
    val version: String,
    val file: String,
    val size: Long,
    val sha256: String,
    val entries: Int = 0,
    /** The separately versioned sentence model; null when the server has none. */
    val sentence: SentenceModelManifest? = null,
) {
    companion object {
        /** Parses `pack.json`; throws [IllegalArgumentException] when a required key is missing. */
        fun parse(raw: String): PackManifest {
            val root = parseObject(raw)
            return PackManifest(
                format = root.requireInt("format"),
                version = root.requireString("version"),
                file = root.requireString("file"),
                size = root.requireLong("size"),
                sha256 = root.requireString("sha256"),
                entries = root.int("entries") ?: 0,
                sentence = root.obj("sentence")?.let { sentence ->
                    SentenceModelManifest(
                        format = sentence.requireInt("format"),
                        accent = sentence.obj("accent")?.let(::fileManifest),
                        dictionary = sentence.obj("dictionary")?.let(::fileManifest),
                    )
                },
            )
        }

        private fun fileManifest(json: JsonObject) = PackFileManifest(
            file = json.requireString("file"),
            version = json.requireString("version"),
            size = json.requireLong("size"),
            sha256 = json.requireString("sha256"),
        )
    }
}

data class SentenceModelManifest(
    val format: Int,
    val accent: PackFileManifest? = null,
    val dictionary: PackFileManifest? = null,
) {
    /** Both parts, or null when the model is incomplete or in a format this library cannot read. */
    fun parts(): List<Pair<SentenceModelPart, PackFileManifest>>? {
        if (format != VERSION) return null
        return listOf(
            SentenceModelPart.Accent to (accent ?: return null),
            SentenceModelPart.Dictionary to (dictionary ?: return null),
        )
    }

    companion object {
        const val VERSION = 1
    }
}

data class PackFileManifest(
    val file: String,
    val version: String,
    val size: Long,
    val sha256: String,
)
