package com.pointlessapps.filman.data.api.extractors

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.decodeBase64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Client-side Byse proof-of-work and AES-GCM playback decoding.
 * Ported from the Filemoon/Byse resolver so a `byseEmbed.url` can be turned
 * into a direct media URL without the API proxy.
 */
internal object ByseCrypto {
    private val initialState = intArrayOf(
        1779033703,
        3144134277L.toInt(),
        1013904242,
        2773480762L.toInt(),
    )
    private val mixMultiplier = 2654435761L.toInt()
    private val finalMultiplier = 2246822519L.toInt()
    private val videoIdPattern = Regex("/(?:e|embed|d)/([a-zA-Z0-9_-]+)", RegexOption.IGNORE_CASE)

    fun extractVideoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return videoIdPattern.find(url)?.groupValues?.getOrNull(1)
    }

    fun solveProofOfWork(nonce: String, difficulty: Int, maxAttempts: Int = 1_000_000): String? {
        require(nonce.isNotEmpty() && nonce.length <= 256) { "Invalid Byse nonce" }
        require(nonce.all { it.code <= 127 }) { "Nonce must be ASCII" }
        require(difficulty in 0..24) { "Invalid Byse difficulty" }
        if (maxAttempts <= 0) return null

        for (candidate in 0 until maxAttempts) {
            val hash = byseHash("$nonce:$candidate")
            if (countLeadingZeros(hash) >= difficulty) return candidate.toString()
        }
        return null
    }

    fun decodePlayback(payload: JsonObject): JsonObject {
        val algorithm = payload.string("algorithm")
        require(algorithm == "AES-GCM" || algorithm == "AES-256-GCM") { "Unsupported Byse encryption" }
        val parts = payload.array("key_parts")
        require(parts != null && parts.size in 1..64) { "Invalid Byse key parts" }

        val version = payload.version()
        val indices = if (
            version != null &&
            version in 1..20 &&
            version <= parts.size &&
            (31 - version) <= parts.size
        ) {
            listOf(version - 1, 30 - version)
        } else {
            parts.indices.toList()
        }

        val key = indices.fold(ByteArray(0)) { acc, index ->
            acc + decodeBase64(parts.stringAt(index))
        }
        if (algorithm == "AES-256-GCM" && key.size != 32) {
            throw IllegalArgumentException("Invalid Byse AES key length: ${key.size}")
        }

        val iv = decodeBase64(payload.string("iv"))
        require(iv.size == 12) { "Invalid Byse IV" }
        val ciphertextAndTag = decodeBase64(payload.string("payload"))
        require(ciphertextAndTag.size >= 16) { "Invalid Byse ciphertext" }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, iv),
        )
        val cleartext = cipher.doFinal(ciphertextAndTag)
        val decoded = kotlinx.serialization.json.Json.parseToJsonElement(cleartext.decodeToString())
        require(decoded is JsonObject) { "Invalid Byse playback" }
        return decoded
    }

    private fun byseHash(input: String): IntArray {
        val state = initialState.copyOf()
        for (ch in input) {
            state[0] = state[0] + (ch.code and 255)
            state[0] = rotate(state[0], 7)
            mix(state)
        }
        repeat(8) { mix(state) }

        val memory = IntArray(512)
        for (index in memory.indices) {
            mix(state)
            memory[index] = state[0] xor state[2]
        }
        repeat(2) {
            for (index in memory.indices) {
                val address = memory[index] and 511
                var value = rotate(memory[index] + memory[address], 13)
                value = value xor imul(memory[(index + 1) and 511], mixMultiplier)
                memory[index] = value
                state[0] = state[0] xor value
                mix(state)
            }
        }

        val result = IntArray(8)
        for (index in result.indices) {
            mix(state)
            var value = state[0]
            for (offset in 0 until 64) {
                val item = memory[index * 64 + offset]
                value = rotate(value + item, 5) xor imul(item, finalMultiplier)
            }
            result[index] = value xor state[2]
        }
        return result
    }

    private fun mix(state: IntArray) {
        state[0] = state[0] + state[1]
        state[3] = rotate(state[3] xor state[0], 16)
        state[2] = state[2] + state[3]
        state[1] = rotate(state[1] xor state[2], 12)
        state[0] = state[0] + state[1]
        state[3] = rotate(state[3] xor state[0], 8)
        state[2] = state[2] + state[3]
        state[1] = rotate(state[1] xor state[2], 7)
    }

    private fun rotate(value: Int, bits: Int): Int = (value shl bits) or (value ushr (32 - bits))

    private fun imul(left: Int, right: Int): Int = (left.toLong() * right.toLong()).toInt()

    private fun countLeadingZeros(hash: IntArray): Int {
        var total = 0
        for (word in hash) {
            total += Integer.numberOfLeadingZeros(word)
            if (word != 0) break
        }
        return total
    }

    private fun decodeBase64(value: String): ByteArray {
        val normalized = buildString {
            append(value.replace('-', '+').replace('_', '/'))
            while (length % 4 != 0) append('=')
        }
        return requireNotNull(normalized.decodeBase64()) { "Invalid Byse base64" }.toByteArray()
    }

    private fun JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonArray.stringAt(index: Int): String = this[index].jsonPrimitive.content

    private fun JsonObject.version(): Int? {
        val element: JsonElement = this["version"] ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        return primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull()
    }
}
