package com.pointlessapps.filman.player.lektor.parser

import com.pointlessapps.filman.player.lektor.model.SubtitleCue
import com.pointlessapps.filman.player.lektor.normalizer.PolishNormalizationMode
import com.pointlessapps.filman.player.lektor.normalizer.PolishNormalizationOptions
import org.junit.Assert.assertEquals
import org.junit.Test

class LektorSentenceGrouperTest {
    private fun cue(index: Int, start: Long, end: Long, text: String) =
        SubtitleCue(index, start, end, text)

    @Test
    fun `combines split sentences into one timed utterance`() {
        val result = LektorSentenceGrouper.group(
            listOf(
                cue(1, 1_000, 2_000, "Kiedy wrócę"),
                cue(2, 2_200, 3_000, "do domu,"),
                cue(3, 3_100, 4_000, "porozmawiamy."),
                cue(4, 4_100, 5_000, "Dobrze?"),
            ),
        )
        assertEquals(
            listOf(
                cue(1, 1_000, 4_000, "Kiedy wrócę do domu, porozmawiamy."),
                cue(2, 4_100, 5_000, "Dobrze?"),
            ),
            result,
        )
    }

    @Test
    fun `handles srt formatting normalization and quoted endings`() {
        val raw = """
            1
            00:00:01,000 --> 00:00:02,000
            <i>To jest np.</i>

            2
            00:00:02,100 --> 00:00:03,000
            "przykład".

            3
            00:00:03,100 --> 00:00:04,000
            Następne zdanie!
        """.trimIndent()
        val result = LektorSentenceGrouper.group(SrtParser.parse(raw, normalizePolish = false))
        assertEquals(2, result.size)
        assertEquals("To jest na przykład \"przykład\".", result[0].text)
        assertEquals(3_000L, result[0].endMs)
        assertEquals("Następne zdanie!", result[1].text)
    }

    @Test
    fun `does not join separate dialogue speakers or long gaps`() {
        val result = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "- Nie wiem"),
                cue(2, 1_100, 2_000, "<i>- Ja też nie</i>"),
                cue(3, 4_000, 5_000, "Może później"),
            ),
        )
        assertEquals(listOf("Nie wiem", "Ja też nie", "Może później"), result.map { it.text })
    }

    @Test
    fun `silence and sound effects break a group`() {
        val result = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "Czekaj"),
                cue(2, 1_000, 1_200, "[muzyka]"),
                cue(3, 1_300, 2_000, "Wracaj"),
            ),
        )
        assertEquals(listOf("Czekaj", "Wracaj"), result.map { it.text })
    }

    @Test
    fun `ellipsis and overlapping cues continue within bounded group`() {
        val result = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 2_000, "Jeżeli..."),
                cue(2, 1_900, 2_500, "to prawda,"),
                cue(3, 2_400, 3_000, "chodźmy."),
            ),
        )
        assertEquals(listOf(cue(1, 0, 3_000, "Jeżeli... to prawda, chodźmy.")), result)
    }

    @Test
    fun `unterminated subtitles are bounded and retain final fragment`() {
        val cues = (0..9).map { cue(it + 1, it * 1_000L, it * 1_000L + 900, "słowo") }
        val result = LektorSentenceGrouper.group(cues)
        assertEquals(2, result.size)
        assertEquals(8, result[0].text.split(" ").size)
        assertEquals(2, result[1].text.split(" ").size)
        assertEquals(7_900L, result[0].endMs)
        assertEquals(8_000L, result[1].startMs)
    }

    @Test
    fun `duration and text limits keep long unpunctuated passages bounded`() {
        val durationLimited = LektorSentenceGrouper.group(
            listOf(cue(1, 0, 10_000, "Początek"), cue(2, 10_000, 20_001, "koniec")),
        )
        assertEquals(2, durationLimited.size)
        val lengthLimited = LektorSentenceGrouper.group(
            listOf(cue(1, 0, 1_000, "a".repeat(599)), cue(2, 1_000, 2_000, "b")),
        )
        assertEquals(2, lengthLimited.size)
    }

    @Test
    fun `sentence ending with closing quotation stays separate`() {
        val result = LektorSentenceGrouper.group(
            listOf(cue(1, 0, 1_000, "„Dobrze!”"), cue(2, 1_000, 2_000, "Następne")),
        )
        assertEquals(2, result.size)
    }

    @Test
    fun `neural mode cleans paired continuation ellipses and breaks on long hesitation`() {
        val neural = PolishNormalizationOptions(mode = PolishNormalizationMode.NEURAL)
        val paired = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "Kiedy wrócę..."),
                cue(2, 1_200, 2_200, "...do domu"),
            ),
            neural,
        )
        assertEquals(listOf("Kiedy wrócę do domu."), paired.map { it.text })

        val hesitation = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "Nie wiem..."),
                cue(2, 1_600, 3_000, "Chyba muszę iść."),
            ),
            neural,
        )
        assertEquals(listOf("Nie wiem...", "Chyba muszę iść."), hesitation.map { it.text })
    }

    @Test
    fun `neural mode inserts clause commas merges rapid micro-cues and isolates multi-speaker cues`() {
        val neural = PolishNormalizationOptions(mode = PolishNormalizationMode.NEURAL)
        val clauseComma = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "Kiedy tam dotarliśmy"),
                cue(2, 1_450, 2_500, "nikogo już nie było"),
            ),
            neural,
        )
        assertEquals(
            listOf("Kiedy tam dotarliśmy, nikogo już nie było."),
            clauseComma.map { it.text },
        )

        val conjComma = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "Wiedziałem"),
                cue(2, 1_100, 2_000, "że tak będzie"),
            ),
            neural,
        )
        assertEquals(listOf("Wiedziałem, że tak będzie."), conjComma.map { it.text })

        val microMerged = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "Stój."),
                cue(2, 1_100, 2_200, "Nie ruszaj się."),
            ),
            neural,
        )
        assertEquals(listOf("Stój. Nie ruszaj się."), microMerged.map { it.text })

        val multiSpeaker = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "Poczekaj chwilę\n- Nie mam czasu"),
                cue(2, 1_100, 2_000, "Zaczekaj!"),
            ),
            neural,
        )
        assertEquals(2, multiSpeaker.size)
        assertEquals("Poczekaj chwilę.\nNie mam czasu.", multiSpeaker[0].text)
        assertEquals("Zaczekaj!", multiSpeaker[1].text)
    }

    @Test
    fun `neural mode uses tighter 750ms max gap for unpunctuated cues`() {
        val neural = PolishNormalizationOptions(mode = PolishNormalizationMode.NEURAL)
        val result = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "Pierwsza część"),
                cue(2, 1_900, 2_800, "druga część"),
            ),
            neural,
        )
        assertEquals(listOf("Pierwsza część.", "druga część."), result.map { it.text })
    }

    @Test
    fun `ignores cues that reduce to blank or whitespace`() {
        val result = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "[Muzyka]"),
                cue(2, 1_200, 2_000, "Dzień dobry."),
                cue(3, 2_500, 3_000, "   "),
                cue(4, 3_200, 4_000, "(śmiech)"),
            ),
        )
        assertEquals(listOf("Dzień dobry."), result.map { it.text })
    }

    @Test
    fun `ignores punctuation-only ellipsis cues so following dialogue keeps its own startMs`() {
        val result = LektorSentenceGrouper.group(
            listOf(
                cue(1, 10_000, 12_000, "..."),
                cue(2, 12_000, 14_000, "…"),
                cue(3, 14_000, 17_000, "Przepraszam."),
            ),
        )
        assertEquals(listOf(cue(1, 14_000, 17_000, "Przepraszam.")), result)
    }

    @Test
    fun `neural mode merges dense independent sentences within fit budget`() {
        val neural = PolishNormalizationOptions(mode = PolishNormalizationMode.NEURAL)
        val denseBurst = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_200, "Gdzie oni są?"),
                cue(2, 1_550, 2_900, "Nie mam pojęcia."),
                cue(3, 3_250, 4_800, "Musimy ich znaleźć!"),
            ),
            neural,
        )
        assertEquals(
            listOf("Gdzie oni są? Nie mam pojęcia. Musimy ich znaleźć!"),
            denseBurst.map { it.text },
        )

        val overflowBurst = LektorSentenceGrouper.group(
            listOf(
                cue(1, 0, 1_000, "To bardzo długie zdanie, które zajmuje dużo czasu."),
                cue(
                    2,
                    1_100,
                    2_000,
                    "A to kolejne bardzo długie zdanie, które nie zmieści się razem.",
                ),
            ),
            neural,
        )
        assertEquals(2, overflowBurst.size)
    }
}
