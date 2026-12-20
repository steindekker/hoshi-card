package hoshi.card.setup

import hoshi.card.internal.int
import hoshi.card.internal.long
import hoshi.card.internal.obj
import hoshi.card.internal.objects
import hoshi.card.internal.parseObject
import hoshi.card.internal.requireLong
import hoshi.card.internal.requireString
import hoshi.card.internal.string
import kotlinx.serialization.json.JsonObject

/** The first-run setup catalog (`setup.json`) served by the setup server. */
object SetupCatalog {
    const val FORMAT = 1
}

data class SetupManifest(
    val format: Int,
    val dictionaries: List<SetupAsset> = emptyList(),
    val sentence: SetupSentence,
    /** The offline word-audio database, downloaded in the background when the user opts in. */
    val audio: SetupAsset? = null,
    /** The enrichment pack's `pack.json`, relative to the catalog. */
    val pack: String? = null,
    /** A Yomitan audio server used when offline audio is off, or has no clip for a word. */
    val audioServer: SetupAudioServer? = null,
    /** Optional extension repositories (manga, anime, novel) preconfigured during Omakase setup. */
    val extensionRepos: SetupExtensionRepos = SetupExtensionRepos(),
) {
    /** Bytes the main setup download fetches (the enrichment pack is sized by its own manifest). */
    val downloadSize: Long
        get() = dictionaries.sumOf { it.size } + sentence.accent.size + sentence.dictionary.size
}

data class SetupAudioServer(
    val name: String,
    val url: String,
)

data class SetupExtensionRepo(
    val url: String,
    val name: String = "",
)

data class SetupExtensionRepos(
    val manga: List<SetupExtensionRepo> = emptyList(),
    val anime: List<SetupExtensionRepo> = emptyList(),
    val novel: List<SetupExtensionRepo> = emptyList(),
) {
    val isEmpty: Boolean
        get() = manga.isEmpty() && anime.isEmpty() && novel.isEmpty()

    val totalCount: Int
        get() = manga.size + anime.size + novel.size
}

data class SetupSentence(
    val format: Int = SetupCatalog.FORMAT,
    val accent: SetupAsset,
    val dictionary: SetupAsset,
)

data class SetupAsset(
    val file: String,
    val size: Long,
    val sha256: String,
    val id: String = "",
    val version: String = "",
    /** The dictionary's title (dated releases: the name before the date); see [isInstalled]. */
    val title: String = "",
) {
    /** The version recorded for an installed copy: [version], or the hash when the catalog has none. */
    val installVersion: String
        get() = version.ifBlank { sha256 }

    /** An exact title match, or a dated release of it such as `JMdict [2026-10-16]` for `JMdict`. */
    fun isInstalled(installedTitles: Set<String>): Boolean =
        title.isNotBlank() && installedTitles.any { it == title || it.startsWith("$title [") }
}

/** Why setup could not finish; hosts turn it into their own message. */
class SetupFailure(val reason: Reason, message: String? = null, cause: Throwable? = null) :
    Exception(message ?: reason.name, cause) {
    enum class Reason {
        /** The server could not be reached, or a download broke off. */
        Unreachable,

        /** A download did not match its size or SHA-256. */
        Damaged,

        /** The catalog or the pack is in a format this library does not read. */
        Format,
    }
}

/** Parses `setup.json`; throws [SetupFailure] with [SetupFailure.Reason.Format] when it is unusable. */
fun parseSetupManifest(raw: String): SetupManifest {
    val manifest = try {
        val root = parseObject(raw)
        val sentence = root.obj("sentence") ?: throw IllegalArgumentException("Missing \"sentence\".")
        SetupManifest(
            format = root.int("format") ?: 0,
            dictionaries = root.objects("dictionaries").map(::asset),
            sentence = SetupSentence(
                format = sentence.int("format") ?: SetupCatalog.FORMAT,
                accent = asset(sentence.obj("accent") ?: throw IllegalArgumentException("Missing accent.")),
                dictionary = asset(sentence.obj("dictionary") ?: throw IllegalArgumentException("Missing dictionary.")),
            ),
            audio = root.obj("audio")?.let(::asset),
            pack = root.string("pack"),
            audioServer = root.obj("audioServer")?.let {
                SetupAudioServer(name = it.requireString("name"), url = it.requireString("url"))
            },
            extensionRepos = root.obj("extensionRepos")?.let { repos ->
                SetupExtensionRepos(
                    manga = repos.objects("manga").map(::extensionRepo),
                    anime = repos.objects("anime").map(::extensionRepo),
                    novel = repos.objects("novel").map(::extensionRepo),
                )
            } ?: SetupExtensionRepos(),
        )
    } catch (error: IllegalArgumentException) {
        throw SetupFailure(SetupFailure.Reason.Format, cause = error)
    }
    if (manifest.format != SetupCatalog.FORMAT || manifest.sentence.format != SetupCatalog.FORMAT) {
        throw SetupFailure(SetupFailure.Reason.Format)
    }
    (manifest.dictionaries + manifest.sentence.accent + manifest.sentence.dictionary + listOfNotNull(manifest.audio))
        .forEach { asset ->
            if (asset.file.isBlank() || asset.size <= 0L || asset.sha256.isBlank()) {
                throw SetupFailure(SetupFailure.Reason.Format)
            }
        }
    (manifest.extensionRepos.manga + manifest.extensionRepos.anime + manifest.extensionRepos.novel)
        .forEach { repo ->
            if (repo.url.isBlank()) {
                throw SetupFailure(SetupFailure.Reason.Format)
            }
        }
    return manifest
}

private fun extensionRepo(json: JsonObject) = SetupExtensionRepo(
    url = json.requireString("url"),
    name = json.string("name").orEmpty(),
)

private fun asset(json: JsonObject) = SetupAsset(
    file = json.requireString("file"),
    size = json.requireLong("size"),
    sha256 = json.requireString("sha256"),
    id = json.string("id").orEmpty(),
    version = json.string("version").orEmpty(),
    title = json.string("title").orEmpty(),
)

/** The `size` of a `pack.json`, or 0 when it has none. */
internal fun parsePackSize(raw: String): Long = parseObject(raw).long("size") ?: 0L
