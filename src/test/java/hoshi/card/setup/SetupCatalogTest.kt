package hoshi.card.setup

import hoshi.card.TestHttpServer
import hoshi.card.TestResponse
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SetupCatalogTest {
    @Test
    fun extraJsonKeyAndMissingAudioParse() {
        val raw = """
            {"format":1,"ignored":true,"dictionaries":[${asset("sankoku8.zip", "sankoku".toByteArray(), "sankoku8")}],
            "sentence":{"format":1,"accent":${asset("jrp-accent.sqlite", "accent".toByteArray(), version = "acc")},
            "dictionary":${asset("sudachi-system.dic", "dictionary".toByteArray(), version = "dic")}},
            "pack":"pack.json","audioServer":{"name":"Box","url":"https://audio.example/?term={term}"}}
        """.trimIndent()

        val manifest = parseSetupManifest(raw)

        assertNull(manifest.audio)
        assertEquals("sankoku8", manifest.dictionaries.single().id)
        assertEquals("acc", manifest.sentence.accent.version)
        assertEquals("pack.json", manifest.pack)
        assertEquals(SetupAudioServer("Box", "https://audio.example/?term={term}"), manifest.audioServer)
        assertTrue(manifest.extensionRepos.isEmpty)
        assertEquals(7L + 6L + 10L, manifest.downloadSize)
    }

    @Test
    fun extensionReposParseAndValidate() {
        val raw = """
            {"format":1,"dictionaries":[],
            "sentence":{"format":1,"accent":${asset("jrp-accent.sqlite", "accent".toByteArray(), version = "acc")},
            "dictionary":${asset("sudachi-system.dic", "dictionary".toByteArray(), version = "dic")}},
            "extensionRepos":{
              "manga":[{"name":"Keiyoushi","url":"https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb"}],
              "anime":[{"name":"Yuzono","url":"https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json"}],
              "novel":[{"url":"https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json"}]
            }}
        """.trimIndent()

        val manifest = parseSetupManifest(raw)

        assertFalse(manifest.extensionRepos.isEmpty)
        assertEquals(3, manifest.extensionRepos.totalCount)
        assertEquals(
            listOf(SetupExtensionRepo("https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb", "Keiyoushi")),
            manifest.extensionRepos.manga,
        )
        assertEquals(
            listOf(SetupExtensionRepo("https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json", "Yuzono")),
            manifest.extensionRepos.anime,
        )
        assertEquals(
            listOf(SetupExtensionRepo("https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json", "")),
            manifest.extensionRepos.novel,
        )
    }

    @Test
    fun unusableCatalogsAreFormatFailures() {
        val sentence = """"sentence":{"format":1,"accent":${asset("a", "a".toByteArray())},"dictionary":${asset("d", "d".toByteArray())}}"""
        listOf(
            "not json",
            """{"format":2,$sentence}""",
            """{"format":1}""",
            """{"format":1,"dictionaries":[{"file":"x.zip"}],$sentence}""",
            """{"format":1,"dictionaries":[{"file":"","size":1,"sha256":"x"}],$sentence}""",
            """{"format":1,"dictionaries":[],$sentence,"extensionRepos":{"manga":[{"name":"Bad","url":""}]}}""",
            """{"format":1,"dictionaries":[],$sentence,"extensionRepos":{"anime":[{"name":"MissingUrl"}]}}""",
        ).forEach { raw ->
            try {
                parseSetupManifest(raw)
                fail("accepted $raw")
            } catch (error: SetupFailure) {
                assertEquals(raw, SetupFailure.Reason.Format, error.reason)
            }
        }
    }

    @Test
    fun datedReleaseCountsAsInstalled() {
        val jmdict = SetupAsset(file = "jmdict.zip", size = 1, sha256 = "x", title = "JMdict")
        assertTrue(jmdict.isInstalled(setOf("JMdict [2026-10-15]")))
        assertTrue(jmdict.isInstalled(setOf("JMdict")))
        assertFalse(jmdict.isInstalled(setOf("JMdict Extra")))
        assertFalse(jmdict.copy(title = "").isInstalled(setOf("")))
    }

    @Test
    fun rangeResumeRequestsTheRemainderAndChecksTheHash() {
        val full = ByteArray(32) { (it + 1).toByte() }
        val dir = Files.createTempDirectory("setup-range").toFile()
        val dest = File(dir, "blob.bin")
        dest.writeBytes(full.copyOf(10))
        File(dir, "blob.bin.version").writeText("v1")
        val ranges = mutableListOf<String?>()
        val server = TestHttpServer { request ->
            ranges += request.header("Range")
            TestResponse(206, full.copyOfRange(10, full.size), mapOf("Content-Range" to "bytes 10-${full.size - 1}/${full.size}"))
        }
        try {
            downloadVerified(
                url = URL("http://127.0.0.1:${server.port}/blob.bin"),
                dest = dest,
                version = "v1",
                size = full.size.toLong(),
                expectedSha = sha256(full),
                openConnection = { it.openConnection() as HttpURLConnection },
            ) {}
            assertEquals(listOf("bytes=10-"), ranges)
            assertArrayEquals(full, dest.readBytes())
        } finally {
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun damagedDownloadIsDeleted() {
        val dir = Files.createTempDirectory("setup-damaged").toFile()
        val server = TestHttpServer { TestResponse(200, byteArrayOf(1, 2, 3, 4)) }
        val dest = File(dir, "blob.bin")
        try {
            downloadVerified(
                URL("http://127.0.0.1:${server.port}/blob.bin"), dest, "v1", 4, "0".repeat(64),
                { it.openConnection() as HttpURLConnection },
            ) {}
            fail("expected a failure")
        } catch (error: SetupFailure) {
            assertEquals(SetupFailure.Reason.Damaged, error.reason)
            assertFalse(dest.exists())
        } finally {
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun setupTokenOnlyGoesToTheCatalogHost() {
        val connections = SetupServerConnections(catalogUrl = "https://setup.example/setup.json", token = "secret")
        val setup = connections.open(URL("https://setup.example/pack.json"))
        val other = connections.open(URL("https://audio.example/?term=x"))
        assertEquals("secret", setup.getRequestProperty(SetupTokenHeader))
        assertNull(other.getRequestProperty(SetupTokenHeader))
        assertNull(SetupServerConnections("https://setup.example/", token = "").open(URL("https://setup.example/a")).getRequestProperty(SetupTokenHeader))
    }
}

internal fun asset(file: String, bytes: ByteArray, id: String = "", version: String = "", title: String = ""): String {
    val idPart = if (id.isEmpty()) "" else """"id":"$id","""
    val versionPart = if (version.isEmpty()) "" else """"version":"$version","""
    val titlePart = if (title.isEmpty()) "" else """"title":"$title","""
    return """{$idPart$versionPart$titlePart"file":"$file","size":${bytes.size},"sha256":"${sha256(bytes)}"}"""
}

internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
