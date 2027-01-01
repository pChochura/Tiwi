package com.pointlessapps.filman.player.lektor.alignment

import com.pointlessapps.filman.player.lektor.model.SubtitleCue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

data class SpeechTiming(val offsetMs: Int, val fpsScale: Double)

/**
 * Lines subtitles up with the speech that is really heard. While the video plays, the audio tap reports the
 * loudness of the speech band for every 50 ms of media time; the subtitle timing is then slid over it to find
 * the shift where lines and speech coincide. Unlike a reference subtitle, this cannot belong to another
 * release. The web twin lives in web/src/data/api/speechSync.js; keep both in lockstep.
 *
 * The limits below were tuned on full-length films with known subtitle timing.
 *
 * [add] is called on the playback thread, [align] on a background one.
 */
class SpeechSync {
    private val lock = Any()

    /** Loudness in dB by hop of media time; NaN where nothing has been heard. Guarded by [lock]. */
    private var heard = FloatArray(0)
    private var lastHop = -1
    private var addedHops = 0

    private var previous: Estimate? = null

    /** Adds the loudness (dB) of the speech band in the 50 ms around [mediaMs]. */
    fun add(mediaMs: Long, loudnessDb: Float) {
        val hop = mediaMs.floorDiv(HOP_MS.toLong())
        if (hop !in 0 until MAX_HOPS || !loudnessDb.isFinite()) return
        synchronized(lock) {
            val index = hop.toInt()
            if (index >= heard.size) {
                val known = heard
                heard = FloatArray(maxOf(index + 1, known.size * 2, WINDOW_HOPS)) {
                    if (it < known.size) known[it] else Float.NaN
                }
            }
            heard[index] = loudnessDb
            lastHop = index
            addedHops++
        }
    }

    /**
     * The timing that fits the sound heard so far, or null while it is not certain. Meant to be called every
     * 20 seconds or so.
     *
     * @param lines spoken cues in the time of the subtitle file; pass the same list for the same subtitle
     */
    fun align(lines: List<SubtitleCue>, offsetMs: Int, fpsScale: Double): SpeechTiming? {
        val last = previous?.takeIf { it.lines === lines }
        previous = last
        val first: Int
        val window: FloatArray
        val added: Int
        synchronized(lock) {
            added = addedHops
            if (added < MIN_HEARD_HOPS || (last != null && added - last.addedHops < MIN_NEW_HOPS)) return null
            first = max(0, lastHop + 1 - WINDOW_HOPS)
            window = heard.copyOfRange(first, lastHop + 1)
        }
        val input = hear(first, window)
        if (input.hops.size < MIN_HEARD_HOPS) return null
        val found = estimate(input, lines, offsetMs, fpsScale)
        previous = Estimate(lines, added, found)
        val before = last?.found
        if (found == null || before == null) return null
        val agrees = sameRatio(found.fpsScale, before.fpsScale) && abs(found.offsetMs - before.offsetMs) <= AGREEMENT_MS
        return if (agrees) SpeechTiming(found.offsetMs, found.fpsScale) else null
    }

    private class Estimate(val lines: List<SubtitleCue>, val addedHops: Int, val found: Shift?)

    private class Shift(val offsetMs: Int, val fpsScale: Double, val score: Double, val margin: Double)

    /** Heard hops of the window with their loudness relative to the surroundings. */
    private class Heard(
        val first: Int,
        val size: Int,
        val hops: IntArray,
        val values: FloatArray,
        val energy: Double,
    )

    private fun hear(first: Int, window: FloatArray): Heard {
        val size = window.size
        val count = IntArray(size + 1)
        val sum = DoubleArray(size + 1)
        val squares = DoubleArray(size + 1)
        for (i in 0 until size) {
            val value = if (window[i].isNaN()) 0.0 else window[i].toDouble()
            count[i + 1] = count[i] + if (window[i].isNaN()) 0 else 1
            sum[i + 1] = sum[i] + value
            squares[i + 1] = squares[i] + value * value
        }
        val hops = IntArray(count[size])
        val values = FloatArray(count[size])
        var energy = 0.0
        var n = 0
        for (i in 0 until size) {
            if (window[i].isNaN()) continue
            val from = max(0, i - LOCAL_RADIUS_HOPS)
            val to = min(size, i + LOCAL_RADIUS_HOPS)
            val c = count[to] - count[from]
            val mean = (sum[to] - sum[from]) / c
            val variance = max(0.0, (squares[to] - squares[from]) / c - mean * mean)
            hops[n] = i
            values[n] = ((window[i] - mean) / sqrt(variance + NOISE_VARIANCE)).coerceIn(-2.0, 2.0).toFloat()
            energy += values[n] * values[n]
            n++
        }
        return Heard(first, size, hops, values, energy)
    }

    private fun estimate(input: Heard, lines: List<SubtitleCue>, offsetMs: Int, fpsScale: Double): Shift? =
        (listOf(fpsScale) + FPS_RATIOS.filterNot { sameRatio(it, fpsScale) })
            .mapNotNull { ratio ->
                bestShift(input, lines, offsetMs, ratio)?.takeIf { shift ->
                    val nearby = ratio == fpsScale && abs(shift.offsetMs - offsetMs) <= NEARBY_MS
                    shift.margin >= if (nearby) MIN_MARGIN_NEARBY else MIN_MARGIN
                }
            }
            .maxByOrNull { it.score }

    private fun bestShift(input: Heard, lines: List<SubtitleCue>, offsetMs: Int, ratio: Double): Shift? {
        // mask[i + MAX_LAG_HOPS]: whether a line is shown at hop `first + i` with the offset in use.
        val mask = BooleanArray(input.size + 2 * MAX_LAG_HOPS)
        var lineCount = 0
        for (line in lines) {
            val from = ((line.startMs * ratio + offsetMs) / HOP_MS).roundToLong() - input.first
            val to = ((line.endMs * ratio + offsetMs) / HOP_MS).roundToLong() - input.first
            if (to > 0 && from < input.size) lineCount++
            val end = min(mask.size.toLong(), to + MAX_LAG_HOPS)
            for (i in max(0L, from + MAX_LAG_HOPS) until end) mask[i.toInt()] = true
        }
        if (lineCount < MIN_LINES || input.energy <= 0.0) return null

        val minShown = input.hops.size * 0.02
        fun scoreAt(lag: Int): Double {
            var match = 0.0
            var shown = 0
            val shift = MAX_LAG_HOPS - lag
            for (k in input.hops.indices) {
                if (mask[input.hops[k] + shift]) {
                    match += input.values[k]
                    shown++
                }
            }
            return if (shown < minShown) 0.0 else match / sqrt(shown * input.energy)
        }

        var best = Double.NEGATIVE_INFINITY
        var bestLag = 0
        fun consider(lag: Int): Double {
            val score = scoreAt(lag)
            if (score > best) {
                best = score
                bestLag = lag
            }
            return score
        }
        val scores = (-MAX_LAG_HOPS..MAX_LAG_HOPS step COARSE_STEP).map { it to consider(it) }
        val coarseLag = bestLag
        for (d in 1 until COARSE_STEP) {
            if (coarseLag - d >= -MAX_LAG_HOPS) consider(coarseLag - d)
            if (coarseLag + d <= MAX_LAG_HOPS) consider(coarseLag + d)
        }

        val others = scores.filter { (lag, _) -> abs(lag - bestLag) > PEAK_RADIUS_HOPS }.map { it.second }
        val mean = others.average()
        val deviation = sqrt(max(1e-12, others.sumOf { it * it } / others.size - mean * mean))
        return Shift(
            offsetMs = offsetMs + bestLag * HOP_MS,
            fpsScale = ratio,
            score = best,
            margin = (best - others.max()) / deviation,
        )
    }

    private fun sameRatio(a: Double, b: Double) = abs(a - b) < 0.005

    companion object {
        const val HOP_MS = 50

        /** Only the last minutes before the newest sound count, so drift and cuts are followed. */
        private const val WINDOW_HOPS = 7 * 60_000 / HOP_MS
        private const val MIN_HEARD_HOPS = 120_000 / HOP_MS
        private const val MIN_LINES = 8

        /** How far from the timing in use the search goes. */
        private const val MAX_LAG_HOPS = 30_000 / HOP_MS
        private const val COARSE_STEP = 3

        /** Loudness is judged against its surroundings, which removes music, effects and the recording level. */
        private const val LOCAL_RADIUS_HOPS = 2_000 / HOP_MS
        private const val NOISE_VARIANCE = 9.0

        /** Shifts closer than this to the best one belong to the same peak. */
        private const val PEAK_RADIUS_HOPS = 1_000 / HOP_MS

        /** How far the best shift must stand out from every other one, in standard deviations. */
        private const val MIN_MARGIN = 2.5

        /** False peaks are spread over the whole range, so one next to the timing in use needs less evidence. */
        private const val MIN_MARGIN_NEARBY = 1.5
        private const val NEARBY_MS = 2_500

        /** A timing counts only once two estimates, with this much new sound in between, agree on it. */
        private const val MIN_NEW_HOPS = 15_000 / HOP_MS
        private const val AGREEMENT_MS = 300
        private const val MAX_HOPS = 12 * 3_600_000 / HOP_MS
        private val FPS_RATIOS = listOf(1.0, 25.0 / 23.976, 23.976 / 25.0)
    }
}
