package com.pointlessapps.filman.data.search

import com.pointlessapps.filman.data.model.DiscoverParams
import com.pointlessapps.filman.data.model.DiscoverSort
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.TmdbFeed
import java.text.Normalizer
import java.util.Locale

/**
 * A search text read as a description ("świąteczna komedia", "polish crime series from the 90s")
 * instead of a title, as filters for TMDB discover. The web client mirrors this file
 * (describedQuery.js).
 */
data class DescribedQuery(
    val genreIds: List<Int> = emptyList(),
    /** One entry per theme: the ids of the TMDB keywords that mean it. */
    val themes: List<List<Int>> = emptyList(),
    val country: String? = null,
    val mediaType: MediaType? = null,
    val sort: DiscoverSort = DiscoverSort.POPULARITY,
    val fromYear: Int? = null,
    val toYear: Int? = null,
    /** The words no concept covers, in order. Not empty: the text is not fully understood. */
    val unknown: String = "",
) {
    /** A year, a type or an order alone ("1917", "best movies") does not describe anything. */
    val isDescriptive: Boolean get() = genreIds.isNotEmpty() || themes.isNotEmpty() || country != null

    /** Discover feeds for movies and series, or only the kind the text asks for. */
    fun feeds(today: String): List<TmdbFeed.Discover> = MediaType.entries
        .filter { mediaType == null || it == mediaType }
        .map { TmdbFeed.Discover(it, params(it, today)) }

    private fun params(type: MediaType, today: String): DiscoverParams {
        val isTv = type == MediaType.TV
        // Series have no horror, romance and similar genres on TMDB, only keywords.
        val (asThemes, asGenres) = genreIds.partition { isTv && it in TV_GENRE_THEMES }
        val allThemes = themes + asThemes.map { listOf(TV_GENRE_THEMES.getValue(it)) }
        return DiscoverParams(
            withGenres = asGenres
                .map { if (isTv) TV_GENRES[it] ?: it else it }
                .distinct().joinToString(",").ifEmpty { null },
            // TMDB cannot mix "any of" and "all of": several themes use the main keyword of each.
            withKeywords = (allThemes.singleOrNull()?.joinToString("|") ?: allThemes.joinToString(",") { "${it.first()}" })
                .ifEmpty { null },
            withOriginCountry = country,
            dateGte = fromYear?.let { "$it-01-01" },
            dateLte = toYear?.let { "$it-12-31" } ?: today.takeIf { sort == DiscoverSort.NEWEST },
            sort = sort,
            voteCountGte = when {
                sort == DiscoverSort.RATING -> 100
                isTv -> null
                else -> 10
            },
        )
    }

    companion object {
        private const val KEYWORD_HORROR = 315058
        private const val KEYWORD_THRILLER = 316362
        private const val KEYWORD_ROMANCE = 9840
        private const val KEYWORD_HISTORY = 282633
        private const val KEYWORD_MUSICAL = 4344
        private val TV_GENRE_THEMES = mapOf(
            27 to KEYWORD_HORROR,
            53 to KEYWORD_THRILLER,
            10749 to KEYWORD_ROMANCE,
            36 to KEYWORD_HISTORY,
            10402 to KEYWORD_MUSICAL,
        )
        private val TV_GENRES = mapOf(28 to 10759, 12 to 10759, 878 to 10765, 14 to 10765, 10752 to 10768)
        private val DIACRITICS = Regex("\\p{Mn}+")
        private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")
        private val YEAR = Regex("(19|20)\\d\\d")
        private val DECADE = Regex("(19|20)?(\\d0)")
        private val DECADE_WORD = Regex("(19|20)?(\\d0)s")
        private val DECADE_LEAD = setOf("lata", "lat", "latach")
        private val DECADE_TAIL = setOf("te", "tych", "ych")

        private class Concept(val kind: String, val value: String, val phrase: List<String>) {
            val length = phrase.sumOf { it.length }

            fun matches(words: List<String>, at: Int): Boolean =
                at + phrase.size <= words.size && phrase.withIndex().all { (i, stem) ->
                    val word = words[at + i]
                    if (stem.startsWith('=')) word == stem.drop(1) else word.startsWith(stem)
                }
        }

        private val concepts: List<Concept> by lazy {
            DESCRIBED_QUERY_LEXICON.trim().lines().flatMap { line ->
                val (kind, value) = line.substringBefore(':').split(' ')
                line.substringAfter(':').split(',').map { Concept(kind, value, it.trim().split(' ')) }
            }
        }

        /** Lowercase words without diacritics and punctuation. */
        fun wordsOf(text: String): List<String> =
            Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .replace(DIACRITICS, "")
                .replace('ł', 'l')
                .split(SEPARATORS)
                .filter { it.isNotEmpty() }

        fun parse(text: String): DescribedQuery {
            val words = wordsOf(text)
            var result = DescribedQuery()
            val unknown = mutableListOf<String>()
            var i = 0
            while (i < words.size) {
                val decadeAt = if (words[i] in DECADE_LEAD) i + 1 else i
                val decade = words.getOrNull(decadeAt)?.let {
                    (if (decadeAt > i) DECADE else DECADE_WORD).matchEntire(it)
                }
                if (decade != null) {
                    val (century, years) = decade.destructured
                    val from = (century.ifEmpty { if (years.toInt() < 30) "20" else "19" } + years).toInt()
                    result = result.copy(fromYear = from, toYear = from + 9)
                    i = decadeAt + 1
                    if (words.getOrNull(i) in DECADE_TAIL) i++
                    continue
                }
                if (YEAR.matches(words[i])) {
                    result = result.copy(fromYear = words[i].toInt(), toYear = words[i].toInt())
                    i++
                    continue
                }
                // The longest phrase wins: "psychological thriller" over "thriller".
                val concept = concepts.filter { it.matches(words, i) }
                    .maxWithOrNull(compareBy({ it.phrase.size }, { it.length }))
                if (concept == null) unknown += words[i] else result = result.with(concept)
                i += concept?.phrase?.size ?: 1
            }
            return result.copy(unknown = unknown.joinToString(" "))
        }

        private fun DescribedQuery.with(concept: Concept): DescribedQuery = when (concept.kind) {
            "genre" -> copy(genreIds = (genreIds + concept.value.toInt()).distinct())
            "theme" -> copy(themes = (themes + listOf(concept.value.split('|').map(String::toInt))).distinct())
            "country" -> copy(country = concept.value)
            "type" -> copy(mediaType = MediaType.valueOf(concept.value))
            "sort" -> copy(sort = DiscoverSort.valueOf(concept.value))
            else -> this
        }
    }
}
