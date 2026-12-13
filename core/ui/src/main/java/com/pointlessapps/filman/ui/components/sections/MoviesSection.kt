package com.pointlessapps.filman.ui.components.sections

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import kotlinx.serialization.Serializable

@Immutable
@Serializable
sealed interface MoviesGridItem {
    val movieItem: MovieItem

    data class Single(
        override val movieItem: MovieItem,
    ) : MoviesGridItem
}

@Immutable
@Serializable
data class MoviesSection(
    @StringRes val title: Int,
    val movies: List<MoviesGridItem>,
    val feed: TmdbFeed? = null,
    val page: Int = 1,
    val hasMore: Boolean = false,
    /** Set for generated (infinite) rows, whose [title] resource is shared between many rows. */
    val rowId: String = "",
    val titleArgs: List<String> = emptyList(),
    /** Optional media label appended to the title ("Movies" / "Series") on screens that mix both. */
    @StringRes val titleSuffix: Int? = null,
)

fun MoviesSection.displayTitle(resources: Resources): String {
    val base = if (titleArgs.isEmpty()) {
        resources.getString(title)
    } else {
        resources.getString(title, *titleArgs.toTypedArray())
    }
    return titleSuffix?.let { "$base · ${resources.getString(it)}" } ?: base
}
