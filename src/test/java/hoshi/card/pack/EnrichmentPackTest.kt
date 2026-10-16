package hoshi.card.pack

import hoshi.card.TestHttpServer
import hoshi.card.TestResponse
import hoshi.card.jrp.JrpAccentIndex
import hoshi.card.jrp.JrpSentenceModel
import hoshi.card.jrp.JrpTokenizer
import hoshi.card.jrp.SentenceModelPart
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class EnrichmentPackTest {
    private lateinit var server: TestHttpServer
    private lateinit var directory: File
    private var packBytes = ByteArray(0)
    private var manifestFormat = 2
    private var manifestSha: String? = null
    private val rangeHeaders = mutableListOf<String?>()
    private val requests = mutableListOf<String>()

    /** Sentence-model files the server lists (file name -> content); null for a server without one. */
    private var sentenceFiles: Map<String, ByteArray>? = null

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("enrichment-pack").toFile()
        server = TestHttpServer { request ->
            when (request.path) {
                "/hoshi/pack.json" -> {
                    val sentence = sentenceFiles?.let { files ->
                        val parts = files.entries.joinToString(",") { (name, bytes) ->
                            val part = if (name.endsWith(".dic")) "dictionary" else "accent"
                            """"$part":{"file":"$name","version":"${String(bytes)}","size":${bytes.size},"sha256":"${sha256(bytes)}"}"""
                        }
                        ""","sentence":{"format":1,$parts}"""
                    }.orEmpty()
                    val manifest = """{"format":$manifestFormat,"version":"${String(packBytes)}","file":"hoshi-pack.sqlite",""" +
                        """"size":${packBytes.size},"sha256":"${manifestSha ?: sha256(packBytes)}"$sentence}"""
                    TestResponse(200, manifest.toByteArray())
                }
                "/hoshi/hoshi-pack.sqlite" -> {
                    val range = request.header("Range")
                    rangeHeaders += range
                    val start = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                    TestResponse(if (range != null) 206 else 200, packBytes.copyOfRange(start, packBytes.size))
                }
                else -> {
                    val name = request.path.removePrefix("/hoshi/")
                    requests += name
                    TestResponse(200, sentenceFiles.orEmpty().getValue(name))
                }
            }
        }
    }

    @After
    fun tearDown() {
        server.close()
        directory.deleteRecursively()
    }

    @Test
    fun updateInstallsANewPackAndServesLookupsFromIt() = runBlocking {
        packBytes = "v2".toByteArray()
        val pack = pack()

        assertEquals(PackStatus.Updated, pack.update())

        assertEquals(PackStatus.Updated, pack.status.value)
        assertEquals("v2", pack.info.value?.version)
        assertTrue(File(directory, EnrichmentPackFormat.FILE_NAME).exists())
        assertFalse(File(directory, EnrichmentPackFormat.FILE_NAME + ".part").exists())
    }

    @Test
    fun sameVersionIsUpToDateWithoutDownloading() = runBlocking {
        packBytes = "v2".toByteArray()
        val pack = pack()
        pack.update()
        rangeHeaders.clear()

        pack.update()

        assertEquals(PackStatus.UpToDate, pack.status.value)
        assertTrue(rangeHeaders.isEmpty())
    }

    @Test
    fun interruptedDownloadResumesFromThePartialFile() = runBlocking {
        packBytes = ("v3-" + "x".repeat(4096)).toByteArray()
        File(directory, EnrichmentPackFormat.FILE_NAME + ".part").writeBytes(packBytes.copyOfRange(0, 1000))
        File(directory, EnrichmentPackFormat.FILE_NAME + ".part-version").writeText(String(packBytes))
        val pack = pack()

        pack.update()

        assertEquals(listOf<String?>("bytes=1000-"), rangeHeaders)
        assertEquals(PackStatus.Updated, pack.status.value)
        assertEquals(String(packBytes), pack.info.value?.version)
    }

    @Test
    fun checksumMismatchKeepsTheInstalledPack() = runBlocking {
        packBytes = "v2".toByteArray()
        val pack = pack()
        pack.update()
        packBytes = "v3".toByteArray()
        manifestSha = "0".repeat(64)

        pack.update()

        assertEquals(PackStatus.Failed(PackFailure.Invalid), pack.status.value)
        assertEquals("v2", pack.info.value?.version)
        assertEquals("v2", File(directory, EnrichmentPackFormat.FILE_NAME).readText())
    }

    @Test
    fun missingUrlAsksForOne() = runBlocking {
        val pack = pack(url = "")

        pack.update()

        assertEquals(PackStatus.Failed(PackFailure.UrlMissing), pack.status.value)
    }

    @Test
    fun formatOneManifestIsRefused() = runBlocking {
        packBytes = "v1".toByteArray()
        manifestFormat = 1
        val pack = pack()

        pack.update()

        assertEquals(PackStatus.Failed(PackFailure.Format), pack.status.value)
        assertTrue(rangeHeaders.isEmpty())
    }

    @Test
    fun downloadedFormatOnePackIsNotInstalled() = runBlocking {
        packBytes = "v2".toByteArray()
        val pack = pack(openPack = { file -> FakePackSource(emptyList(), version = file.readText(), format = 1) })

        pack.update()

        assertEquals(PackStatus.Failed(PackFailure.Format), pack.status.value)
        assertFalse(File(directory, EnrichmentPackFormat.FILE_NAME).exists())
    }

    @Test
    fun installedFormatOnePackCountsAsNotInstalled() {
        File(directory, EnrichmentPackFormat.FILE_NAME).writeText("old")
        val opened = mutableListOf<FakePackSource>()
        val pack = pack(openPack = { file ->
            FakePackSource(listOf(Triple("生", "なま", mapOf("definition" to "raw"))), version = file.readText(), format = 1)
                .also { opened += it }
        })

        assertNull(pack.info.value)
        assertNull(pack.lookup("生", "なま"))
        assertEquals(1, opened.size) // rejected once, not reopened per lookup
        assertTrue(opened.single().closed)
    }

    @Test
    fun installFromRecordsTheUrlAndThrowsOnFailure() = runBlocking {
        packBytes = "v2".toByteArray()
        val settings = InMemoryPackSettings()
        val pack = pack(settings = settings)
        val percents = mutableListOf<Int>()

        pack.installFrom("http://127.0.0.1:${server.port}/hoshi/pack.json") { percents += it }

        assertEquals("v2", pack.info.value?.version)
        assertEquals(100, percents.last())
        manifestFormat = 1
        packBytes = "v3".toByteArray()
        try {
            pack.installFrom("http://127.0.0.1:${server.port}/hoshi/pack.json") {}
            fail("expected a failure")
        } catch (error: PackInstallException) {
            assertEquals(PackFailure.Format, error.reason)
        }
    }

    @Test
    fun exampleSentencesComeFromAnyReadingOfTheTerm() {
        File(directory, EnrichmentPackFormat.FILE_NAME).writeText("v1")
        val examples = """<div class="aa-ex-item"><span class="aa-ex-jp"><b class="aa-ex-kw">猫</b>が鳴く。</span></div>"""
        val pack = pack(openPack = { FakePackSource(listOf(Triple("猫", "ねこ", mapOf("example-sentences" to examples)))) })

        assertEquals(listOf(PackExampleSentence("猫が鳴く。", listOf(0 until 1))), pack.exampleSentences("猫"))
        assertTrue(pack.exampleSentences("犬").isEmpty())
    }

    @Test
    fun updateInstallsTheSentenceModelBesideThePack() = runBlocking {
        packBytes = "v2".toByteArray()
        sentenceFiles = sentenceModel(accent = "acc-1", dictionary = "dic-1")
        val pack = pack()
        assertFalse(pack.sentenceModelInstalled.value)

        pack.update()

        assertEquals(PackStatus.Updated, pack.status.value)
        assertTrue(pack.sentenceModelInstalled.value)
        assertEquals("dic-1", File(directory, SentenceModelPart.Dictionary.fileName).readText())
        assertEquals("acc-1", File(directory, SentenceModelPart.Accent.fileName).readText())
        assertFalse(File(directory, SentenceModelPart.Dictionary.fileName + ".part").exists())
    }

    @Test
    fun sentenceModelPartsUpdateOnTheirOwnVersions() = runBlocking {
        packBytes = "v2".toByteArray()
        sentenceFiles = sentenceModel(accent = "acc-1", dictionary = "dic-1")
        val pack = pack()
        pack.update()
        requests.clear()
        rangeHeaders.clear()

        sentenceFiles = sentenceModel(accent = "acc-2", dictionary = "dic-1")
        pack.update()

        assertEquals(PackStatus.Updated, pack.status.value)
        assertEquals(listOf(SentenceModelPart.Accent.fileName), requests)
        assertTrue(rangeHeaders.isEmpty()) // the pack itself was not downloaded again
        assertEquals("acc-2", File(directory, SentenceModelPart.Accent.fileName).readText())

        requests.clear()
        pack.update()
        assertEquals(PackStatus.UpToDate, pack.status.value)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun serverWithoutASentenceModelStillUpdatesThePack() = runBlocking {
        packBytes = "v2".toByteArray()
        val pack = pack()

        pack.update()

        assertEquals(PackStatus.Updated, pack.status.value)
        assertFalse(pack.sentenceModelInstalled.value)
        assertTrue(requests.isEmpty())
    }

    private fun sentenceModel(accent: String, dictionary: String) = mapOf(
        SentenceModelPart.Accent.fileName to accent.toByteArray(),
        SentenceModelPart.Dictionary.fileName to dictionary.toByteArray(),
    )

    private fun pack(
        url: String = "http://127.0.0.1:${server.port}/hoshi/pack.json",
        settings: PackSettings = InMemoryPackSettings(url),
        // A test "pack" is just its version string, so the opened meta can be checked.
        openPack: (File) -> PackSource = { file -> FakePackSource(emptyList(), version = file.readText()) },
    ) = EnrichmentPack(
        directory = directory,
        settings = settings,
        scope = CoroutineScope(Dispatchers.Unconfined),
        ioDispatcher = Dispatchers.Unconfined,
        sentenceModel = testSentenceModel(directory) { it },
        openPack = openPack,
    )

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/** A sentence model over [directory] whose files are opened as text and whose generator is [generate]. */
internal fun testSentenceModel(
    directory: File,
    opened: MutableList<String> = mutableListOf(),
    generate: (String) -> String,
) = JrpSentenceModel(
    directory = directory,
    openAccent = { file ->
        opened += file.readText()
        object : JrpAccentIndex {
            override fun lookup(lemma: String, readingHira: String): List<Int>? = null
            override fun readingsFor(lemma: String): Map<String, List<Int>> = emptyMap()
            override fun byReading(readingHira: String): List<Int>? = null
        }
    },
    openTokenizer = { file ->
        opened += file.readText()
        JrpTokenizer { emptyList() }
    },
    generator = { _, _ -> generate },
)
