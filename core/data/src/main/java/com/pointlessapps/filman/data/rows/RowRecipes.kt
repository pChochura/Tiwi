package com.pointlessapps.filman.data.rows

import com.pointlessapps.filman.data.api.tmdb.NamedId
import com.pointlessapps.filman.data.api.tmdb.TmdbLocaleProvider
import com.pointlessapps.filman.data.model.DiscoverParams
import com.pointlessapps.filman.data.model.DiscoverSort
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import kotlin.random.Random

enum class RowScope { HOME, MOVIES, TV, KIDS }

/** One sampled title of the user's library, with the data loaded through append_to_response. */
data class ProfileEntry(
    val key: String,
    val isTvShow: Boolean,
    val title: String,
    val keywords: List<NamedId>,
    val directors: List<NamedId>,
    val cast: List<NamedId>,
    val recommendations: List<MovieItem>,
    val similar: List<MovieItem>,
)

data class TasteProfile(val entries: List<ProfileEntry> = emptyList())

data class RowContext(
    val scope: RowScope,
    val movieGenres: Map<Int, String> = emptyMap(),
    val tvGenres: Map<Int, String> = emptyMap(),
    val profile: TasteProfile = TasteProfile(),
)

/**
 * Describes one generated row. [titleKey] is the name of a string resource (without the R prefix)
 * so the data layer stays free of Android resources.
 */
data class RowRecipe(
    val kind: String,
    val mediaType: MediaType,
    val signature: String,
    val titleKey: String,
    val titleArgs: List<String>,
    val feed: TmdbFeed.Discover?,
    val page: Int,
    val staticItems: List<MovieItem>? = null,
)

private data class KindWeight(val kind: String, val weight: Double)
private data class Studio(val id: Int, val name: String)
private data class Keyword(val id: Int, val titleKey: String)

object RowRecipes {
    private val genreMapper = TmdbLocaleProvider()

    private val MOVIE_GENRES =
        listOf(28, 12, 16, 35, 80, 99, 18, 10751, 14, 36, 27, 10402, 9648, 10749, 878, 53, 10752, 37)
    private val TV_GENRES = listOf(10759, 16, 35, 80, 99, 18, 10751, 9648, 10765, 10768, 37)
    private val KIDS_MOVIE_GENRES = listOf(16, 10751, 12, 14, 35)
    private val DECADES = listOf(1970, 1980, 1990, 2000, 2010, 2020)
    private val KIDS_DECADES = listOf(1980, 1990, 2000, 2010, 2020)
    private const val KIDS_TV_GENRE = 10762

    private val STUDIOS = listOf(
        Studio(41077, "A24"),
        Studio(420, "Marvel Studios"),
        Studio(3, "Pixar"),
        Studio(2, "Walt Disney Pictures"),
        Studio(521, "DreamWorks Animation"),
        Studio(10342, "Studio Ghibli"),
        Studio(3172, "Blumhouse"),
        Studio(1632, "Lionsgate"),
        Studio(174, "Warner Bros."),
        Studio(33, "Universal Pictures"),
        Studio(4, "Paramount Pictures"),
        Studio(5, "Columbia Pictures"),
    )
    private val KIDS_STUDIOS = listOf(
        Studio(2, "Walt Disney Pictures"),
        Studio(3, "Pixar"),
        Studio(521, "DreamWorks Animation"),
        Studio(10342, "Studio Ghibli"),
        Studio(6704, "Illumination"),
        Studio(9383, "Blue Sky Studios"),
        Studio(2785, "Warner Animation"),
    )

    // Verified TMDB keyword ids.
    private val KEYWORDS = listOf(
        Keyword(9715, "row_kw_superhero"),
        Keyword(4565, "row_kw_dystopia"),
        Keyword(12377, "row_kw_zombie"),
        Keyword(9882, "row_kw_space"),
        Keyword(4344, "row_kw_musical"),
        Keyword(9799, "row_kw_romcom"),
        Keyword(9748, "row_kw_revenge"),
        Keyword(9672, "row_kw_true_story"),
        Keyword(818, "row_kw_based_on_book"),
        Keyword(10714, "row_kw_serial_killer"),
    )

    private val GENERIC_KINDS = listOf(
        KindWeight("genre_best", 3.0),
        KindWeight("genre_popular", 2.0),
        KindWeight("genre_decade", 3.0),
        KindWeight("decade_best", 2.0),
        KindWeight("hidden_gems", 3.0),
        KindWeight("studio", 1.5),
        KindWeight("keyword", 2.0),
    )
    private val PERSONAL_KINDS = listOf(
        KindWeight("because", 3.0),
        KindWeight("director", 2.0),
        KindWeight("actor", 2.0),
        KindWeight("profile_keyword", 2.0),
    )

    private fun availableKinds(ctx: RowContext): List<KindWeight> {
        val generic = GENERIC_KINDS.filter { !(ctx.scope == RowScope.KIDS && it.kind == "keyword") }
        val hasProfile = ctx.scope != RowScope.KIDS && ctx.profile.entries.isNotEmpty()
        if (!hasProfile) return generic
        // People based discovery only works for movies (TV discover has no people filter).
        val personal = PERSONAL_KINDS.filter {
            !(ctx.scope == RowScope.TV && (it.kind == "director" || it.kind == "actor"))
        }
        return generic + personal
    }

    private fun pickWeighted(items: List<KindWeight>, rng: Random, exclude: String?): String {
        val pool = items.filter { it.kind != exclude }.ifEmpty { items }
        var roll = rng.nextDouble() * pool.sumOf { it.weight }
        for (item in pool) {
            roll -= item.weight
            if (roll <= 0) return item.kind
        }
        return pool.last().kind
    }

    /** Builds one recipe, or null when the chosen kind cannot be built (the caller retries). */
    fun makeRecipe(ctx: RowContext, rng: Random, previousKind: String?): RowRecipe? {
        val kind = pickWeighted(availableKinds(ctx), rng, previousKind)
        val recipe = if (PERSONAL_KINDS.any { it.kind == kind }) {
            makePersonal(kind, ctx, rng)
        } else {
            makeGeneric(kind, ctx, rng)
        } ?: return null
        if (ctx.scope == RowScope.MOVIES && recipe.mediaType != MediaType.MOVIE) return null
        if (ctx.scope == RowScope.TV && recipe.mediaType != MediaType.TV) return null
        return recipe
    }

    private fun pickMediaType(ctx: RowContext, rng: Random): MediaType = when (ctx.scope) {
        RowScope.MOVIES -> MediaType.MOVIE
        RowScope.TV -> MediaType.TV
        RowScope.KIDS -> if (rng.nextDouble() < 0.65) MediaType.MOVIE else MediaType.TV
        RowScope.HOME -> if (rng.nextDouble() < 0.5) MediaType.MOVIE else MediaType.TV
    }

    private fun genreParam(id: Int, isTv: Boolean): String =
        if (isTv) genreMapper.mapTvGenreIds(id) else genreMapper.mapMovieGenreIds(id)

    private fun genreName(ctx: RowContext, isTv: Boolean, id: Int): String? =
        (if (isTv) ctx.tvGenres else ctx.movieGenres)[id]

    private fun decadeParams(decade: Int, base: DiscoverParams): DiscoverParams =
        base.copy(dateGte = "$decade-01-01", dateLte = "${decade + 9}-12-31")

    private fun discover(
        kind: String,
        mediaType: MediaType,
        kids: Boolean,
        rng: Random,
        signature: String,
        titleKey: String,
        titleArgs: List<String>,
        params: DiscoverParams,
        maxPage: Int,
    ) = RowRecipe(
        kind = kind,
        mediaType = mediaType,
        signature = signature,
        titleKey = titleKey,
        titleArgs = titleArgs,
        feed = TmdbFeed.Discover(mediaType, params, kids),
        page = rng.randomPage(maxPage),
    )

    private fun makeGeneric(kind: String, ctx: RowContext, rng: Random): RowRecipe? {
        val kids = ctx.scope == RowScope.KIDS
        val mediaType = pickMediaType(ctx, rng)
        val isTv = mediaType == MediaType.TV
        val kidsTv = kids && isTv
        val minVotes = if (isTv) 150 else 300
        val decades = if (kids) KIDS_DECADES else DECADES

        fun pickGenre(): Int? = when {
            kidsTv -> KIDS_TV_GENRE
            kids -> rng.pickOne(KIDS_MOVIE_GENRES)
            else -> rng.pickOne(if (isTv) TV_GENRES else MOVIE_GENRES)
        }

        return when (kind) {
            "genre_best", "genre_popular" -> {
                val genreId = pickGenre() ?: return null
                val name = genreName(ctx, isTv, genreId) ?: return null
                val best = kind == "genre_best"
                discover(
                    kind, mediaType, kids, rng,
                    signature = "$kind:$mediaType:$genreId",
                    titleKey = when {
                        kidsTv -> if (best) "row_kids_tv_best" else "row_kids_tv_popular"
                        best -> "row_best_of_genre"
                        else -> "row_popular_genre"
                    },
                    titleArgs = if (kidsTv) emptyList() else listOf(name),
                    params = DiscoverParams(
                        withGenres = genreParam(genreId, isTv),
                        sort = if (best) DiscoverSort.RATING else DiscoverSort.POPULARITY,
                        voteCountGte = if (best) minVotes else 100,
                    ),
                    maxPage = if (best) 3 else 6,
                )
            }

            "genre_decade" -> {
                val genreId = pickGenre() ?: return null
                val name = genreName(ctx, isTv, genreId) ?: return null
                val decade = rng.pickOne(decades) ?: return null
                discover(
                    kind, mediaType, kids, rng,
                    signature = "$kind:$mediaType:$genreId:$decade",
                    titleKey = if (kidsTv) "row_kids_tv_decade" else "row_genre_decade",
                    titleArgs = if (kidsTv) listOf("$decade") else listOf(name, "$decade"),
                    params = decadeParams(
                        decade,
                        DiscoverParams(
                            withGenres = genreParam(genreId, isTv),
                            sort = DiscoverSort.RATING,
                            voteCountGte = 100,
                        ),
                    ),
                    maxPage = 2,
                )
            }

            "decade_best" -> {
                val decade = rng.pickOne(decades) ?: return null
                discover(
                    kind, mediaType, kids, rng,
                    signature = "$kind:$mediaType:$decade",
                    titleKey = "row_decade_best",
                    titleArgs = listOf("$decade"),
                    params = decadeParams(
                        decade,
                        DiscoverParams(
                            withGenres = if (kids) (if (isTv) "$KIDS_TV_GENRE" else "16|10751") else null,
                            sort = DiscoverSort.RATING,
                            voteCountGte = if (isTv) 200 else 500,
                        ),
                    ),
                    maxPage = 3,
                )
            }

            "hidden_gems" -> {
                val genreId = if (kids || rng.nextDouble() < 0.5) pickGenre() else null
                val name = genreId?.let { genreName(ctx, isTv, it) }
                if (genreId != null && name == null) return null
                discover(
                    kind, mediaType, kids, rng,
                    signature = "$kind:$mediaType:${genreId ?: "any"}",
                    titleKey = when {
                        kidsTv -> "row_kids_tv_gems"
                        name != null -> "row_hidden_gems_genre"
                        else -> "row_hidden_gems"
                    },
                    titleArgs = if (name != null && !kidsTv) listOf(name) else emptyList(),
                    params = DiscoverParams(
                        withGenres = genreId?.let { genreParam(it, isTv) },
                        sort = DiscoverSort.RATING,
                        voteAverageGte = 7.4,
                        voteCountGte = 150,
                        voteCountLte = 2500,
                    ),
                    maxPage = 3,
                )
            }

            "studio" -> {
                if (isTv) return null
                val studio = rng.pickOne(if (kids) KIDS_STUDIOS else STUDIOS) ?: return null
                discover(
                    kind, MediaType.MOVIE, kids, rng,
                    signature = "$kind:${studio.id}",
                    titleKey = "row_from_studio",
                    titleArgs = listOf(studio.name),
                    params = DiscoverParams(
                        withCompanies = "${studio.id}",
                        sort = DiscoverSort.POPULARITY,
                        voteCountGte = 100,
                    ),
                    maxPage = 4,
                )
            }

            "keyword" -> {
                if (kids) return null
                val keyword = rng.pickOne(KEYWORDS) ?: return null
                discover(
                    kind, mediaType, false, rng,
                    signature = "$kind:$mediaType:${keyword.id}",
                    titleKey = keyword.titleKey,
                    titleArgs = emptyList(),
                    params = DiscoverParams(
                        withKeywords = "${keyword.id}",
                        sort = DiscoverSort.POPULARITY,
                        voteCountGte = 100,
                    ),
                    maxPage = 3,
                )
            }

            else -> null
        }
    }

    private fun makePersonal(kind: String, ctx: RowContext, rng: Random): RowRecipe? {
        val entries = ctx.profile.entries
        return when (kind) {
            "because" -> {
                val entry = rng.pickOne(entries.filter { it.recommendations.size + it.similar.size >= 6 })
                    ?: return null
                RowRecipe(
                    kind = kind,
                    mediaType = if (entry.isTvShow) MediaType.TV else MediaType.MOVIE,
                    signature = "$kind:${entry.key}",
                    titleKey = "row_because_you_watched",
                    titleArgs = listOf(entry.title),
                    feed = null,
                    page = 1,
                    staticItems = entry.recommendations + entry.similar,
                )
            }

            "director" -> {
                val entry = rng.pickOne(entries.filter { !it.isTvShow && it.directors.isNotEmpty() })
                    ?: return null
                val person = rng.pickOne(entry.directors) ?: return null
                discover(
                    kind, MediaType.MOVIE, false, rng,
                    signature = "$kind:${person.id}",
                    titleKey = "row_more_from_director",
                    titleArgs = listOf(person.name),
                    params = DiscoverParams(
                        withPeople = "${person.id}",
                        sort = DiscoverSort.POPULARITY,
                        voteCountGte = 50,
                    ),
                    maxPage = 1,
                )
            }

            "actor" -> {
                val entry = rng.pickOne(entries.filter { !it.isTvShow && it.cast.isNotEmpty() })
                    ?: return null
                val person = rng.pickOne(entry.cast) ?: return null
                discover(
                    kind, MediaType.MOVIE, false, rng,
                    signature = "$kind:${person.id}",
                    titleKey = "row_starring",
                    titleArgs = listOf(person.name),
                    params = DiscoverParams(
                        withCast = "${person.id}",
                        sort = DiscoverSort.POPULARITY,
                        voteCountGte = 50,
                    ),
                    maxPage = 1,
                )
            }

            "profile_keyword" -> {
                val entry = rng.pickOne(entries.filter { it.keywords.isNotEmpty() }) ?: return null
                val keyword = rng.pickOne(entry.keywords) ?: return null
                val mediaType = if (entry.isTvShow) MediaType.TV else MediaType.MOVIE
                discover(
                    kind, mediaType, false, rng,
                    signature = "$kind:$mediaType:${keyword.id}",
                    titleKey = "row_like_keyword",
                    titleArgs = listOf(keyword.name),
                    params = DiscoverParams(
                        withKeywords = "${keyword.id}",
                        sort = DiscoverSort.POPULARITY,
                        voteCountGte = 100,
                    ),
                    maxPage = 2,
                )
            }

            else -> null
        }
    }
}
