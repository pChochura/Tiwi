package com.pointlessapps.filman.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AlignmentTelemetryTest {

    @Test
    fun `redacts videogetter url and drops signed query`() {
        val url = "http://79dfa.a0p3.com/vod/1/2024/07/28/6a904a554e5b/697392501.mp4" +
                "?wsSecret=ab75580bfa167f737a24c7ea09801f2c&wsTime=6b1d90c1"
        val redacted = redactUrl(url)!!
        assertEquals("http://79dfa.a0p3.com/….mp4", redacted)
        assertFalse(redacted.contains("wsSecret"))
        assertFalse(redacted.contains("6a904a554e5b"))
    }

    @Test
    fun `redacts hls url with signature`() {
        val url = "https://img1.hscow.com/hls_mps/615f/480/index_preview_287.m3u8?Expires=1&Signature=abc=="
        assertEquals("https://img1.hscow.com/….m3u8", redactUrl(url))
    }

    @Test
    fun `drops credentials and port`() {
        assertEquals("https://host.tld/….mkv", redactUrl("https://user:pw@host.tld:8443/a/b.mkv#x"))
    }

    @Test
    fun `host only url`() {
        assertEquals("https://host.tld", redactUrl("https://host.tld?token=1"))
    }

    @Test
    fun `null blank and malformed`() {
        assertNull(redactUrl(null))
        assertNull(redactUrl("  "))
        assertEquals("invalid-url", redactUrl("not a url"))
        assertEquals("invalid-url", redactUrl("http:///path"))
    }
}
