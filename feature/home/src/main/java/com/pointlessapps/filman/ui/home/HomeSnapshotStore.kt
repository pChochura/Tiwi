package com.pointlessapps.filman.ui.home

import androidx.annotation.StringRes
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The fixed Home rows, in display order. Snapshots store the slot instead of the string resource
 * id, because resource ids change between app builds.
 */
enum class HomeSlot(@StringRes val titleRes: Int) {
    FOR_YOU(R.string.home_for_you),
    TRENDING_TODAY(R.string.home_trending_today),
    RECOMMENDED(R.string.home_recommended),
    TRENDING_SERIES(R.string.home_trending_series),
}

@Serializable
data class HomeSnapshotSection(
    val slot: HomeSlot,
    val movies: List<MovieItem>,
    val feed: TmdbFeed? = null,
    val page: Int = 1,
    val hasMore: Boolean = false,
)

@Serializable
data class HomeSnapshot(
    val version: Int = HomeSnapshotStore.VERSION,
    val language: String,
    val savedAtMs: Long,
    val hero: List<MovieItem>,
    val sections: List<HomeSnapshotSection>,
)

fun MoviesSection.toSnapshotSection(slot: HomeSlot) = HomeSnapshotSection(
    slot = slot,
    movies = movies.map { it.movieItem },
    feed = feed,
    page = page,
    hasMore = hasMore,
)

fun HomeSnapshotSection.toMoviesSection() = MoviesSection(
    title = slot.titleRes,
    movies = movies.map(MoviesGridItem::Single),
    feed = feed,
    page = page,
    hasMore = hasMore,
)

/**
 * Persists the last successfully loaded Home rows (hero + fixed sections) as one JSON file so the
 * next launch can show them before the network answers.
 *
 * A snapshot is ignored when its format [VERSION] or language differs, or when the file is
 * unreadable. Writes are atomic (temp file + rename) and capped at [maxBytes]; oversized
 * snapshots are trimmed row by row, and dropped when they still do not fit.
 */
class HomeSnapshotStore(
    private val file: File,
    private val maxBytes: Int = MAX_BYTES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun save(language: String, hero: List<MovieItem>, sections: List<HomeSnapshotSection>) {
        if (language.isBlank() || (hero.isEmpty() && sections.isEmpty())) return
        withContext(ioDispatcher) {
            runCatching {
                var perRow = MAX_ITEMS_PER_ROW
                while (perRow >= MIN_ITEMS_PER_ROW) {
                    val snapshot = HomeSnapshot(
                        language = language,
                        savedAtMs = clock(),
                        hero = hero.take(perRow),
                        sections = sections.map { it.copy(movies = it.movies.take(perRow)) },
                    )
                    val bytes = json.encodeToString(HomeSnapshot.serializer(), snapshot)
                        .toByteArray()
                    if (bytes.size <= maxBytes) {
                        file.parentFile?.mkdirs()
                        val tmp = File(file.parentFile, file.name + ".tmp")
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(file)) {
                            file.delete()
                            tmp.renameTo(file)
                        }
                        return@runCatching
                    }
                    perRow /= 2
                }
            }
        }
    }

    /** The stored snapshot for [language], or null when missing, stale-format or unreadable. */
    suspend fun load(language: String): HomeSnapshot? = withContext(ioDispatcher) {
        if (language.isBlank() || !file.isFile || file.length() > maxBytes) return@withContext null
        runCatching {
            json.decodeFromString(HomeSnapshot.serializer(), file.readText())
        }.getOrNull()?.takeIf { it.version == VERSION && it.language == language }
    }

    companion object {
        const val VERSION = 1
        const val MAX_BYTES = 768 * 1024
        private const val MAX_ITEMS_PER_ROW = 30
        private const val MIN_ITEMS_PER_ROW = 4
    }
}
