package com.pointlessapps.filman.ui.xml.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection

private const val BACKDROP_COUNT = 4

/**
 * A few random backdrops for the "Surprise me" and mood cards. TMDB has no collage endpoint, so
 * the card blurs these side by side into one mashup. Picked once, when the first titles arrive,
 * and kept (also across navigation), so the background never changes under the user.
 */
@Composable
internal fun rememberPromptBackdrops(featured: List<MovieItem>, sections: List<MoviesSection>): List<String> {
    var backdrops by rememberSaveable(
        stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(featured, sections) {
        if (backdrops.isNotEmpty()) return@LaunchedEffect
        backdrops = (featured + sections.flatMap { section -> section.movies.map { it.movieItem } })
            .mapNotNull { it.backgroundUrl?.takeIf(String::isNotBlank) }
            .distinct()
            .shuffled()
            .take(BACKDROP_COUNT)
    }
    return backdrops
}
