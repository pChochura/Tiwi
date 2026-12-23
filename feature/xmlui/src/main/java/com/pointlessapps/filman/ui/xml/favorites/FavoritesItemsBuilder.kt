package com.pointlessapps.filman.ui.xml.favorites

import com.pointlessapps.filman.data.follow.FollowedPerson
import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.addGridSection

internal data class FavoritesTexts(
    val title: String,
    val empty: String,
    val tvShowsBadge: String,
    val following: String = "",
)

/** The followed people (when there are any), then one titled section or the empty message. */
internal fun buildFavoritesItems(
    favorites: List<MoviesGridItem>,
    progressMap: Map<String, Float>,
    texts: FavoritesTexts,
    topPaddingPx: Int,
    followedPeople: List<FollowedPerson> = emptyList(),
): List<ScreenItem> = buildList {
    add(ScreenItem.TopSpacer(topPaddingPx))
    if (followedPeople.isNotEmpty()) add(followedPeopleRow(followedPeople, texts.following))
    if (favorites.isEmpty()) {
        add(ScreenItem.Empty(key = "empty_favorites", message = texts.empty))
    } else {
        addGridSection(GridSectionSpec(title = texts.title, movies = favorites), progressMap, texts.tvShowsBadge)
    }
}

private fun followedPeopleRow(people: List<FollowedPerson>, title: String) = ScreenItem.ActorsRow(
    key = "followed_people",
    title = title,
    cards = people.map { person ->
        CardUi(
            key = person.id,
            focusKey = "followed_person_${person.id}",
            title = person.name,
            imageUrl = person.photoUrl,
            aspect = 2f / 3f,
            source = CardSource.ACTOR,
            payload = ActorInfo(ActorRole.UNKNOWN, person.name, person.photoUrl, person.id),
        )
    },
)
