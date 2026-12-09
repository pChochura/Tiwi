package com.pointlessapps.filman.data.model

import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchModeResolverTest {

    private fun video(url: String, version: String, server: String = "vidoza", quality: String = "1080p") =
        ExtractedVideo(url = url, serverName = server, version = version, quality = quality)

    private val original = video("orig", "")
    private val napisy = video("napisy", "Napisy PL")
    private val lektor = video("lektor", "Lektor PL")
    private val dub = video("dub", "Dubbing")

    @Test
    fun `classify detects every audio kind`() {
        assertEquals(SourceAudioKind.ORIGINAL, WatchModeResolver.classify(original))
        assertEquals(SourceAudioKind.ORIGINAL, WatchModeResolver.classify(video("o", "ENG")))
        assertEquals(SourceAudioKind.SUBTITLED, WatchModeResolver.classify(napisy))
        assertEquals(SourceAudioKind.LEKTOR, WatchModeResolver.classify(lektor))
        assertEquals(SourceAudioKind.DUBBING, WatchModeResolver.classify(dub))
        assertEquals(
            SourceAudioKind.LEKTOR,
            WatchModeResolver.classify(ExtractedVideo(url = "f", filename = "Movie.2024.PLLEK.1080p.mkv")),
        )
    }

    @Test
    fun `bare pl version is original for Polish productions and Polish audio otherwise`() {
        val pl = video("pl", "PL")
        assertEquals(SourceAudioKind.ORIGINAL, WatchModeResolver.classify(pl, isPolishProduction = true))
        assertEquals(SourceAudioKind.LEKTOR, WatchModeResolver.classify(pl, isPolishProduction = false))
    }

    @Test
    fun `voice-over prefers lektor then dubbing and returns null when none exists`() {
        assertEquals(lektor, WatchModeResolver.pickSource(WatchMode.LEKTOR, listOf(original, dub, lektor), original))
        assertEquals(dub, WatchModeResolver.pickSource(WatchMode.LEKTOR, listOf(original, dub), original))
        assertNull(WatchModeResolver.pickSource(WatchMode.LEKTOR, listOf(original, napisy), original))
    }

    @Test
    fun `current source that already fits is kept`() {
        assertNull(WatchModeResolver.pickSource(WatchMode.LEKTOR, listOf(original, lektor), lektor))
        assertNull(WatchModeResolver.pickSource(WatchMode.ORIGINAL, listOf(original, lektor), original))
        // Dubbing is a valid voice-over when no lektor exists.
        assertNull(WatchModeResolver.pickSource(WatchMode.LEKTOR, listOf(original, dub), dub))
        // But a lektor source beats the current dub for the voice-over button.
        assertEquals(lektor, WatchModeResolver.pickSource(WatchMode.LEKTOR, listOf(dub, lektor), dub))
    }

    @Test
    fun `original and subtitles switch away from Polish audio`() {
        assertEquals(original, WatchModeResolver.pickSource(WatchMode.ORIGINAL, listOf(lektor, original), lektor))
        assertEquals(napisy, WatchModeResolver.pickSource(WatchMode.SUBTITLES, listOf(lektor, original, napisy), lektor))
        assertEquals(original, WatchModeResolver.pickSource(WatchMode.SUBTITLES, listOf(lektor, original), lektor))
        assertNull(WatchModeResolver.pickSource(WatchMode.ORIGINAL, listOf(lektor), lektor))
    }

    @Test
    fun `failed urls are skipped`() {
        assertEquals(
            dub,
            WatchModeResolver.pickSource(WatchMode.LEKTOR, listOf(original, lektor, dub), original, setOf("lektor")),
        )
    }

    @Test
    fun `same provider and resolution win among sources of one kind`() {
        val current = video("cur", "", server = "upstream", quality = "720p")
        val otherLektor = video("l1", "Lektor", server = "vidoza", quality = "1080p")
        val sameProviderLektor = video("l2", "Lektor", server = "upstream", quality = "720p")
        assertEquals(
            sameProviderLektor,
            WatchModeResolver.pickSource(WatchMode.LEKTOR, listOf(otherLektor, sameProviderLektor), current),
        )
    }

    @Test
    fun `fallback keeps the audio kind of the failed source`() {
        val lektor2 = video("lektor2", "Lektor", server = "upstream")
        val next = WatchModeResolver.pickFallback(
            candidates = listOf(original, lektor, lektor2),
            current = lektor,
            failedUrls = setOf("lektor"),
            mode = WatchMode.LEKTOR,
        )
        assertEquals(lektor2, next)
    }

    @Test
    fun `startup mode matches the default content rule of every category`() {
        val rules = ContentRulesPreferences()
        val withPolishAudio = listOf(original, lektor, dub)
        val englishOnly = listOf(original)
        data class Case(
            val category: ContentCategory,
            val sources: List<ExtractedVideo>,
            val polishProduction: Boolean,
            val expected: WatchMode,
        )
        val cases = listOf(
            Case(ContentCategory.KIDS_FAMILY, withPolishAudio, false, WatchMode.DUBBING),
            Case(ContentCategory.KIDS_FAMILY, englishOnly, false, WatchMode.LEKTOR),
            Case(ContentCategory.ANIME, withPolishAudio, false, WatchMode.SUBTITLES),
            Case(ContentCategory.ANIME, englishOnly, false, WatchMode.SUBTITLES),
            Case(ContentCategory.NATIVE_DOMESTIC, listOf(video("pl", "PL")), true, WatchMode.ORIGINAL),
            Case(ContentCategory.NATIVE_DOMESTIC, englishOnly, true, WatchMode.ORIGINAL),
            Case(ContentCategory.FOREIGN_MAINSTREAM, withPolishAudio, false, WatchMode.LEKTOR),
            Case(ContentCategory.FOREIGN_MAINSTREAM, englishOnly, false, WatchMode.LEKTOR),
            Case(ContentCategory.FOREIGN_WORLD, withPolishAudio, false, WatchMode.SUBTITLES),
            Case(ContentCategory.FOREIGN_WORLD, englishOnly, false, WatchMode.SUBTITLES),
            Case(ContentCategory.DOCUMENTARY, withPolishAudio, false, WatchMode.LEKTOR),
            Case(ContentCategory.DOCUMENTARY, englishOnly, false, WatchMode.LEKTOR),
        )
        cases.forEach { c ->
            val rule = rules.getRule(c.category)
            val mode = WatchModeResolver.resolveStartupWatchMode(
                audioMode = rule.resolvedAudioMode,
                isPolishProduction = c.polishProduction,
                sources = c.sources,
                isAiLektorAllowed = true,
                subtitlesPreferred = rule.subtitlesEnabled,
            )
            assertEquals("${c.category} with ${c.sources.map { it.url }}", c.expected, mode)
        }
    }

    @Test
    fun `voice-over rule without AI Lektor or Polish audio falls back to original`() {
        val mode = WatchModeResolver.resolveStartupWatchMode(
            audioMode = AudioPreferenceMode.LEKTOR_PREFERRED,
            isPolishProduction = false,
            sources = listOf(original),
            isAiLektorAllowed = false,
        )
        assertEquals(WatchMode.ORIGINAL, mode)
    }

    @Test
    fun `AI Lektor runs only for voice-over on a source without Polish audio`() {
        assertTrue(WatchModeResolver.needsAiLektor(WatchMode.LEKTOR, original))
        assertFalse(WatchModeResolver.needsAiLektor(WatchMode.LEKTOR, lektor))
        assertFalse(WatchModeResolver.needsAiLektor(WatchMode.SUBTITLES, original))
        assertTrue(WatchModeResolver.needsSubtitles(WatchMode.SUBTITLES, lektor))
        assertTrue(WatchModeResolver.needsSubtitles(WatchMode.LEKTOR, original))
        assertFalse(WatchModeResolver.needsSubtitles(WatchMode.ORIGINAL, original))
    }

    @Test
    fun `original subtitle rules never start AI Lektor`() {
        listOf(AudioPreferenceMode.ORIGINAL_SUBTITLES, AudioPreferenceMode.ORIGINAL_ONLY).forEach { mode ->
            assertFalse(
                resolveShouldEnableLektor(
                    isPolishProduction = false,
                    hasPolishSpokenAudio = false,
                    contentRule = ContentRule(audioMode = mode.value),
                    isLektorSettingEnabled = true,
                ),
            )
        }
    }

    @Test
    fun `dubbing mode never opens a lektor source`() {
        assertNull(WatchModeResolver.pickSource(WatchMode.DUBBING, listOf(lektor, original), original))
        assertEquals("dub", WatchModeResolver.pickSource(WatchMode.DUBBING, listOf(lektor, dub, original), lektor)?.url)
    }

    @Test
    fun `saved dubbing mode replaces a saved source that is not dubbed`() {
        assertEquals("dub", WatchModeResolver.pickSavedModeSource(WatchMode.DUBBING, lektor, listOf(lektor, dub))?.url)
        assertEquals("lektor", WatchModeResolver.pickSavedModeSource(WatchMode.DUBBING, lektor, listOf(lektor))?.url)
        assertEquals("lektor", WatchModeResolver.pickSavedModeSource(WatchMode.LEKTOR, lektor, listOf(lektor, dub))?.url)
    }
}
