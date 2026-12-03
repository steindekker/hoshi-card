package hoshi.card.shared

import android.net.Uri

/**
 * Contract for Hoshi Reader's signature-protected, read-only ContentProvider that lets sibling
 * apps signed with the same keystore (such as Chimahon) open setup-managed assets in place via
 * `ParcelFileDescriptor` without copying.
 */
object HoshiSharedData {
    const val ReleasePackage = "nl.steindekker.hoshi"
    const val DebugPackage = "nl.steindekker.hoshi.debug"

    const val AuthoritySuffix = ".shared"
    const val PermissionSuffix = ".permission.READ_SHARED_DATA"

    const val PathStatus = "status"
    const val PathAudio = "audio"
    const val PathEnrichPack = "enrich/pack"
    const val PathSentenceAccent = "enrich/accent"
    const val PathSentenceDictionary = "enrich/dictionary"

    /** Asset identifiers reported in the [PathStatus] cursor's [ColAsset] column. */
    const val AssetAudio = "audio"
    const val AssetPack = "pack"
    const val AssetSentenceAccent = "accent"
    const val AssetSentenceDictionary = "dictionary"

    /** Columns of the [PathStatus] cursor. */
    const val ColAsset = "asset"
    const val ColAvailable = "available"
    const val ColSize = "size"
    const val ColVersion = "version"
    const val ColMimeType = "mime_type"
    const val ColUri = "uri"
    const val ColLastModified = "last_modified"

    val StatusColumns: Array<String> = arrayOf(
        ColAsset,
        ColAvailable,
        ColSize,
        ColVersion,
        ColMimeType,
        ColUri,
        ColLastModified,
    )

    const val MimeSqlite = "application/vnd.sqlite3"
    const val MimeBinary = "application/octet-stream"
    const val MimeStatusDir = "vnd.android.cursor.dir/vnd.hoshi.shared.status"

    fun authorityFor(packageName: String): String = "$packageName$AuthoritySuffix"

    fun permissionFor(packageName: String): String = "$packageName$PermissionSuffix"

    /** Candidate authorities to probe; debug builds prefer the debug provider first. */
    fun candidateAuthorities(preferDebug: Boolean = false): List<String> = if (preferDebug) {
        listOf(authorityFor(DebugPackage), authorityFor(ReleasePackage))
    } else {
        listOf(authorityFor(ReleasePackage), authorityFor(DebugPackage))
    }

    fun uri(authority: String, path: String): Uri = Uri.parse(uriString(authority, path))

    fun uriString(authority: String, path: String): String = "content://$authority/$path"
}
