package hoshi.card.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class HoshiSharedDataTest {
    @Test
    fun derivesAuthorityAndPermissionFromPackageName() {
        assertEquals("nl.steindekker.hoshi.shared", HoshiSharedData.authorityFor(HoshiSharedData.ReleasePackage))
        assertEquals("nl.steindekker.hoshi.debug.shared", HoshiSharedData.authorityFor(HoshiSharedData.DebugPackage))
        assertEquals(
            "nl.steindekker.hoshi.permission.READ_SHARED_DATA",
            HoshiSharedData.permissionFor(HoshiSharedData.ReleasePackage),
        )
        assertEquals(
            "nl.steindekker.hoshi.debug.permission.READ_SHARED_DATA",
            HoshiSharedData.permissionFor(HoshiSharedData.DebugPackage),
        )
    }

    @Test
    fun ordersCandidateAuthoritiesByBuildPreference() {
        assertEquals(
            listOf("nl.steindekker.hoshi.shared", "nl.steindekker.hoshi.debug.shared"),
            HoshiSharedData.candidateAuthorities(preferDebug = false),
        )
        assertEquals(
            listOf("nl.steindekker.hoshi.debug.shared", "nl.steindekker.hoshi.shared"),
            HoshiSharedData.candidateAuthorities(preferDebug = true),
        )
    }

    @Test
    fun buildsExpectedContentUriStrings() {
        val authority = HoshiSharedData.authorityFor(HoshiSharedData.ReleasePackage)
        assertEquals("content://nl.steindekker.hoshi.shared/status", HoshiSharedData.uriString(authority, HoshiSharedData.PathStatus))
        assertEquals("content://nl.steindekker.hoshi.shared/audio", HoshiSharedData.uriString(authority, HoshiSharedData.PathAudio))
        assertEquals("content://nl.steindekker.hoshi.shared/enrich/pack", HoshiSharedData.uriString(authority, HoshiSharedData.PathEnrichPack))
        assertEquals("content://nl.steindekker.hoshi.shared/enrich/accent", HoshiSharedData.uriString(authority, HoshiSharedData.PathSentenceAccent))
        assertEquals("content://nl.steindekker.hoshi.shared/enrich/dictionary", HoshiSharedData.uriString(authority, HoshiSharedData.PathSentenceDictionary))
    }
}
