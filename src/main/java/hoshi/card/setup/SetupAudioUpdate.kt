package hoshi.card.setup

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Identity of an already-installed offline audio database (`android.db`). */
data class InstalledAudioIdentity(
    val version: String? = null,
    val sha256: String? = null,
    val sizeBytes: Long? = null,
)

/** Result of comparing the installed offline audio database against `setup.json`. */
sealed interface SetupAudioUpdateStatus {
    /** The setup catalog does not include an offline audio database. */
    data object NotInCatalog : SetupAudioUpdateStatus

    /** No offline audio database is currently installed; [asset] can be downloaded. */
    data class NotInstalled(val asset: SetupAsset) : SetupAudioUpdateStatus

    /** The installed database already matches [asset]. */
    data class UpToDate(val asset: SetupAsset) : SetupAudioUpdateStatus

    /**
     * A newer or different database is available in the catalog.
     * [installedVersionUnknown] is true when the installed copy has no recorded version or SHA-256
     * (for example, installed before version tracking existed or imported manually).
     */
    data class UpdateAvailable(
        val asset: SetupAsset,
        val installedVersionUnknown: Boolean = false,
    ) : SetupAudioUpdateStatus
}

/**
 * Compares [installed] (null when no database is installed) against [catalogAsset] from `setup.json`.
 *
 * Precedence:
 * 1. Recorded `sha256` (case-insensitive)
 * 2. Recorded `version` (matched against `installVersion` or `version`)
 * 3. Fallback for pre-tracking installs: exact `sizeBytes` match means up-to-date; otherwise
 *    an update is offered with `installedVersionUnknown = true`.
 */
fun checkSetupAudioUpdate(
    installed: InstalledAudioIdentity?,
    catalogAsset: SetupAsset?,
): SetupAudioUpdateStatus {
    if (catalogAsset == null) return SetupAudioUpdateStatus.NotInCatalog
    if (installed == null) return SetupAudioUpdateStatus.NotInstalled(catalogAsset)

    val installedSha = installed.sha256?.trim().orEmpty()
    if (installedSha.isNotEmpty()) {
        return if (installedSha.equals(catalogAsset.sha256, ignoreCase = true)) {
            SetupAudioUpdateStatus.UpToDate(catalogAsset)
        } else {
            SetupAudioUpdateStatus.UpdateAvailable(catalogAsset, installedVersionUnknown = false)
        }
    }

    val installedVersion = installed.version?.trim().orEmpty()
    if (installedVersion.isNotEmpty()) {
        val matches = installedVersion == catalogAsset.installVersion ||
            (catalogAsset.version.isNotBlank() && installedVersion == catalogAsset.version)
        return if (matches) {
            SetupAudioUpdateStatus.UpToDate(catalogAsset)
        } else {
            SetupAudioUpdateStatus.UpdateAvailable(catalogAsset, installedVersionUnknown = false)
        }
    }

    return if (installed.sizeBytes != null && installed.sizeBytes == catalogAsset.size) {
        SetupAudioUpdateStatus.UpToDate(catalogAsset)
    } else {
        SetupAudioUpdateStatus.UpdateAvailable(catalogAsset, installedVersionUnknown = true)
    }
}

/**
 * Downloads [asset] from [catalogUrl] into [stagingFile] with resume and SHA-256 verification
 * ([downloadVerified]), leaving any existing installed database untouched on failure.
 */
fun downloadSetupAudioToStaging(
    catalogUrl: String,
    asset: SetupAsset,
    stagingFile: File,
    openConnection: (URL) -> HttpURLConnection,
    onProgress: (Int) -> Unit,
): File {
    val url = URL(URL(catalogUrl), asset.file)
    downloadVerified(
        url = url,
        dest = stagingFile,
        version = asset.installVersion,
        size = asset.size,
        expectedSha = asset.sha256,
        openConnection = openConnection,
        onProgress = onProgress,
    )
    return stagingFile
}

/**
 * Atomically replaces [targetFile] with [stagingFile] and removes any sidecar `.version` file
 * next to [stagingFile].
 */
fun replaceFileAtomically(stagingFile: File, targetFile: File) {
    targetFile.parentFile?.mkdirs()
    try {
        Files.move(
            stagingFile.toPath(),
            targetFile.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(
            stagingFile.toPath(),
            targetFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
        )
    }
    File(stagingFile.parentFile, "${stagingFile.name}.version").delete()
}
