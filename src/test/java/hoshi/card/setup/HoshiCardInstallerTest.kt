package hoshi.card.setup

import hoshi.card.TestHttpServer
import hoshi.card.TestResponse
import hoshi.card.jrp.SentenceModelPart
import hoshi.card.pack.EnrichmentPack
import hoshi.card.pack.FakePackSource
import hoshi.card.pack.InMemoryPackSettings
import hoshi.card.pack.testSentenceModel
import java.io.File
import java.net.HttpURLConnection
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class HoshiCardInstallerTest {
    private lateinit var server: TestHttpServer
    private lateinit var directory: File
    private val requests = mutableListOf<String>()
    private var packFormat = 2
    private var corrupt: String? = null
    private val accent = "accent".toByteArray()
    private val dictionary = "sudachi".toByteArray()
    private val packBytes = "pack-v1".toByteArray()

    private val catalog get() = """
        {"format":1,"sentence":{"format":1,"accent":${asset("jrp-accent.sqlite", accent, version = "acc-1")},
        "dictionary":${asset("sudachi-system.dic", dictionary, version = "dic-1")}},"pack":"pack/pack.json"}
    """.trimIndent()

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("hoshi-card-install").toFile()
        server = TestHttpServer { request ->
            val path = request.path.removePrefix("/")
            requests += path
            val body = when (path) {
                "setup.json" -> catalog.toByteArray()
                "pack/pack.json" -> (
                    """{"format":$packFormat,"version":"${String(packBytes)}","file":"hoshi-pack.sqlite",""" +
                        """"size":${packBytes.size},"sha256":"${sha256(packBytes)}"}"""
                    ).toByteArray()
                "pack/hoshi-pack.sqlite" -> packBytes
                "jrp-accent.sqlite" -> accent
                "sudachi-system.dic" -> dictionary
                else -> ByteArray(0)
            }.let { if (path == corrupt) ByteArray(it.size) { 1 } else it }
            TestResponse(200, body)
        }
    }

    @After
    fun tearDown() {
        server.close()
        directory.deleteRecursively()
    }

    @Test
    fun installsTheSentenceModelThenThePack() = runBlocking {
        val (installer, pack) = installer()
        val steps = mutableListOf<HoshiCardInstallStep>()

        installer.install(catalogUrl, client().manifest()) { step, _ -> if (steps.lastOrNull() != step) steps += step }

        assertEquals(HoshiCardInstallStep.entries, steps)
        assertTrue(pack.sentenceModelInstalled.value)
        assertEquals("acc-1", pack.sentenceModel.installedVersion(SentenceModelPart.Accent))
        assertEquals("sudachi", pack.sentenceModel.file(SentenceModelPart.Dictionary).readText())
        assertEquals("pack-v1", pack.info.value?.version)
        assertFalse(File(directory, "sudachi-system.dic.part.version").exists())
        assertEquals(packBytes.size.toLong(), client().packSize(client().manifest()))
    }

    @Test
    fun rerunSkipsWhatIsAlreadyInstalled() = runBlocking {
        val (installer, _) = installer()
        val manifest = client().manifest()
        installer.install(catalogUrl, manifest) { _, _ -> }
        requests.clear()

        installer.install(catalogUrl, manifest) { _, _ -> }

        assertEquals(listOf("pack/pack.json"), requests)
    }

    @Test
    fun packFailuresBecomeSetupFailures() = runBlocking {
        packFormat = 1
        val (installer, _) = installer()
        try {
            installer.install(catalogUrl, client().manifest()) { _, _ -> }
            fail("expected a failure")
        } catch (error: SetupFailure) {
            assertEquals(SetupFailure.Reason.Format, error.reason)
        }
    }

    @Test
    fun damagedSentenceModelIsReported() = runBlocking {
        corrupt = "sudachi-system.dic"
        val (installer, pack) = installer()
        try {
            installer.install(catalogUrl, client().manifest()) { _, _ -> }
            fail("expected a failure")
        } catch (error: SetupFailure) {
            assertEquals(SetupFailure.Reason.Damaged, error.reason)
        }
        assertFalse(pack.sentenceModelInstalled.value)
    }

    private val catalogUrl get() = "http://127.0.0.1:${server.port}/setup.json"

    private fun client() = SetupCatalogClient(catalogUrl) { it.openConnection() as HttpURLConnection }

    private fun installer(): Pair<HoshiCardInstaller, EnrichmentPack> {
        val pack = EnrichmentPack(
            directory = directory,
            settings = InMemoryPackSettings(),
            scope = CoroutineScope(Dispatchers.Unconfined),
            ioDispatcher = Dispatchers.Unconfined,
            sentenceModel = testSentenceModel(directory) { it },
            openPack = { file -> FakePackSource(emptyList(), version = file.readText()) },
        )
        return HoshiCardInstaller(pack.sentenceModel, pack) { it.openConnection() as HttpURLConnection } to pack
    }
}
