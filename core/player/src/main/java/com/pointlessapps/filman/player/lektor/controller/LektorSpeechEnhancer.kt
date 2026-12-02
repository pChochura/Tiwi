package com.pointlessapps.filman.player.lektor.controller

import android.media.audiofx.LoudnessEnhancer

/**
 * Applies a subtle speech-presence loudness boost (+3.5 dB) to the lektor audio session
 * so voiceover cuts cleanly through TV movie/dialogue mixes without excessive ducking.
 */
internal class LektorSpeechEnhancer {
    private var enhancer: LoudnessEnhancer? = null
    private var boundSessionId: Int = 0

    fun attach(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        if (boundSessionId == audioSessionId && enhancer != null) return

        release()
        runCatching {
            LoudnessEnhancer(audioSessionId).apply {
                setTargetGain(SPEECH_GAIN_MB)
                enabled = true
            }
        }.onSuccess { created ->
            enhancer = created
            boundSessionId = audioSessionId
        }
    }

    fun release() {
        runCatching { enhancer?.release() }
        enhancer = null
        boundSessionId = 0
    }

    private companion object {
        const val SPEECH_GAIN_MB = 350
    }
}
