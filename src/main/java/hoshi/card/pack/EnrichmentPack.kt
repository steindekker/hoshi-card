package hoshi.card.pack

import android.util.Log
import hoshi.card.CardEnrichment
import hoshi.card.HoshiCardFields
import hoshi.card.jrp.JrpSentenceModel
import hoshi.card.jrp.SentenceModelPart
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface PackStatus {
    data object Idle : PackStatus
    data object Checking : PackStatus
    data class Downloading(val percent: Int, val item: PackDownload = PackDownload.Pack) : PackStatus
    data object UpToDate : PackStatus
    data object Updated : PackStatus
    data class Failed(val reason: PackFailure) : PackStatus
}

/** Why an update failed; hosts turn it into their own message. */
enum class PackFailure {
    /** No `pack.json` URL is configured. */
    UrlMissing,

    /** The server could not be reached or answered with an error. */
    Unreachable,

    /** `pack.json` or the pack is in a format this library does not read. */
    Format,

    /** A download did not match its manifest's size or SHA-256, or the pack would not open. */
    Invalid,
}

/** What an update is downloading: the pack, or a part of the sentence model. */
enum class PackDownload { Pack, Accent, Dictionary }

data class PackInfo(
    val version: String,
    val builtAt: String,
    val entries: Int,
)

/** Thrown by [EnrichmentPack.installFrom] when the install did not finish. */
class PackInstallException(val reason: PackFailure) : Exception("Enrichment pack install failed: $reason")

/** Where the pack's `pack.json` lives; the host persists it (DataStore, preferences, ...). */
interface PackSettings {
    val manifestUrl: Flow<String>
    suspend fun setManifestUrl(url: String)
}

/** [PackSettings] kept in memory, for hosts that always install from a known URL. */
class InMemoryPackSettings(url: String = "") : PackSettings {
    private val url = MutableStateFlow(url)
    override val manifestUrl: Flow<String> = this.url
    override suspend fun setManifestUrl(url: String) {
        this.url.value = url
    }
}

/**
 * Optional external read-only pack source (for example opened in place from Hoshi Reader's shared
 * ContentProvider via `ParcelFileDescriptor` without copying).
 */
interface ExternalPackSource {
    /** Non-null version fingerprint when an external pack is available; null otherwise. */
    fun availableVersion(): String?

    /** Opens the external pack read-only; caller closes on replacement or failure. */
    fun open(): PackSource?
}

/**
 * Owns the downloaded enrichment pack in [directory]: answers lookups while mining and replaces the
 * file when the server's `pack.json` names a new version. The manifest's sentence model (for
 * `{sentence-pitch}`) is installed into [sentenceModel] the same way, each file on its own version.
 * Downloads resume after an interruption and are checked against the manifest's size and SHA-256
 * before they replace the installed file. Only format-2 packs are read.
 *
 * When [externalSource] reports an available pack, it is opened in place without copying; if it
 * disappears or fails to open, lookups fall back to any locally downloaded pack in [directory].
 *
 * Use one instance per [directory] in the whole app. [openConnection] lets the host add headers,
 * such as the setup server's token ([hoshi.card.setup.SetupServerConnections]).
 */
class EnrichmentPack(
    private val directory: File,
    private val settings: PackSettings,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val sentenceModel: JrpSentenceModel = JrpSentenceModel.inDirectory(directory),
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val openPack: (File) -> PackSource = ::SqlitePackSource,
    private val externalSource: ExternalPackSource? = null,
) {
    private val packFile = File(directory, EnrichmentPackFormat.FILE_NAME)
    private val partFile = File(directory, EnrichmentPackFormat.FILE_NAME + ".part")
    private val partVersionFile = File(directory, EnrichmentPackFormat.FILE_NAME + ".part-version")
    private val sourceLock = Any()
    private var source: PackSource? = null
    private var activeExternalVersion: String? = null

    /** Set when the installed file is not a readable format-2 pack, so it is not reopened on every lookup. */
    private var rejected = false
    private val updateMutex = Mutex()

    private val _status = MutableStateFlow<PackStatus>(PackStatus.Idle)
    val status: StateFlow<PackStatus> = _status.asStateFlow()

    private val _info = MutableStateFlow<PackInfo?>(null)

    /** The installed pack, or null when none (or an unreadable one) is installed. */
    val info: StateFlow<PackInfo?> = _info.asStateFlow()

    private val _usingExternalSource = MutableStateFlow(false)

    /** Whether the pack is currently served from [externalSource] instead of a local file. */
    val usingExternalSource: StateFlow<Boolean> = _usingExternalSource.asStateFlow()

    /** Whether the sentence model is installed, so `{sentence-pitch}` gets JRP markup. */
    val sentenceModelInstalled: StateFlow<Boolean> = sentenceModel.installed

    init {
        scope.launch(ioDispatcher) { refreshInfo() }
    }

    /** Re-checks [externalSource] and local files, reopening if the external version changed. Blocking. */
    fun refresh() {
        sentenceModel.refresh()
        refreshInfo()
    }

    /** The pack's values for [term] read as [reading]; null without an installed pack. Blocking. */
    fun lookup(term: String, reading: String): CardEnrichment? {
        if (term.isBlank()) return null
        return synchronized(sourceLock) {
            runCatching { currentSource()?.lookup(term, reading) }
                .onFailure { logWarning("Enrichment pack lookup failed", it) }
                .getOrNull()
        }
    }

    /** One pack value for [term] ([HoshiCardFields] name); reading-independent keys also match an empty [reading]. */
    fun value(term: String, reading: String, key: String): String? = lookup(term, reading)?.value(key)

    /** The pack's `{example-sentences}` for [term] as plain sentences, best first. Blocking. */
    fun exampleSentences(term: String): List<PackExampleSentence> =
        value(term, reading = "", key = HoshiCardFields.ExampleSentences)?.let(::parsePackExamples).orEmpty()

    /** Starts an update in [scope], so leaving a screen does not cancel it. */
    fun startUpdate() {
        if (updateMutex.isLocked) return
        scope.launch(ioDispatcher) { update() }
    }

    /**
     * First-run install: points the updater at [manifestUrl] and installs it, reporting the download
     * percent. Throws [PackInstallException] when the install fails.
     */
    suspend fun installFrom(manifestUrl: String, onPercent: (Int) -> Unit) {
        settings.setManifestUrl(manifestUrl)
        val result = update(onPercent)
        if (result is PackStatus.Failed) throw PackInstallException(result.reason)
    }

    /**
     * Checks the configured `pack.json` and installs what changed; returns the final status.
     * [onPercent] gets each download's progress as it happens.
     */
    suspend fun update(onPercent: (Int) -> Unit = {}): PackStatus = updateMutex.withLock {
        withContext(ioDispatcher) {
            _status.value = PackStatus.Checking
            val result = runCatching { checkAndInstall(onPercent) }.getOrElse { error ->
                logWarning("Enrichment pack update failed", error)
                PackStatus.Failed(PackFailure.Unreachable)
            }
            if (result is PackStatus.Failed && result.reason != PackFailure.Unreachable) {
                logWarning("Enrichment pack update failed: ${result.reason}", null)
            }
            _status.value = result
            result
        }
    }

    private suspend fun checkAndInstall(onPercent: (Int) -> Unit): PackStatus {
        val manifestUrl = settings.manifestUrl.first().trim()
        if (manifestUrl.isBlank()) return PackStatus.Failed(PackFailure.UrlMissing)
        val manifestBase = URL(manifestUrl)
        val manifest = runCatching { PackManifest.parse(readText(manifestBase)) }
            .getOrElse { error ->
                if (error is IllegalArgumentException) return PackStatus.Failed(PackFailure.Format) else throw error
            }
        if (manifest.format != EnrichmentPackFormat.VERSION) return PackStatus.Failed(PackFailure.Format)
        var updated = false
        if (_info.value?.version != manifest.version) {
            installPack(manifestBase, manifest, onPercent)?.let { return it }
            updated = true
        }
        for ((part, entry) in manifest.sentence?.parts().orEmpty()) {
            if (sentenceModel.installedVersion(part) == entry.version) continue
            installSentenceModelPart(manifestBase, part, entry, onPercent)?.let { return it }
            updated = true
        }
        return if (updated) PackStatus.Updated else PackStatus.UpToDate
    }

    /** Downloads and installs the pack; a failure status, or null once installed. */
    private fun installPack(manifestBase: URL, manifest: PackManifest, onPercent: (Int) -> Unit): PackStatus? {
        download(URL(manifestBase, manifest.file), manifest.version, manifest.size, partFile, partVersionFile, PackDownload.Pack, onPercent)
        if (partFile.length() != manifest.size || sha256(partFile) != manifest.sha256.lowercase()) {
            partFile.delete()
            return PackStatus.Failed(PackFailure.Invalid)
        }
        val format = runCatching {
            openPack(partFile).use { if (it.meta.version == manifest.version) it.meta.format else null }
        }
            .onFailure { logWarning("Downloaded enrichment pack does not open", it) }
            .getOrNull()
        if (format != EnrichmentPackFormat.VERSION) {
            partFile.delete()
            return PackStatus.Failed(if (format == null) PackFailure.Invalid else PackFailure.Format)
        }
        synchronized(sourceLock) {
            source?.close()
            source = null
            activeExternalVersion = null
            rejected = false
            check(partFile.renameTo(packFile)) { "Unable to install the enrichment pack." }
        }
        partVersionFile.delete()
        refreshInfo()
        return null
    }

    /** Downloads and installs one sentence-model file; a failure status, or null once installed. */
    private fun installSentenceModelPart(
        manifestBase: URL,
        part: SentenceModelPart,
        entry: PackFileManifest,
        onPercent: (Int) -> Unit,
    ): PackStatus? {
        val partFile = sentenceModel.stagingFile(part)
        val partVersionFile = File(directory, part.fileName + ".part-version")
        val item = when (part) {
            SentenceModelPart.Accent -> PackDownload.Accent
            SentenceModelPart.Dictionary -> PackDownload.Dictionary
        }
        download(URL(manifestBase, entry.file), entry.version, entry.size, partFile, partVersionFile, item, onPercent)
        if (partFile.length() != entry.size || sha256(partFile) != entry.sha256.lowercase()) {
            partFile.delete()
            return PackStatus.Failed(PackFailure.Invalid)
        }
        sentenceModel.install(part, partFile, entry.version)
        partVersionFile.delete()
        return null
    }

    private fun download(
        url: URL,
        version: String,
        size: Long,
        partFile: File,
        partVersionFile: File,
        item: PackDownload,
        onPercent: (Int) -> Unit,
    ) {
        directory.mkdirs()
        if (partVersionFile.takeIf { it.exists() }?.readText() != version) {
            partFile.delete()
            partVersionFile.writeText(version)
        }
        val existing = partFile.length()
        if (existing >= size) return
        val connection = openConnection(url).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            val append = when (connection.responseCode) {
                HttpURLConnection.HTTP_PARTIAL -> true
                HttpURLConnection.HTTP_OK -> false
                else -> error("HTTP ${connection.responseCode} for $url")
            }
            var written = if (append) existing else 0L
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use { input ->
                FileOutputStream(partFile, append).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        val progress = PackStatus.Downloading((written * 100 / size.coerceAtLeast(1)).toInt(), item)
                        if (_status.value != progress) {
                            _status.value = progress
                            onPercent(progress.percent)
                        }
                    }
                    output.fd.sync()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun readText(url: URL): String {
        val connection = openConnection(url).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "HTTP ${connection.responseCode} for $url" }
            return connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
    }

    private fun refreshInfo() {
        _info.value = synchronized(sourceLock) {
            runCatching {
                currentSource()?.meta?.let { meta -> PackInfo(meta.version, meta.builtAt, meta.entries) }
            }
                .onFailure { logWarning("Unable to open the enrichment pack", it) }
                .getOrNull()
        }
    }

    /** Callers hold [sourceLock]. A pack in another format counts as not installed. */
    private fun currentSource(): PackSource? {
        val extVersion = externalVersion()
        source?.let { existing ->
            if (activeExternalVersion == extVersion) return existing
            runCatching { existing.close() }
            source = null
            activeExternalVersion = null
        }
        if (extVersion != null) {
            val opened = runCatching { externalSource?.open() }
                .onFailure { logWarning("Unable to open external enrichment pack", it) }
                .getOrNull()
            if (opened != null) {
                if (opened.meta.format == EnrichmentPackFormat.VERSION) {
                    activeExternalVersion = extVersion
                    _usingExternalSource.value = true
                    return opened.also { source = it }
                }
                logWarning(
                    "External enrichment pack has format ${opened.meta.format}, expected ${EnrichmentPackFormat.VERSION}",
                    null,
                )
                runCatching { opened.close() }
            }
        }
        _usingExternalSource.value = false
        if (rejected || !packFile.exists()) return null
        val opened = openPack(packFile)
        if (opened.meta.format != EnrichmentPackFormat.VERSION) {
            logWarning("Installed enrichment pack has format ${opened.meta.format}, expected ${EnrichmentPackFormat.VERSION}", null)
            opened.close()
            rejected = true
            return null
        }
        activeExternalVersion = null
        return opened.also { source = it }
    }

    private fun externalVersion(): String? = runCatching { externalSource?.availableVersion()?.takeIf { it.isNotBlank() } }
        .onFailure { logWarning("Unable to query external enrichment pack", it) }
        .getOrNull()

    private fun logWarning(message: String, error: Throwable?) {
        runCatching { Log.w(TAG, message, error) }
    }

    private companion object {
        const val TAG = "EnrichmentPack"
    }
}

internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
