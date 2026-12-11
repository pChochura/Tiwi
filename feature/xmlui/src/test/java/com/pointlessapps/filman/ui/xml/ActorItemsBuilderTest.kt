package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.data.model.ActorDetails
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.xml.actor.ActorInput
import com.pointlessapps.filman.ui.xml.actor.buildActorItems
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.isFocusable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActorItemsBuilderTest {
    private val details = ActorDetails(
        name = "Jane",
        avatarUrl = "a",
        birthDate = "1 May 1970",
        birthPlace = null,
        height = "170 cm",
        description = "Bio",
        filmwebRating = null,
        moviesDirector = emptyList(),
        moviesWriter = emptyList(),
        moviesCast = emptyList(),
    )

    private fun input(hasError: Boolean = false) = ActorInput(
        hasError = hasError,
        actorDetails = details,
        descriptionExpanded = true,
        moviesSections = listOf(
            MoviesSection(title = 5, movies = (1..3).map { MoviesGridItem.Single(MovieItem(url = "m$it", titlePl = "M", posterUrl = "p")) }),
        ),
        sectionTitles = listOf("Cast"),
        isLoadingNextPage = false,
        progressMap = emptyMap(),
        topPaddingPx = 20,
        tvShowsBadge = "TV",
    )

    @Test
    fun `actor header comes first with the known facts only`() {
        val info = buildActorItems(input())[1] as ScreenItem.ActorInfo
        assertEquals(listOf("1 May 1970", "170 cm"), info.facts.map { it.label })
        assertTrue(info.descriptionExpanded)
        assertTrue(info.isFocusable())
    }

    @Test
    fun `filmography pages automatically from its last card`() {
        val cards = buildActorItems(input()).filterIsInstance<ScreenItem.GridCard>()
        assertEquals(listOf(null, null, 5), cards.map { it.loadsNextPageOf })
    }

    @Test
    fun `error keeps only the spacer and the error`() {
        assertEquals(listOf(ScreenItem.TopSpacer(20), ScreenItem.Error), buildActorItems(input(hasError = true)))
    }
}
