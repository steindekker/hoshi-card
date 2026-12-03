package hoshi.card.jrp

import android.util.Log
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The two downloaded files of the sentence model, as named in the data directory. */
enum class SentenceModelPart(val fileName: String) {
    Accent("jrp-accent.sqlite"),
    Dictionary("sudachi-system.dic"),
}

/**
 * Optional external read-only sentence model source (for example opened in place from Hoshi
 * Reader's shared ContentProvider via `ParcelFileDescriptor` without copying).
 */
interface ExternalSentenceModelSource {
    /** Non-null version fingerprint when both accent and dictionary are available externally. */
    fun availableVersion(): String?

    /** Opens the accent table rows; caller closes on replacement or failure. */
    fun openAccentRows(): JrpAccentRows?

    /** Opens the Sudachi system dictionary as a read-only little-endian ByteBuffer (e.g. mmap). */
    fun openDictionaryBuffer(): ByteBuffer?
}

/**
 * Owns the installed sentence model and writes `{sentence-pitch}`: the mining sentence with JRP
 * furigana and pitch markup, a port of anki-enrich's nightly sentence pass. Sudachi and the accent
 * tables open lazily on first use and stay open; Sudachi memory-maps the dictionary. When an
 * [externalSource] is available, it is opened in place without copying; otherwise local files in
 * [directory] are used. Without a model, or when generation fails, the plain sentence is used.
 *
 * Use one instance per [directory] in the whole app.
 */
class JrpSentenceModel internal constructor(
    private val directory: File,
    private val openAccent: (File) -> JrpAccentIndex,
    private val openTokenizer: (File) -> JrpTokenizer,
    private val generator: (JrpTokenizer, JrpAccentIndex) -> (String) -> String,
    private val externalSource: ExternalSentenceModelSource? = null,
    private val openExternalAccent: (JrpAccentRows) -> JrpAccentIndex = ::SqliteJrpAccentIndex,
    private val openExternalTokenizer: (ByteBuffer) -> JrpTokenizer = SudachiJrpTokenizer::open,
) {
    private val lock = Any()
    private var generate: ((String) -> String)? = null
    private var handles: List<Any> = emptyList()
    private var activeExternalVersion: String? = null

    private val _usingExternalSource = MutableStateFlow(externalVersion() != null)

    /** Whether the model is currently provided by [externalSource] instead of local files. */
    val usingExternalSource: StateFlow<Boolean> = _usingExternalSource.asStateFlow()

    private val _installed = MutableStateFlow(isInstalled())

    /** Whether both files are available (externally or locally), so `{sentence-pitch}` is worth offering. */
    val installed: StateFlow<Boolean> = _installed.asStateFlow()

    fun file(part: SentenceModelPart) = File(directory, part.fileName)

    /** Where a download of [part] is staged before [install]. */
    fun stagingFile(part: SentenceModelPart) = File(directory, part.fileName + ".part")

    fun installedVersion(part: SentenceModelPart): String? =
        versionFile(part).takeIf { it.exists() && file(part).exists() }?.readText()?.trim()

    /** Re-checks [externalSource] and local files, closing stale external handles if versions changed. */
    fun refresh() {
        val extVersion = externalVersion()
        synchronized(lock) {
            if (activeExternalVersion != null && activeExternalVersion != extVersion) {
                closeHandles()
            } else if (activeExternalVersion == null && extVersion != null && generate != null) {
                // External source just became available; drop local handles so external takes over.
                closeHandles()
            }
        }
        _usingExternalSource.value = extVersion != null
        _installed.value = extVersion != null || isLocallyInstalled()
    }

    /** Replaces [part] with the verified download [from]; open handles are closed first. */
    fun install(part: SentenceModelPart, from: File, version: String) {
        synchronized(lock) {
            closeHandles()
            versionFile(part).delete()
            check(from.renameTo(file(part))) { "Unable to install ${part.fileName}." }
            versionFile(part).writeText(version)
        }
        val extVersion = externalVersion()
        _usingExternalSource.value = extVersion != null
        _installed.value = extVersion != null || isLocallyInstalled()
    }

    /** JRP markup for [sentence]; the sentence itself without a model or on any failure. Blocking. */
    fun markup(sentence: String): String {
        if (sentence.isBlank()) return sentence
        return synchronized(lock) {
            runCatching {
                val generate = currentGenerator() ?: return@synchronized sentence
                JrpSentence.fill(sentence, generate)
            }
                .onFailure { logWarning("JRP sentence markup failed", it) }
                .getOrDefault(sentence)
        }
    }

    /** Callers hold [lock]. */
    private fun currentGenerator(): ((String) -> String)? {
        val extVersion = externalVersion()
        if (generate != null) {
            if (activeExternalVersion == extVersion) return generate
            // Version changed or external source appeared/disappeared.
            closeHandles()
        }
        if (extVersion != null) {
            val external = openExternalGenerator(extVersion)
            if (external != null) {
                _usingExternalSource.value = true
                _installed.value = true
                return external
            }
        }
        _usingExternalSource.value = false
        if (!isLocallyInstalled()) {
            _installed.value = false
            return null
        }
        val accent = openAccent(file(SentenceModelPart.Accent))
        val tokenizer = try {
            openTokenizer(file(SentenceModelPart.Dictionary))
        } catch (error: Throwable) {
            (accent as? Closeable)?.close()
            throw error
        }
        handles = listOf(accent, tokenizer)
        activeExternalVersion = null
        _installed.value = true
        return generator(tokenizer, accent).also { generate = it }
    }

    private fun openExternalGenerator(version: String): ((String) -> String)? {
        val source = externalSource ?: return null
        return runCatching {
            val rows = source.openAccentRows() ?: return null
            val accent = try {
                openExternalAccent(rows)
            } catch (error: Throwable) {
                runCatching { rows.close() }
                throw error
            }
            val tokenizer = try {
                val buffer = source.openDictionaryBuffer() ?: run {
                    (accent as? Closeable)?.close()
                    return null
                }
                openExternalTokenizer(buffer)
            } catch (error: Throwable) {
                (accent as? Closeable)?.close()
                throw error
            }
            handles = listOf(accent, tokenizer)
            activeExternalVersion = version
            generator(tokenizer, accent).also { generate = it }
        }
            .onFailure { logWarning("Unable to open external sentence model", it) }
            .getOrNull()
    }

    private fun closeHandles() {
        handles.forEach { handle -> runCatching { (handle as? Closeable)?.close() } }
        handles = emptyList()
        generate = null
        activeExternalVersion = null
    }

    private fun externalVersion(): String? = runCatching { externalSource?.availableVersion()?.takeIf { it.isNotBlank() } }
        .onFailure { logWarning("Unable to query external sentence model", it) }
        .getOrNull()

    private fun isLocallyInstalled() = SentenceModelPart.entries.all { installedVersion(it) != null }

    private fun isInstalled() = externalVersion() != null || isLocallyInstalled()

    private fun versionFile(part: SentenceModelPart) = File(directory, part.fileName + ".version")

    private fun logWarning(message: String, error: Throwable) {
        runCatching { Log.w(TAG, message, error) }
    }

    companion object {
        private const val TAG = "JrpSentence"

        /** The production model (Sudachi, accent tables, real generator) over [directory]. */
        fun inDirectory(
            directory: File,
            externalSource: ExternalSentenceModelSource? = null,
        ) = JrpSentenceModel(
            directory = directory,
            openAccent = ::openAccentTables,
            openTokenizer = ::openSudachi,
            generator = ::jrpGenerator,
            externalSource = externalSource,
        )
    }
}

private fun openAccentTables(file: File): JrpAccentIndex = SqliteJrpAccentIndex(file)

private fun openSudachi(dictionary: File): JrpTokenizer = SudachiJrpTokenizer.open(dictionary)

/** Production generator (`jrp_fill.make_generator()`, conjugation accents off). */
private fun jrpGenerator(tokenizer: JrpTokenizer, accent: JrpAccentIndex): (String) -> String =
    { text -> JrpEmit.emitSentence(JrpTokenize.units(text, tokenizer, accent)) }
