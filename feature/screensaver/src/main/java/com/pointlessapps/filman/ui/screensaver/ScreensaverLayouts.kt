package com.pointlessapps.filman.ui.screensaver

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.PosterSectionMetaInfo
import com.pointlessapps.filman.ui.theme.spacing

private const val HIDE_MS = 700

/** Collapses its content while a trailer plays, so only the title stays on screen. */
@Composable
private fun HiddenDuringTrailer(titleOnly: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = !titleOnly,
        enter = fadeIn(tween(HIDE_MS)) + expandVertically(tween(HIDE_MS)),
        exit = fadeOut(tween(HIDE_MS)) + shrinkVertically(tween(HIDE_MS)),
    ) {
        content()
    }
}

/**
 * Logo or title, age rating, meta line and description of a slide. With [titleOnly] everything
 * but the logo or title folds away.
 */
@Composable
internal fun SlideTextBlock(
    slide: MovieItem,
    modifier: Modifier = Modifier,
    descriptionLines: Int = 3,
    titleOnly: Boolean = false,
) {
    Column(modifier = modifier) {
        if (!slide.logoUrl.isNullOrBlank()) {
            AsyncImage(
                model = slide.logoUrl,
                contentDescription = slide.titlePl,
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 96.dp),
            )
        } else {
            Text(
                text = slide.titlePl,
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        HiddenDuringTrailer(titleOnly) {
            Column(
                modifier = Modifier.padding(top = MaterialTheme.spacing.small),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
            ) {
                slide.certification?.takeIf { it.isNotBlank() }?.let { certification ->
                    Text(
                        text = certification,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                                RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }

                PosterSectionMetaInfo(
                    imdbRating = slide.tiwiRating ?: slide.filmanRating ?: slide.imdbRating,
                    tiwiRating = null,
                    seasonsNumber = null,
                    duration = null,
                    year = slide.year,
                    countries = emptyList(),
                    categories = emptyList(),
                )

                Text(
                    modifier = Modifier.padding(top = MaterialTheme.spacing.small),
                    text = slide.description,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = descriptionLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Poster card on the left, the text block on the right. */
@Composable
internal fun PosterShowcaseContent(
    slide: MovieItem,
    modifier: Modifier = Modifier,
    titleOnly: Boolean = false,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
    ) {
        AnimatedVisibility(
            visible = !titleOnly,
            enter = fadeIn(tween(HIDE_MS)) + expandHorizontally(tween(HIDE_MS)),
            exit = fadeOut(tween(HIDE_MS)) + shrinkHorizontally(tween(HIDE_MS)),
        ) {
            AsyncImage(
                model = slide.posterUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .padding(end = MaterialTheme.spacing.large)
                    .height(POSTER_HEIGHT)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(12.dp)),
            )
        }
        SlideTextBlock(
            slide = slide,
            titleOnly = titleOnly,
            modifier = Modifier
                .weight(1f)
                .padding(bottom = MaterialTheme.spacing.small),
        )
    }
}

/**
 * The leading actors of a cast spotlight slide, stacked vertically on the right side of the
 * screen under a "Starring" label.
 */
@Composable
internal fun CastColumn(
    cast: SpotlightCast,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.large),
    ) {
        Text(
            text = stringResource(R.string.screensaver_starring),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        cast.actors.take(CastSpotlight.MAX_ACTORS).forEach { actor -> ActorSpotlight(actor) }
    }
}

@Composable
private fun ActorSpotlight(actor: SpotlightActor) {
    Column(
        modifier = Modifier.width(ACTOR_WIDTH),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AsyncImage(
            model = actor.photoUrl,
            contentDescription = actor.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(ACTOR_PHOTO_SIZE)
                .clip(CircleShape),
        )
        Spacer(modifier = Modifier.height(MaterialTheme.spacing.small))
        Text(
            text = actor.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        actor.role?.let { role ->
            Text(
                text = role,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val POSTER_HEIGHT = 320.dp
private val ACTOR_PHOTO_SIZE = 96.dp
private val ACTOR_WIDTH = 120.dp
