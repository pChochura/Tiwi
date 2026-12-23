package com.pointlessapps.filman.ui.xml.actor

import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.model.ActorDetails
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.xml.common.ActorFact
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.addGridSection

internal data class ActorInput(
    val hasError: Boolean,
    val actorDetails: ActorDetails?,
    val descriptionExpanded: Boolean,
    val moviesSections: List<MoviesSection>,
    val sectionTitles: List<String>,
    val isLoadingNextPage: Boolean,
    val progressMap: Map<String, Float>,
    val topPaddingPx: Int,
    val tvShowsBadge: String,
    val isFollowed: Boolean = false,
)

/** Same content as `ActorContent`: the actor header, then the filmography sections (auto paged). */
internal fun buildActorItems(input: ActorInput): List<ScreenItem> = buildList {
    add(ScreenItem.TopSpacer(input.topPaddingPx))
    if (input.hasError) {
        add(ScreenItem.Error)
        return@buildList
    }
    input.actorDetails?.let { add(actorInfo(it, input.descriptionExpanded, input.isFollowed)) }
    input.moviesSections.forEachIndexed { index, section ->
        addGridSection(
            GridSectionSpec(
                title = input.sectionTitles[index],
                movies = section.movies,
                keyId = section.rowId,
                isLoadingNextPage = input.isLoadingNextPage,
                autoPageTitleRes = section.title,
            ),
            input.progressMap,
            input.tvShowsBadge,
        )
    }
}

internal fun actorInfo(details: ActorDetails, descriptionExpanded: Boolean, isFollowed: Boolean) = ScreenItem.ActorInfo(
    name = details.name,
    avatarUrl = details.avatarUrl,
    rating = details.filmwebRating?.normalizedScore,
    facts = listOfNotNull(
        details.birthDate?.let { ActorFact(UiR.drawable.ic_calendar, it) },
        details.birthPlace?.let { ActorFact(UiR.drawable.ic_location, it) },
        details.height?.let { ActorFact(UiR.drawable.ic_height, it) },
    ),
    description = details.description,
    descriptionExpanded = descriptionExpanded,
    isFollowed = isFollowed,
)
