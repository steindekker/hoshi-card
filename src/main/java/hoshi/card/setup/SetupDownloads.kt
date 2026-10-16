package hoshi.card.setup

import hoshi.card.pack.sha256
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException

/** Header the setup server checks before it serves a file. */
const val SetupTokenHeader = "X-Hoshi-Token"

/**
 * Opens connections for the setup server. Requests to the catalog's host carry the shared [token];
 * any other host (an audio server, a mirror) never sees it.
 */
class SetupServerConnections(
    catalogUrl: String,
    private val token: String,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val host = runCatching { URL(catalogUrl).host }.getOrNull()

    fun open(url: URL): HttpURLConnection = open.invoke(url).apply {
        if (token.isNotEmpty() && host != null && url.host.equals(host, ignoreCase = true)) {
            setRequestProperty(SetupTokenHeader, token)
        }
    }
}

/**
 * Downloads [url] to [dest], resuming a partial file of the same [version] with a Range request,
 * and checks the result against [size] and [expectedSha]. A mismatch deletes the file and throws
 * [SetupFailure] ([SetupFailure.Reason.Damaged]); network errors throw [SetupFailure.Reason.Unreachable].
 * `dest.version` beside the file records which version the partial bytes belong to. Blocking.
 */
fun downloadVerified(
    url: URL,
    dest: File,
    version: String,
    size: Long,
    expectedSha: String,
    openConnection: (URL) -> HttpURLConnection,
    onProgress: (Int) -> Unit,
) {
    dest.parentFile?.mkdirs()
    val versionFile = File(dest.parentFile, dest.name + ".version")
    if (versionFile.takeIf { it.exists() }?.readText() != version) {
        dest.delete()
        versionFile.writeText(version)
    }
    var existing = dest.length()
    if (existing < size) {
        try {
            val connection = openConnection(url).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
            }
            try {
                val append = when (connection.responseCode) {
                    HttpURLConnection.HTTP_PARTIAL -> true
                    HttpURLConnection.HTTP_OK -> {
                        existing = 0
                        dest.delete()
                        false
                    }
                    else -> throw SetupFailure(SetupFailure.Reason.Unreachable, "HTTP ${connection.responseCode} for $url")
                }
                var written = if (append) existing else 0L
                val buffer = ByteArray(64 * 1024)
                connection.inputStream.use { input ->
                    FileOutputStream(dest, append).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            written += read
                            onProgress((written * 100 / size.coerceAtLeast(1)).toInt())
                        }
                        output.fd.sync()
                    }
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            error.rethrowAsSetupFailure()
        }
    }
    if (dest.length() != size || sha256(dest) != expectedSha.lowercase()) {
        dest.delete()
        versionFile.delete()
        throw SetupFailure(SetupFailure.Reason.Damaged)
    }
}

/** Reads a small text file such as a manifest. Throws [SetupFailure] ([SetupFailure.Reason.Unreachable]). */
fun readSetupText(url: URL, openConnection: (URL) -> HttpURLConnection): String = try {
    val connection = openConnection(url).apply {
        connectTimeout = 15_000
        readTimeout = 15_000
    }
    try {
        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            throw SetupFailure(SetupFailure.Reason.Unreachable, "HTTP ${connection.responseCode} for $url")
        }
        connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    } finally {
        connection.disconnect()
    }
} catch (error: Exception) {
    error.rethrowAsSetupFailure()
}

/** Cancellation and [SetupFailure] pass through; anything else becomes [SetupFailure.Reason.Unreachable]. */
fun Exception.rethrowAsSetupFailure(): Nothing {
    if (this is CancellationException || this is SetupFailure) throw this
    throw SetupFailure(SetupFailure.Reason.Unreachable, cause = this)
}
