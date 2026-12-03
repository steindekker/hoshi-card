package hoshi.card.jrp

import hoshi.card.HoshiCardFields
import hoshi.card.pack.EnrichmentPack
import hoshi.card.pack.EnrichmentPackFormat
import hoshi.card.pack.ExternalPackSource
import hoshi.card.pack.FakePackSource
import hoshi.card.pack.InMemoryPackSettings
import hoshi.card.pack.PackSource
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExternalSourcesTest {
    private lateinit var directory: File

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("hoshi-external-sources").toFile()
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun enrichmentPackUsesExternalSourceReloadsOnVersionChangeAndFallsBackToLocal() {
        var externalVersion: String? = "v1"
        var openCount = 0
        var closedCount = 0

        val external = object : ExternalPackSource {
            override fun availableVersion(): String? = externalVersion
            override fun open(): PackSource {
                openCount++
                val version = externalVersion!!
                val delegate = FakePackSource(
                    rows = listOf(Triple("猫", "ねこ", mapOf(HoshiCardFields.Definition to "ext-$version"))),
                    version = version,
                )
                return object : PackSource by delegate {
                    override fun close() {
                        closedCount++
                        delegate.close()
                    }
                }
            }
        }

        val localFile = File(directory, EnrichmentPackFormat.FILE_NAME).apply { writeText("local") }
        val pack = EnrichmentPack(
            directory = directory,
            settings = InMemoryPackSettings(),
            scope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            openPack = {
                FakePackSource(
                    rows = listOf(Triple("猫", "ねこ", mapOf(HoshiCardFields.Definition to "local-def"))),
                    version = "local-v1",
                )
            },
            externalSource = external,
        )

        assertTrue(pack.usingExternalSource.value)
        assertEquals("v1", pack.info.value?.version)
        assertEquals("ext-v1", pack.value("猫", "ねこ", HoshiCardFields.Definition))
        assertEquals(1, openCount)

        // Updating external version reopens and closes the prior handle.
        externalVersion = "v2"
        pack.refresh()
        assertTrue(pack.usingExternalSource.value)
        assertEquals("v2", pack.info.value?.version)
        assertEquals("ext-v2", pack.value("猫", "ねこ", HoshiCardFields.Definition))
        assertEquals(2, openCount)
        assertEquals(1, closedCount)

        // External disappearing falls back cleanly to local pack.
        externalVersion = null
        pack.refresh()
        assertFalse(pack.usingExternalSource.value)
        assertEquals("local-v1", pack.info.value?.version)
        assertEquals("local-def", pack.value("猫", "ねこ", HoshiCardFields.Definition))
        assertEquals(2, closedCount)

        // Removing local file too leaves pack uninstalled.
        assertTrue(localFile.delete())
        val packWithoutLocal = EnrichmentPack(
            directory = directory,
            settings = InMemoryPackSettings(),
            scope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            externalSource = external,
        )
        assertNull(packWithoutLocal.info.value)
        assertNull(packWithoutLocal.lookup("猫", "ねこ"))
    }

    @Test
    fun sentenceModelUsesExternalSourceReloadsOnVersionChangeAndFallsBackToLocal() {
        var externalVersion: String? = "v1"
        var openCount = 0
        var closedCount = 0

        val external = object : ExternalSentenceModelSource {
            override fun availableVersion(): String? = externalVersion
            override fun openAccentRows(): JrpAccentRows = object : JrpAccentRows {
                override fun positions(lemma: String, reading: String): String? = null
                override fun readings(lemma: String): List<Pair<String, String>> = emptyList()
                override fun byReading(reading: String): String? = null
                override fun close() {
                    closedCount++
                }
            }

            override fun openDictionaryBuffer(): ByteBuffer {
                openCount++
                return ByteBuffer.wrap(externalVersion!!.toByteArray())
            }
        }

        val model = JrpSentenceModel(
            directory = directory,
            openAccent = { EmptyAccentIndex },
            openTokenizer = { TaggedTokenizer("local") },
            generator = { tokenizer, _ ->
                val tag = (tokenizer as TaggedTokenizer).tag
                { text -> "$text[$tag]" }
            },
            externalSource = external,
            openExternalAccent = { rows ->
                object : JrpAccentIndex by EmptyAccentIndex, Closeable by rows {}
            },
            openExternalTokenizer = { buf ->
                val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                TaggedTokenizer("ext-${String(bytes)}")
            },
        )

        assertTrue(model.installed.value)
        assertTrue(model.usingExternalSource.value)
        assertEquals("猫[ext-v1]", model.markup("猫"))
        assertEquals(1, openCount)

        externalVersion = "v2"
        model.refresh()
        assertEquals("猫[ext-v2]", model.markup("猫"))
        assertEquals(2, openCount)
        assertEquals(1, closedCount)

        // External disappears -> without local files, returns plain sentence.
        externalVersion = null
        model.refresh()
        assertFalse(model.installed.value)
        assertFalse(model.usingExternalSource.value)
        assertEquals("猫", model.markup("猫"))
        assertEquals(2, closedCount)

        // Install local files -> falls back to local model.
        val accentStaging = model.stagingFile(SentenceModelPart.Accent).apply { writeText("a") }
        val dictStaging = model.stagingFile(SentenceModelPart.Dictionary).apply { writeText("d") }
        model.install(SentenceModelPart.Accent, accentStaging, "local-a")
        model.install(SentenceModelPart.Dictionary, dictStaging, "local-d")
        assertTrue(model.installed.value)
        assertFalse(model.usingExternalSource.value)
        assertEquals("猫[local]", model.markup("猫"))
    }

    private object EmptyAccentIndex : JrpAccentIndex {
        override fun lookup(lemma: String, readingHira: String): List<Int>? = null
        override fun readingsFor(lemma: String): Map<String, List<Int>> = emptyMap()
        override fun byReading(readingHira: String): List<Int>? = null
    }

    private class TaggedTokenizer(val tag: String) : JrpTokenizer {
        override fun tokenizeC(text: String): List<JrpMorpheme> = emptyList()
    }
}
