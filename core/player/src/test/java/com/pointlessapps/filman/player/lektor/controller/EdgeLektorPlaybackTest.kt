package com.pointlessapps.filman.player.lektor.controller

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.pointlessapps.filman.player.lektor.engine.EdgeSynthesisResult
import com.pointlessapps.filman.player.lektor.model.SubtitleCue
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EdgeLektorPlaybackTest {
    @Test
    fun `pause preserves active playback and pending synthesis and resumes immediately`() =
        runTest {
            val context = mockk<Context>()
            every { context.applicationContext } returns context
            val player = mockk<ExoPlayer>(relaxed = true)
            val listener = slot<Player.Listener>()
            every { player.addListener(capture(listener)) } returns Unit
            val requests = mutableListOf<String>()
            val secondAudio = CompletableDeferred<ByteArray>()
            val prepared = mutableListOf<ByteArray>()
            var ended = 0
            val playback = EdgeLektorPlayback(
                context = context,
                onSpeechStart = {},
                onSpeechEnd = { ended++ },
                nativePosition = { null },
                scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
                synthesize = { text, _ ->
                    requests.add(text)
                    if (text == "second") secondAudio.await() else byteArrayOf(1)
                },
                playerFactory = { player },
                prepareAudio = { _, audio -> prepared.add(audio) },
            )
            playback.setCues(
                listOf(
                    SubtitleCue(0, 1_000, 4_000, "first"),
                    SubtitleCue(1, 5_000, 8_000, "second"),
                ),
            )
            playback.setEnabled(true)
            playback.update(1_000, true)
            runCurrent()
            advanceTimeBy(31)
            runCurrent()
            assertEquals(1, prepared.size)
            assertEquals(listOf("first", "second"), requests)
            verify(exactly = 1) { player.play() }

            playback.update(1_000, false)
            verify(exactly = 1) { player.pause() }
            assertEquals(1, ended)
            secondAudio.complete(byteArrayOf(2))
            runCurrent()

            playback.update(1_000, true)
            verify(exactly = 2) { player.play() }
            assertEquals(1, prepared.size)
            assertEquals(listOf("first", "second"), requests)

            listener.captured.onPlaybackStateChanged(Player.STATE_ENDED)
            playback.update(5_000, true)
            advanceTimeBy(31)
            runCurrent()
            assertEquals(2, prepared.size)
            assertEquals(2, prepared[1][0].toInt())
            assertEquals(listOf("first", "second"), requests)

            playback.seek(1_000)
            verify(exactly = 3) { player.stop() }
            playback.release()
        }

    @Test
    fun `paused synthesis is retained for immediate playback on resume`() = runTest {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val player = mockk<ExoPlayer>(relaxed = true)
        val audio = CompletableDeferred<ByteArray>()
        var prepared = 0
        val playback = EdgeLektorPlayback(
            context = context,
            onSpeechStart = {},
            onSpeechEnd = {},
            nativePosition = { null },
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            synthesize = { _, _ -> audio.await() },
            playerFactory = { player },
            prepareAudio = { _, _ -> prepared++ },
        )
        playback.setCues(listOf(SubtitleCue(0, 1_000, 4_000, "first")))
        playback.setEnabled(true)
        playback.update(1_000, true)
        runCurrent()
        playback.update(1_000, false)
        audio.complete(byteArrayOf(1))
        runCurrent()
        assertEquals(0, prepared)

        playback.update(1_000, true)
        assertEquals(1, prepared)
        verify(exactly = 1) { player.play() }
        playback.release()
    }

    @Test
    fun `seek while paused cancels the old request and prepares the new cue`() = runTest {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val player = mockk<ExoPlayer>(relaxed = true)
        val oldAudio = CompletableDeferred<ByteArray>()
        val requests = mutableListOf<String>()
        val prepared = mutableListOf<Int>()
        val playback = EdgeLektorPlayback(
            context = context,
            onSpeechStart = {},
            onSpeechEnd = {},
            nativePosition = { null },
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            synthesize = { text, _ ->
                requests.add(text)
                if (text == "old") oldAudio.await() else byteArrayOf(2)
            },
            playerFactory = { player },
            prepareAudio = { _, audio -> prepared.add(audio[0].toInt()) },
        )
        playback.setCues(
            listOf(
                SubtitleCue(0, 1_000, 4_000, "old"),
                SubtitleCue(1, 10_000, 13_000, "new"),
            ),
        )
        playback.setEnabled(true)
        playback.update(1_000, true)
        runCurrent()
        playback.update(1_000, false)
        playback.seek(10_000)
        oldAudio.complete(byteArrayOf(1))
        advanceTimeBy(31)
        runCurrent()
        assertEquals(listOf("old", "new"), requests)
        assertEquals(emptyList<Int>(), prepared)

        playback.update(10_000, true)
        assertEquals(listOf(2), prepared)
        playback.release()
    }

    @Test
    fun `playback speed is adjusted dynamically on player to fit cue window and prevent cut-off`() =
        runTest {
            val context = mockk<Context>()
            every { context.applicationContext } returns context
            val player = mockk<ExoPlayer>(relaxed = true)
            val speedSlot = slot<Float>()
            every { player.setPlaybackSpeed(capture(speedSlot)) } returns Unit

            // 18,000 bytes @ 48kbps = 3,000ms audio duration
            // Cue window is 2,000ms (1,000 to 3,000). Next cue at 3,200 (gap 200ms -> window 2,020ms)
            // 3,000ms audio in 2,020ms window requires ~1.45x speed
            val audioData = ByteArray(18_000)
            val playback = EdgeLektorPlayback(
                context = context,
                onSpeechStart = {},
                onSpeechEnd = {},
                nativePosition = { null },
                scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
                synthesize = { _, _ -> audioData },
                playerFactory = { player },
                prepareAudio = { _, _ -> },
            )
            playback.setCues(
                listOf(
                    SubtitleCue(0, 1_000, 3_000, "tight cue"),
                    SubtitleCue(1, 3_200, 5_000, "next cue"),
                ),
            )
            playback.setEnabled(true)
            playback.update(1_000, true)
            runCurrent()
            advanceTimeBy(31)
            runCurrent()

            verify(atLeast = 1) { player.setPlaybackSpeed(any()) }
            assertTrue(
                "Speed should be gently sped up and capped at 1.15f: ${speedSlot.captured}",
                speedSlot.captured > 1.0f && speedSlot.captured <= LektorSpeedCalculator.MAX_RESIDUAL_EDGE_SPEED,
            )
            playback.release()
        }

    @Test
    fun `stale cue that arrives more than 1_5s late when next cue is imminent is skipped`() =
        runTest {
            val context = mockk<Context>()
            every { context.applicationContext } returns context
            val player = mockk<ExoPlayer>(relaxed = true)
            val prepared = mutableListOf<Int>()
            val playback = EdgeLektorPlayback(
                context = context,
                onSpeechStart = {},
                onSpeechEnd = {},
                nativePosition = { 2_900L },
                scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
                synthesize = { text, _ ->
                    if (text == "stale") byteArrayOf(1) else byteArrayOf(2)
                },
                playerFactory = { player },
                prepareAudio = { _, audio -> prepared.add(audio[0].toInt()) },
            )
            playback.setTimingOffsetMs(0)
            playback.setCues(
                listOf(
                    SubtitleCue(0, 1_000, 2_800, "stale"),
                    SubtitleCue(1, 3_000, 5_000, "current"),
                ),
            )
            playback.setEnabled(true)
            playback.update(2_900L, true)
            runCurrent()
            advanceTimeBy(31)
            runCurrent()

            // At 2_900ms, cue 0 is 1900ms late and cue 1 starts in 100ms (within 200ms margin) -> cue 0 is skipped!
            assertEquals(emptyList<Int>(), prepared)
            playback.release()
        }

    @Test
    fun `native prosody rate adapts before synthesis and boundary metadata prevents unnecessary ExoPlayer speedup`() =
        runTest {
            val context = mockk<Context>()
            every { context.applicationContext } returns context
            val player = mockk<ExoPlayer>(relaxed = true)
            val speedSlot = slot<Float>()
            every { player.setPlaybackSpeed(capture(speedSlot)) } returns Unit
            val capturedRates = mutableListOf<String>()

            // Tight cue (~70 chars) -> native rate should speed up beyond default +10%
            // Inflated MP3 bytes (30,000 bytes = 5000ms) with actual WordBoundary speech duration = 1500ms
            val tightText =
                "To jest bardzo długie zdanie, które powinno przyspieszyć przed syntezą."
            val inflatedAudio = ByteArray(30_000)
            val playback = EdgeLektorPlayback(
                context = context,
                onSpeechStart = {},
                onSpeechEnd = {},
                nativePosition = { null },
                scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
                synthesize = { _, _, rate, _, _ ->
                    capturedRates.add(rate)
                    EdgeSynthesisResult(
                        audio = inflatedAudio,
                        speechStartMs = 150L,
                        speechEndMs = 1_650L,
                    )
                },
                playerFactory = { player },
                prepareAudio = { _, _ -> },
            )
            try {
                playback.setTimingOffsetMs(0)
                playback.setCues(
                    listOf(
                        SubtitleCue(0, 1_000, 3_000, tightText),
                        SubtitleCue(1, 3_200, 5_000, "Krótko."),
                    ),
                )
                playback.setEnabled(true)
                playback.update(1_000, true)
                runCurrent()
                advanceTimeBy(31)
                runCurrent()

                assertTrue(
                    "Expected native rate > +10%, got $capturedRates",
                    capturedRates.first() != "+10%",
                )
                assertEquals(1.0f, speedSlot.captured)
            } finally {
                playback.release()
            }
        }

    @Test
    fun `ducking hysteresis retains ducking across rapid back-to-back cues and restores on longer gaps`() =
        runTest {
            val context = mockk<Context>()
            every { context.applicationContext } returns context
            val player = mockk<ExoPlayer>(relaxed = true)
            val listener = slot<Player.Listener>()
            every { player.addListener(capture(listener)) } returns Unit
            var duckCount = 0
            var restoreCount = 0
            var currentPos = 1_000L

            val playback = EdgeLektorPlayback(
                context = context,
                onSpeechStart = { duckCount++ },
                onSpeechEnd = { restoreCount++ },
                nativePosition = { currentPos },
                scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
                synthesize = { _, _, _, _, _ -> EdgeSynthesisResult(ByteArray(6_000), 50L, 950L) },
                playerFactory = { player },
                prepareAudio = { _, _ -> },
            )
            try {
                playback.setTimingOffsetMs(0)
                playback.setCues(
                    listOf(
                        SubtitleCue(0, 1_000, 2_000, "Pierwsze"),
                        SubtitleCue(1, 2_200, 3_200, "Drugie"),
                        SubtitleCue(2, 5_000, 6_000, "Trzecie"),
                    ),
                )
                playback.setEnabled(true)
                playback.update(1_000, true)
                runCurrent()
                advanceTimeBy(31)
                runCurrent()

                listener.captured.onIsPlayingChanged(true)
                assertEquals(1, duckCount)
                assertEquals(0, restoreCount)

                // Cue 0 ends at 2000ms; cue 1 starts at 2200ms (200ms gap <= 400ms hysteresis) -> stays ducked!
                currentPos = 2_000L
                listener.captured.onPlaybackStateChanged(Player.STATE_ENDED)
                assertEquals(0, restoreCount)

                // Cue 1 plays and ends at 3200ms; cue 2 starts at 5000ms (1800ms > 400ms) -> restores!
                currentPos = 2_200L
                advanceTimeBy(31)
                runCurrent()
                currentPos = 3_200L
                listener.captured.onPlaybackStateChanged(Player.STATE_ENDED)
                assertEquals(1, restoreCount)
            } finally {
                playback.release()
            }
        }

    @Test
    fun `cancelPlayback does not throw ConcurrentModificationException with active pending jobs`() =
        runTest {
            val context = mockk<Context>()
            every { context.applicationContext } returns context
            val player = mockk<ExoPlayer>(relaxed = true)
            val audioDeferred = CompletableDeferred<ByteArray>()
            val playback = EdgeLektorPlayback(
                context = context,
                onSpeechStart = {},
                onSpeechEnd = {},
                nativePosition = { 1_000L },
                scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined),
                synthesize = { _, _ -> audioDeferred.await() },
                playerFactory = { player },
                prepareAudio = { _, _ -> },
            )
            try {
                playback.setCues(
                    listOf(
                        SubtitleCue(0, 1_000, 2_000, "Pierwsze"),
                        SubtitleCue(1, 2_000, 3_000, "Drugie"),
                        SubtitleCue(2, 3_000, 4_000, "Trzecie"),
                    ),
                )
                playback.setEnabled(true)
                playback.update(1_000, true)
                // Seek triggers cancelPlayback with multiple pending jobs in unconfined dispatcher
                playback.seek(10_000)
            } finally {
                playback.release()
            }
        }

    @Test
    fun `pruning stale pending jobs does not throw ConcurrentModificationException when cue becomes stale`() =
        runTest {
            val context = mockk<Context>()
            every { context.applicationContext } returns context
            val player = mockk<ExoPlayer>(relaxed = true)
            val audioDeferred = CompletableDeferred<ByteArray>()
            var currentPos = 1_000L
            val playback = EdgeLektorPlayback(
                context = context,
                onSpeechStart = {},
                onSpeechEnd = {},
                nativePosition = { currentPos },
                scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined),
                synthesize = { _, _ -> audioDeferred.await() },
                playerFactory = { player },
                prepareAudio = { _, _ -> },
            )
            try {
                // Provide more than PREFETCH_CUES (8) so older pending jobs can fall out of window or be pruned
                val cues = (0..10).map { i ->
                    SubtitleCue(i, (i * 1000).toLong(), ((i + 1) * 1000).toLong(), "Cue $i")
                }
                playback.setCues(cues)
                playback.setEnabled(true)
                playback.update(0L, true)
                // Changing cues or disabling/enabling triggers cancelPlayback and pruning
                playback.setEnabled(false)
            } finally {
                playback.release()
            }
        }

    @Test
    fun `setCues filters out blank cues and does not request synthesis`() = runTest {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val player = mockk<ExoPlayer>(relaxed = true)
        val synthesized = mutableListOf<String>()
        val playback = EdgeLektorPlayback(
            context = context,
            onSpeechStart = {},
            onSpeechEnd = {},
            nativePosition = { 1000L },
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            synthesize = { text, _ ->
                synthesized.add(text)
                byteArrayOf(1)
            },
            playerFactory = { player },
            prepareAudio = { _, _ -> },
        )
        try {
            playback.setCues(
                listOf(
                    SubtitleCue(0, 500, 1500, "   "),
                    SubtitleCue(1, 1600, 2500, "Valid cue"),
                    SubtitleCue(2, 2600, 3500, ""),
                ),
            )
            playback.setEnabled(true)
            playback.update(1000L, true)
            runCurrent()
            advanceTimeBy(31)
            runCurrent()
            assertEquals(listOf("Valid cue"), synthesized)
        } finally {
            playback.release()
        }
    }

    @Test
    fun `rescues late quick cue when runway before next cue is sufficient`() = runTest {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val player = mockk<ExoPlayer>(relaxed = true)
        val listener = slot<Player.Listener>()
        every { player.addListener(capture(listener)) } returns Unit
        val prepared = mutableListOf<Int>()
        var posMs = 500L
        val playback = EdgeLektorPlayback(
            context = context,
            onSpeechStart = {},
            onSpeechEnd = {},
            nativePosition = { posMs },
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            synthesize = { text, _ ->
                if (text == "long") byteArrayOf(1) else byteArrayOf(2)
            },
            playerFactory = { player },
            prepareAudio = { _, audio -> prepared.add(audio[0].toInt()) },
        )
        try {
            playback.setCues(
                listOf(
                    SubtitleCue(0, 500, 1_000, "long"),
                    SubtitleCue(1, 1_100, 1_400, "quick"),
                    SubtitleCue(2, 5_000, 7_000, "later"),
                ),
            )
            playback.setEnabled(true)
            playback.update(500L, true)
            runCurrent()
            advanceTimeBy(31)
            runCurrent()
            assertEquals(listOf(1), prepared)

            // Previous cue finishes at 2300ms (past quick cue endMs+800=2200), but next cue is at 5000ms
            posMs = 2_300L
            listener.captured.onPlaybackStateChanged(Player.STATE_ENDED)
            runCurrent()
            assertEquals(listOf(1, 2), prepared)
        } finally {
            playback.release()
        }
    }

    @Test
    fun `seek into the middle of a cue still voices it when synthesis finishes late`() = runTest {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val player = mockk<ExoPlayer>(relaxed = true)
        var posMs = 0L
        val prepared = mutableListOf<Int>()
        val playback = EdgeLektorPlayback(
            context = context,
            onSpeechStart = {},
            onSpeechEnd = {},
            nativePosition = { posMs },
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            synthesize = { text, _ ->
                // Slow synthesis: finishes after the next cue has nearly started.
                delay(1_500)
                byteArrayOf(if (text == "current") 1 else 2)
            },
            playerFactory = { player },
            prepareAudio = { _, audio -> prepared.add(audio[0].toInt()) },
        )
        try {
            playback.setCues(
                listOf(
                    SubtitleCue(0, 1_000, 4_000, "current"),
                    SubtitleCue(1, 4_100, 6_000, "next"),
                ),
            )
            playback.setEnabled(true)
            posMs = 2_500L
            playback.update(posMs, true)
            playback.seek(posMs)
            runCurrent()
            advanceTimeBy(1_600)
            posMs = 4_050L
            runCurrent()
            advanceTimeBy(100)
            runCurrent()

            assertEquals(1, prepared.firstOrNull())
        } finally {
            playback.release()
        }
    }

    @Test
    fun `seek into a gap voices the first upcoming cue`() = runTest {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val player = mockk<ExoPlayer>(relaxed = true)
        var posMs = 0L
        val prepared = mutableListOf<Int>()
        val playback = EdgeLektorPlayback(
            context = context,
            onSpeechStart = {},
            onSpeechEnd = {},
            nativePosition = { posMs },
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            synthesize = { _, _ -> byteArrayOf(7) },
            playerFactory = { player },
            prepareAudio = { _, audio -> prepared.add(audio[0].toInt()) },
        )
        try {
            playback.setCues(
                listOf(
                    SubtitleCue(0, 1_000, 2_000, "old"),
                    SubtitleCue(1, 6_000, 8_000, "upcoming"),
                ),
            )
            playback.setEnabled(true)
            posMs = 3_000L
            playback.update(posMs, true)
            playback.seek(posMs)
            runCurrent()
            posMs = 6_050L
            advanceTimeBy(100)
            runCurrent()

            assertEquals(listOf(7), prepared)
        } finally {
            playback.release()
        }
    }
}
