package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.extractors.Subtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimingSubtitlePickerTest {
    private val repository = SubtitleRepository()

    private fun sub(url: String, label: String, language: String = "") = Subtitle(url, label, language)

    @Test
    fun `empty list gives null`() {
        assertNull(repository.pickTimingSubtitle(emptyList()))
    }

    @Test
    fun `polish wins over english and other languages`() {
        val picked = repository.pickTimingSubtitle(
            listOf(sub("de", "Deutsch", "de"), sub("en", "English", "en"), sub("pl", "Polski", "pl")),
        )
        assertEquals("pl", picked?.url)
    }

    @Test
    fun `english wins over other languages when no polish`() {
        val picked = repository.pickTimingSubtitle(
            listOf(sub("de", "Deutsch", "de"), sub("en", "English", "eng")),
        )
        assertEquals("en", picked?.url)
    }

    @Test
    fun `any language is used when nothing else exists`() {
        val picked = repository.pickTimingSubtitle(listOf(sub("de", "Deutsch", "de")))
        assertEquals("de", picked?.url)
    }

    @Test
    fun `forced track is skipped when a full track exists`() {
        val picked = repository.pickTimingSubtitle(
            listOf(sub("plForced", "Polish Forced", "pl"), sub("en", "English", "en")),
        )
        assertEquals("en", picked?.url)
    }

    @Test
    fun `forced track is used when it is the only one`() {
        val picked = repository.pickTimingSubtitle(listOf(sub("plForced", "Polish Forced", "pl")))
        assertEquals("plForced", picked?.url)
    }

    @Test
    fun `hearing impaired track loses ties in the same language`() {
        val picked = repository.pickTimingSubtitle(
            listOf(sub("plSdh", "Polish SDH", "pl"), sub("pl", "Polish", "pl")),
        )
        assertEquals("pl", picked?.url)
    }

    @Test
    fun `hearing impaired polish still beats clean english`() {
        val picked = repository.pickTimingSubtitle(
            listOf(sub("en", "English", "en"), sub("plSdh", "Polish SDH", "pl")),
        )
        assertEquals("plSdh", picked?.url)
    }
}
