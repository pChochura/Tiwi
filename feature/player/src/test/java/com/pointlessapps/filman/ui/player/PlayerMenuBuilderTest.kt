package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.player.lektor.engine.SystemVoiceList
import com.pointlessapps.filman.player.lektor.model.LektorVoice
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.ui.components.TiwiOverlayClickScope
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.PlayerConstants
import com.pointlessapps.filman.ui.core.TextValue
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerMenuBuilderTest {
    @Test
    fun `volume matching menu dispatches selection`() {
        val settings = mockk<SettingsManager>(relaxed = true)
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val events = mutableListOf<TiwiEvent>()
        val menu =
            PlayerMenuBuilder.buildOverlayMenuData(PlayerState(), resolver, null) { events.add(it) }
        val more = menu.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .single { it.id == "menu_more" }
        val normalization = more.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .single { it.id == "menu_volume_normalization" }
        normalization.items.filterIsInstance<TiwiOverlayMenuItem.Option>()
            .single { it.id == "volume_normalization_true" }.onClick()
        assertEquals(PlayerEvent.SetVolumeNormalization(true), events.single())
    }

    @Test
    fun `voice only option dispatches preference even when lektor is disabled`() {
        val settings = mockk<SettingsManager>(relaxed = true)
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val events = mutableListOf<TiwiEvent>()
        val menu =
            PlayerMenuBuilder.buildOverlayMenuData(PlayerState(), resolver, null) { events.add(it) }
        val lektor = menu.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .first { it.id == "menu_lektor" }
        val lektorAdvanced = lektor.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .single { it.id == "menu_lektor_advanced" }
        lektorAdvanced.items.filterIsInstance<TiwiOverlayMenuItem.Option>()
            .single { it.id == "lektor_hide_subtitles" }.onClick()
        assertEquals(PlayerEvent.SetLektorHideSubtitles(true), events.single())
    }

    @Test
    fun `source and quality rows report the stream the row plays`() {
        val reportable = ExtractedVideo(
            url = "https://cdn.test/a.m3u8",
            serverName = "Vix",
            quality = "1080p",
            sourceWebsite = "stream_api",
            reportProvider = "vixsrc",
            reportUrl = "https://api.test/a?sig=a%2Fb",
        )
        val plain = ExtractedVideo(url = "https://other.test/b.mp4", serverName = "Other", quality = "720p")
        val state = PlayerState(videoUrl = reportable.url)
        val events = mutableListOf<TiwiEvent>()

        val sources = buildSourcesMenu(state, listOf(reportable, plain)) { events.add(it) }
        val options = sources.items.filterIsInstance<TiwiOverlayMenuItem.Option>()
        val reportableRow = options.single { it.label == TextValue.DynamicString("Vix") }
        val plainRow = options.single { it.label == TextValue.DynamicString("Other") }
        assertEquals(null, plainRow.trailingAction)
        reportableRow.trailingAction!!.onClick()
        assertEquals(PlayerEvent.ReportBrokenSource(reportable), events.single())

        events.clear()
        val quality = buildQualityMenu(state, listOf(reportable), { events.add(it) })!!
        quality.items.filterIsInstance<TiwiOverlayMenuItem.Option>().single().trailingAction!!.onClick()
        assertEquals(PlayerEvent.ReportBrokenSource(reportable), events.single())
    }

    @Test
    fun `only stream level errors count as provider failures`() {
        assertTrue(isStreamFailure(androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertTrue(isStreamFailure(androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED))
        assertEquals(false, isStreamFailure(androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertEquals(false, isStreamFailure(androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
    }

    @Test
    fun `missing selected system voice warns instead of previewing a different voice`() {
        val items = systemVoiceMenuItems(
            SystemVoiceList(loading = false, names = listOf("available")),
            LektorVoice.systemVoiceId("missing"),
            {},
            {},
            {},
        )
        assertTrue(items.any { it.id == "lektor_system_selected_missing" })
        assertTrue(items.none { it.id == "lektor_system_preview" })
    }

    @Test
    fun `system voices can be selected and previewed`() {
        val id = LektorVoice.systemVoiceId("pl-PL-x-local")
        val selected = mutableListOf<String>()
        val previews = mutableListOf<String?>()
        val items = systemVoiceMenuItems(
            SystemVoiceList(loading = false, names = listOf("pl-PL-x-local")),
            id,
            selected::add,
            previews::add,
            {},
        )
        val option = items.filterIsInstance<TiwiOverlayMenuItem.Option>().single()
        assertTrue(option.isSelected)
        option.onClick()
        assertEquals(listOf(id), selected)
        items.filterIsInstance<TiwiOverlayMenuItem.Button>()
            .first { it.id == "lektor_system_preview" }
            .onClick(
                object : TiwiOverlayClickScope {
                    override fun popBack() = Unit
                },
            )
        assertEquals(listOf("pl-PL-x-local"), previews)
    }

    @Test
    fun `system voice is selectable without a model download`() {
        val settings = mockk<SettingsManager>(relaxed = true)

        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val events = mutableListOf<TiwiEvent>()
        val menu = PlayerMenuBuilder.buildOverlayMenuData(
            PlayerState(
                isLektorEnabled = true,
                lektorVoiceId = "system",
                systemVoices = SystemVoiceList(loading = false, names = listOf("pl-PL-local")),
            ),
            resolver,
            null,
        ) { events.add(it) }
        val lektor = menu.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .first { it.id == "menu_lektor" }
        val otherVoices = lektor.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .first { it.id == "menu_lektor_other_voices" }
        val option = otherVoices.items.filterIsInstance<TiwiOverlayMenuItem.Option>()
            .first { it.id == "lektor_voice_system" }

        assertTrue(option.isSelected)
        assertEquals(null, option.value)
        assertTrue(otherVoices.items.none { it.id.startsWith("lektor_model_") || it.id == "header_lektor_model" })
        val systemIndex = otherVoices.items.indexOfFirst { it.id == "lektor_voice_system" }
        val namedIndex =
            otherVoices.items.indexOfFirst { it.id == "lektor_voice_system:pl-PL-local" }
        val localMenu = otherVoices.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .first { it.id == "menu_lektor_local_models" }
        val localIndex = otherVoices.items.indexOfFirst { it.id == "menu_lektor_local_models" }
        assertTrue(systemIndex >= 0 && namedIndex > systemIndex && localIndex > namedIndex)
        assertTrue(localMenu.items.any { it.id == "lektor_voice_meski" })
        option.onClick()
        assertEquals("system", (events.last() as PlayerEvent.SelectLektorVoice).voiceId)
    }

    @Test
    fun `neural voices are selectable without model downloads`() {
        val settings = mockk<SettingsManager>(relaxed = true)
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val events = mutableListOf<TiwiEvent>()
        val menu = PlayerMenuBuilder.buildOverlayMenuData(
            PlayerState(isLektorEnabled = true, lektorVoiceId = "edge_zofia"),
            resolver,
            null,
        ) { events.add(it) }
        val lektor = menu.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .first { it.id == "menu_lektor" }
        val options = lektor.items.filterIsInstance<TiwiOverlayMenuItem.Option>()
        val marek = options.first { it.id == "lektor_voice_edge_marek" }
        val zofia = options.first { it.id == "lektor_voice_edge_zofia" }
        assertTrue(!marek.isSelected && zofia.isSelected)
        assertEquals(null, zofia.value)
        marek.onClick()
        assertEquals("edge_marek", (events.last() as PlayerEvent.SelectLektorVoice).voiceId)
    }

    @Test
    fun `stream API sources group under Stream API header`() {
        val settings = mockk<SettingsManager>(relaxed = true)
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val state = PlayerState(
            alternativeSources = listOf(
                ExtractedVideo(
                    url = "https://example.com/1",
                    serverName = "S1",
                    sourceWebsite = "stream_api",
                ),
                ExtractedVideo(
                    url = "https://example.com/2",
                    serverName = "S2",
                    sourceWebsite = "other.cc",
                ),
            ),
        )
        val menu = PlayerMenuBuilder.buildOverlayMenuData(state, resolver, null) {}
        val sources = menu.items.first() as TiwiOverlayMenuItem.NestedMenu
        assertEquals(
            listOf("header_stream_api", "header_other.cc"),
            sources.items.filterIsInstance<TiwiOverlayMenuItem.Header>().map { it.id },
        )
    }

    @Test
    fun `failed sources remain selectable for manual retry`() {
        val settings = mockk<SettingsManager>(relaxed = true)
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val first = ExtractedVideo(
            url = "https://example.test/first",
            serverName = "First",
            sourceWebsite = "stream_api",
        )
        val second = ExtractedVideo(
            url = "https://example.test/second",
            serverName = "Second",
            sourceWebsite = "stream_api",
        )
        val state = PlayerState(
            videoUrl = second.url,
            alternativeSources = listOf(first, second),
            failedUrls = setOf(first.url, second.url),
        )
        val events = mutableListOf<TiwiEvent>()
        val menu = PlayerMenuBuilder.buildOverlayMenuData(state, resolver, null) { events.add(it) }
        val sources = menu.items.first() as TiwiOverlayMenuItem.NestedMenu
        val options = sources.items.filterIsInstance<TiwiOverlayMenuItem.Option>()

        assertEquals(2, options.size)
        options.first().onClick()
        assertTrue(events.last() is PlayerEvent.ChangeVideoSource)
        assertEquals(first, (events.last() as PlayerEvent.ChangeVideoSource).source)
    }

    @Test
    fun `test voice button in lektor menu dispatches PlayerEvent TestVoice`() {
        val settings = mockk<SettingsManager>(relaxed = true)
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val events = mutableListOf<TiwiEvent>()
        val menu =
            PlayerMenuBuilder.buildOverlayMenuData(PlayerState(), resolver, null) { events.add(it) }
        val lektor = menu.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .first { it.id == "menu_lektor" }
        val testVoiceBtn = lektor.items.filterIsInstance<TiwiOverlayMenuItem.Button>()
            .single { it.id == "lektor_test_voice" }
        testVoiceBtn.onClick(
            object : TiwiOverlayClickScope {
                override fun popBack() = Unit
            },
        )
        assertEquals(PlayerEvent.TestVoice, events.last())
    }

    @Test
    fun `sources menu shows loader while isFetchingMoreSources is true`() {
        val settings = mockk<SettingsManager>(relaxed = true)
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val state = PlayerState(
            isFetchingMoreSources = true,
            alternativeSources = listOf(
                ExtractedVideo(
                    url = "https://example.com/1",
                    serverName = "S1",
                    sourceWebsite = "stream_api",
                ),
            ),
        )
        val menu = PlayerMenuBuilder.buildOverlayMenuData(state, resolver, null) {}
        val sources = menu.items.first() as TiwiOverlayMenuItem.NestedMenu
        val loader = sources.items.filterIsInstance<TiwiOverlayMenuItem.Button>()
            .find { it.id == "sources_loading_indicator" }
        assertNotNull(loader)
        assertTrue(loader!!.isLoading)
    }

    @Test
    fun `sources with multiple qualities are grouped into single option and respect preferred quality`() {
        val settings = mockk<SettingsManager> {
            every { preferredQualityFlow } returns MutableStateFlow("720p")
        }
        val resolver = mockk<VideoUrlResolver> {
            every { settingsManager } returns settings
        }
        val vidoza1080 = ExtractedVideo(
            url = "https://example.com/vidoza/1080",
            serverName = "Vidoza",
            version = "Lektor",
            quality = "1080p",
            sourceWebsite = "stream_api",
        )
        val vidoza720 = ExtractedVideo(
            url = "https://example.com/vidoza/720",
            serverName = "Vidoza",
            version = "Lektor",
            quality = "720p",
            sourceWebsite = "stream_api",
        )
        val vidoza480 = ExtractedVideo(
            url = "https://example.com/vidoza/480",
            serverName = "Vidoza",
            version = "Lektor",
            quality = "480p",
            sourceWebsite = "stream_api",
        )
        val otherSource = ExtractedVideo(
            url = "https://example.com/upstream/1080",
            serverName = "Upstream",
            version = "Dubbing",
            quality = "1080p",
            sourceWebsite = "stream_api",
        )

        val state = PlayerState(
            videoUrl = vidoza720.url,
            alternativeSources = listOf(vidoza1080, vidoza720, vidoza480, otherSource),
        )
        val events = mutableListOf<TiwiEvent>()
        val menu = PlayerMenuBuilder.buildOverlayMenuData(state, resolver, null) { events.add(it) }

        val sources =
            menu.items.first { it.id == PlayerConstants.MENU_SOURCES_ID } as TiwiOverlayMenuItem.NestedMenu
        val options = sources.items.filterIsInstance<TiwiOverlayMenuItem.Option>()

        // 4 video entries grouped into 2 source options (Vidoza Lektor, Upstream Dubbing)
        assertEquals(2, options.size)
        val vidozaOption = options.first { it.label == TextValue.DynamicString("Vidoza • Lektor") }
        assertTrue(vidozaOption.isSelected)

        // Clicking Upstream Dubbing with preferred quality 720p: should pick otherSource (closest/only)
        val upstreamOption =
            options.first { it.label == TextValue.DynamicString("Upstream • Dubbing") }
        upstreamOption.onClick()
        assertEquals(otherSource, (events.last() as PlayerEvent.ChangeVideoSource).source)

        // Quality menu should be present and list Vidoza's qualities
        val qualityMenu = menu.items.filterIsInstance<TiwiOverlayMenuItem.NestedMenu>()
            .firstOrNull { it.id == PlayerConstants.MENU_QUALITY_ID }
        assertNotNull(qualityMenu)
        assertEquals(TextValue.DynamicString("720p"), qualityMenu!!.value)

        val qualityOptions = qualityMenu.items.filterIsInstance<TiwiOverlayMenuItem.Option>()
        assertEquals(
            listOf("1080p", "720p", "480p"),
            qualityOptions.map { (it.label as TextValue.DynamicString).value },
        )
        assertTrue(qualityOptions.first { it.label == TextValue.DynamicString("720p") }.isSelected)

        // Selecting 1080p from quality menu switches source to 1080p
        qualityOptions.first { it.label == TextValue.DynamicString("1080p") }.onClick()
        assertEquals(vidoza1080, (events.last() as PlayerEvent.ChangeVideoSource).source)
    }
}
