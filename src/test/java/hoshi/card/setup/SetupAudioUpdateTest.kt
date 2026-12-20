package hoshi.card.setup

import hoshi.card.TestHttpServer
import hoshi.card.TestResponse
import hoshi.card.pack.sha256
import java.io.File
import java.net.HttpURLConnection
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupAudioUpdateTest {
    private val catalogAsset = SetupAsset(
        file = "android.db",
        size = 1024L,
        sha256 = "abcdef0123456789",
        version = "2026-12-20",
    )

    @Test
    fun notInCatalogWhenManifestHasNoAudio() {
        assertEquals(
            SetupAudioUpdateStatus.NotInCatalog,
            checkSetupAudioUpdate(InstalledAudioIdentity(version = "2026-12-20"), null),
        )
    }

    @Test
    fun notInstalledWhenNoLocalDatabase() {
        assertEquals(
            SetupAudioUpdateStatus.NotInstalled(catalogAsset),
            checkSetupAudioUpdate(null, catalogAsset),
        )
    }

    @Test
    fun matchingSha256IsUpToDateCaseInsensitively() {
        val installed = InstalledAudioIdentity(
            version = "old-label",
            sha256 = "ABCDEF0123456789",
            sizeBytes = 999L,
        )
        assertEquals(
            SetupAudioUpdateStatus.UpToDate(catalogAsset),
            checkSetupAudioUpdate(installed, catalogAsset),
        )
    }

    @Test
    fun differingSha256ReportsUpdateAvailable() {
        val installed = InstalledAudioIdentity(
            version = "2026-12-20",
            sha256 = "0000000000000000",
            sizeBytes = 1024L,
        )
        assertEquals(
            SetupAudioUpdateStatus.UpdateAvailable(catalogAsset, installedVersionUnknown = false),
            checkSetupAudioUpdate(installed, catalogAsset),
        )
    }

    @Test
    fun matchingVersionWithoutSha256IsUpToDate() {
        val installed = InstalledAudioIdentity(version = "2026-12-20")
        assertEquals(
            SetupAudioUpdateStatus.UpToDate(catalogAsset),
            checkSetupAudioUpdate(installed, catalogAsset),
        )
    }

    @Test
    fun differingVersionWithoutSha256ReportsUpdateAvailable() {
        val installed = InstalledAudioIdentity(version = "2026-01-01")
        assertEquals(
            SetupAudioUpdateStatus.UpdateAvailable(catalogAsset, installedVersionUnknown = false),
            checkSetupAudioUpdate(installed, catalogAsset),
        )
    }

    @Test
    fun legacyInstallWithDifferentSizeOffersUpdateAsUnknownVersion() {
        val installed = InstalledAudioIdentity(version = null, sha256 = null, sizeBytes = 2048L)
        assertEquals(
            SetupAudioUpdateStatus.UpdateAvailable(catalogAsset, installedVersionUnknown = true),
            checkSetupAudioUpdate(installed, catalogAsset),
        )
    }

    @Test
    fun legacyInstallWithUnknownSizeOffersUpdateAsUnknownVersion() {
        val installed = InstalledAudioIdentity(version = null, sha256 = null, sizeBytes = null)
        assertEquals(
            SetupAudioUpdateStatus.UpdateAvailable(catalogAsset, installedVersionUnknown = true),
            checkSetupAudioUpdate(installed, catalogAsset),
        )
    }

    @Test
    fun legacyInstallWithExactSizeMatchIsUpToDate() {
        val installed = InstalledAudioIdentity(version = null, sha256 = null, sizeBytes = 1024L)
        assertEquals(
            SetupAudioUpdateStatus.UpToDate(catalogAsset),
            checkSetupAudioUpdate(installed, catalogAsset),
        )
    }

    @Test
    fun stagingDownloadAndAtomicReplacePreservesExistingOnFailureAndSwapsOnSuccess() {
        val dir = Files.createTempDirectory("setup-audio-update").toFile()
        val existingBytes = "old-android-db".toByteArray()
        val newBytes = "new-trimmed-android-db-content".toByteArray()
        val target = File(dir, "android.db").apply { writeBytes(existingBytes) }
        val staging = File(dir, "android.db.download")
        val asset = SetupAsset(
            file = "android.db",
            size = newBytes.size.toLong(),
            sha256 = sha256(File(dir, "ref").apply { writeBytes(newBytes) }),
            version = "v2",
        )
        try {
            // Damaged download leaves existing target untouched.
            val badServer = TestHttpServer { req ->
                if (req.path == "/android.db") TestResponse(200, ByteArray(newBytes.size) { 7 })
                else TestResponse(404, ByteArray(0))
            }
            badServer.use {
                val error = runCatching {
                    downloadSetupAudioToStaging(
                        catalogUrl = "${badServer.baseUrl}/setup.json",
                        asset = asset,
                        stagingFile = staging,
                        openConnection = { it.openConnection() as HttpURLConnection },
                        onProgress = {},
                    )
                }.exceptionOrNull()
                assertTrue(error is SetupFailure)
                assertEquals(SetupFailure.Reason.Damaged, (error as SetupFailure).reason)
                assertArrayEquals(existingBytes, target.readBytes())
                assertFalse(staging.exists())
            }

            // Valid download swaps atomically and cleans up .version sidecar.
            val goodServer = TestHttpServer { req ->
                if (req.path == "/android.db") TestResponse(200, newBytes)
                else TestResponse(404, ByteArray(0))
            }
            val percents = mutableListOf<Int>()
            goodServer.use {
                downloadSetupAudioToStaging(
                    catalogUrl = "${goodServer.baseUrl}/setup.json",
                    asset = asset,
                    stagingFile = staging,
                    openConnection = { it.openConnection() as HttpURLConnection },
                    onProgress = { percents += it },
                )
                replaceFileAtomically(staging, target)
            }
            assertArrayEquals(newBytes, target.readBytes())
            assertFalse(staging.exists())
            assertFalse(File(dir, "android.db.download.version").exists())
            assertTrue(percents.contains(100))
        } finally {
            dir.deleteRecursively()
        }
    }
}
