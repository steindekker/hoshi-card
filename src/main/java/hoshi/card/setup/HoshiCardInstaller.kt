package hoshi.card.setup

import hoshi.card.jrp.JrpSentenceModel
import hoshi.card.jrp.SentenceModelPart
import hoshi.card.pack.EnrichmentPack
import hoshi.card.pack.PackFailure
import hoshi.card.pack.PackInstallException
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Reads the setup catalog at [catalogUrl]. Blocking; throws [SetupFailure]. */
class SetupCatalogClient(
    val catalogUrl: String,
    private val openConnection: (URL) -> HttpURLConnection,
) {
    fun manifest(): SetupManifest = parseSetupManifest(readSetupText(URL(catalogUrl), openConnection))

    /** The enrichment pack's size from its own manifest; 0 when the catalog has none or it can't be read. */
    fun packSize(manifest: SetupManifest): Long {
        val pack = manifest.pack ?: return 0L
        return runCatching { parsePackSize(readSetupText(URL(URL(catalogUrl), pack), openConnection)) }.getOrDefault(0L)
    }
}

/** A step of [HoshiCardInstaller.install], for progress labels. */
enum class HoshiCardInstallStep { SentenceAccent, SentenceDictionary, Pack }

/**
 * Installs what the hoshi-card fields need from a setup catalog: the sentence model's two files,
 * then the enrichment pack (which also points later pack updates at the same server). Parts whose
 * installed version already matches are skipped, so a rerun only fetches what changed.
 * Dictionaries and audio in the catalog are the host's business.
 */
class HoshiCardInstaller(
    private val sentenceModel: JrpSentenceModel,
    private val pack: EnrichmentPack,
    private val openConnection: (URL) -> HttpURLConnection,
) {
    /** Blocking apart from the pack step; throws [SetupFailure]. [onProgress] gets a percent. */
    suspend fun install(
        catalogUrl: String,
        manifest: SetupManifest,
        onProgress: (HoshiCardInstallStep, Int) -> Unit,
    ) {
        val base = URL(catalogUrl)
        installSentencePart(base, SentenceModelPart.Accent, manifest.sentence.accent) {
            onProgress(HoshiCardInstallStep.SentenceAccent, it)
        }
        installSentencePart(base, SentenceModelPart.Dictionary, manifest.sentence.dictionary) {
            onProgress(HoshiCardInstallStep.SentenceDictionary, it)
        }
        val packManifest = manifest.pack ?: return
        try {
            pack.installFrom(URL(base, packManifest).toString()) { onProgress(HoshiCardInstallStep.Pack, it) }
        } catch (error: PackInstallException) {
            val reason = when (error.reason) {
                PackFailure.Invalid -> SetupFailure.Reason.Damaged
                PackFailure.Format -> SetupFailure.Reason.Format
                PackFailure.UrlMissing, PackFailure.Unreachable -> SetupFailure.Reason.Unreachable
            }
            throw SetupFailure(reason, cause = error)
        } catch (error: Exception) {
            error.rethrowAsSetupFailure()
        }
    }

    private fun installSentencePart(base: URL, part: SentenceModelPart, asset: SetupAsset, onPercent: (Int) -> Unit) {
        val version = asset.installVersion
        if (sentenceModel.installedVersion(part) == version) return
        val staging = sentenceModel.stagingFile(part)
        downloadVerified(URL(base, asset.file), staging, version, asset.size, asset.sha256, openConnection, onPercent)
        try {
            sentenceModel.install(part, staging, version)
        } catch (error: Exception) {
            error.rethrowAsSetupFailure()
        }
        File(staging.parentFile, staging.name + ".version").delete()
    }
}
