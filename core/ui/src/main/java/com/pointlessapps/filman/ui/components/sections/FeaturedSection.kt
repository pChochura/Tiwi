package com.pointlessapps.filman.ui.components.sections

import com.pointlessapps.filman.ui.components.quickActionsAnchor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusRequester.Companion.Default
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.local.ProgressManager.Companion.MARK_AS_WATCHED_PROGRESS_THRESHOLD
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.TiwiProgressBar
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.FEATURED
import com.pointlessapps.filman.ui.core.gradientForeground
import com.pointlessapps.filman.ui.core.handleMenuAsLongClick
import com.pointlessapps.filman.ui.core.horizontalBleed
import com.pointlessapps.filman.ui.core.sectionFocusRestorer
import com.pointlessapps.filman.ui.core.selectablePulse
import com.pointlessapps.filman.ui.core.withFocusRestoration
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalFoundationApi::class)
fun LazyGridScope.featuredSection(
    items: List<MovieItem>,
    paddingValues: PaddingValues,
    onItemClicked: (MovieItem) -> Unit,
    onItemLongClicked: (MovieItem) -> Unit,
    progressProvider: () -> Map<String, Float>,
    firstItemFocusRequester: FocusRequester? = null,
) {
    if (items.isEmpty()) return

    item(
        key = "featured_section",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "FeaturedSectionContent",
    ) {
        FeaturedSectionContent(
            items = items,
            paddingValues = paddingValues,
            onItemClicked = onItemClicked,
            onItemLongClicked = onItemLongClicked,
            firstItemFocusRequester = firstItemFocusRequester,
            progressProvider = progressProvider,
            modifier = Modifier.padding(bottom = MaterialTheme.spacing.extraLarge),
        )
    }
}

@Composable
private fun FeaturedSectionContent(
    items: List<MovieItem>,
    paddingValues: PaddingValues,
    onItemClicked: (MovieItem) -> Unit,
    onItemLongClicked: (MovieItem) -> Unit,
    firstItemFocusRequester: FocusRequester?,
    progressProvider: () -> Map<String, Float>,
    modifier: Modifier = Modifier,
) {
    var focusedIndex by rememberSaveable { mutableIntStateOf(0) }
    var sectionHasFocus by remember { mutableStateOf(false) }
    val focusRequesters = remember(items) { items.map { FocusRequester() } }

    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(focusedIndex, items.size) {
        if (items.isNotEmpty()) {
            while (true) {
                delay(10.seconds)
                focusedIndex = (focusedIndex + 1) % items.size
            }
        }
    }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalBleed(MaterialTheme.spacing.extraLarge)
                .height(LocalWindowInfo.current.containerDpSize.height * 0.9f)
                .bringIntoViewRequester(bringIntoViewRequester)
                .onFocusChanged { sectionHasFocus = it.hasFocus }
                .focusGroup()
                .sectionFocusRestorer(FEATURED.prefix, focusRequesters.firstOrNull() ?: Default),
    ) {
        FeaturedSectionCarousel(
            items = items,
            paddingValues =
                paddingValues.plus(
                    PaddingValues(bottom = itemRowHeight),
                ),
            focusedIndexProvider = { focusedIndex },
        )

        FeaturedSectionItems(
            items = items,
            focusRequesters = focusRequesters,
            focusedIndexProvider = { focusedIndex },
            sectionHasFocusProvider = { sectionHasFocus },
            onItemFocused = {
                focusedIndex = it
                coroutineScope.launch {
                    bringIntoViewRequester.bringIntoView()
                }
            },
            onItemClicked = { onItemClicked(items[it]) },
            onItemLongClicked = { onItemLongClicked(items[it]) },
            firstItemFocusRequester = firstItemFocusRequester,
            progressProvider = progressProvider,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .heightIn(max = itemRowHeight),
        )
    }
}

@Composable
private fun FeaturedSectionCarousel(
    items: List<MovieItem>,
    paddingValues: PaddingValues,
    focusedIndexProvider: () -> Int,
) {
    AnimatedContent(
        modifier = Modifier.fillMaxSize(),
        targetState = focusedIndexProvider(),
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "FeaturedCarouselTransition",
    ) { index ->
        val currentItem = items.getOrNull(index) ?: return@AnimatedContent

        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model =
                    ImageRequest
                        .Builder(LocalContext.current)
                        .data(currentItem.backgroundUrl)
                        .size(800)
                        .build(),
                contentDescription = currentItem.titlePl,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.9f)
                        .gradientForeground(),
            )

            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            top = paddingValues.calculateTopPadding(),
                            bottom = paddingValues.calculateBottomPadding(),
                        )
                        .padding(bottom = MaterialTheme.spacing.large)
                        .padding(horizontal = MaterialTheme.spacing.extraLarge)
                        .fillMaxWidth(0.6f),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
            ) {
                if (!currentItem.logoUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = currentItem.logoUrl,
                        contentDescription = currentItem.titlePl,
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 96.dp),
                    )
                } else {
                    Text(
                        text = currentItem.titlePl,
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                currentItem.certification?.takeIf { it.isNotBlank() }?.let { certification ->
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

                Text(
                    modifier = Modifier.weight(1f, fill = false),
                    text = currentItem.description,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeaturedSectionItems(
    items: List<MovieItem>,
    focusRequesters: List<FocusRequester>,
    focusedIndexProvider: () -> Int,
    sectionHasFocusProvider: () -> Boolean,
    onItemFocused: (index: Int) -> Unit,
    onItemClicked: (index: Int) -> Unit,
    onItemLongClicked: (index: Int) -> Unit,
    firstItemFocusRequester: FocusRequester?,
    progressProvider: () -> Map<String, Float>,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val bringIntoViewSpec = LocalBringIntoViewSpec.current
    val itemWidthPx = with(LocalDensity.current) { itemWidth.roundToPx() }
    val spaceWidthPx = with(LocalDensity.current) { MaterialTheme.spacing.large.roundToPx() }
    val startPaddingPx = with(LocalDensity.current) { MaterialTheme.spacing.extraLarge.roundToPx() }
    val listWidth = remember { mutableIntStateOf(0) }

    LaunchedEffect(focusRequesters) {
        snapshotFlow(focusedIndexProvider).collectLatest { focusedIndex ->
            if (sectionHasFocusProvider()) {
                focusRequesters.getOrNull(focusedIndex)?.requestFocus()
            } else if (listWidth.intValue > 0) {
                val itemStartPx = startPaddingPx + focusedIndex * (itemWidthPx + spaceWidthPx)
                val offsetInViewport = itemStartPx - scrollState.value
                val scrollDistance =
                    bringIntoViewSpec.calculateScrollDistance(
                        offset = offsetInViewport.toFloat(),
                        size = itemWidthPx.toFloat(),
                        containerSize = listWidth.intValue.toFloat(),
                    )
                scrollState.animateScrollTo(scrollState.value + scrollDistance.toInt())
            }
        }
    }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = MaterialTheme.spacing.small)
                .onGloballyPositioned { listWidth.intValue = it.size.width }
                .horizontalScroll(scrollState)
                .padding(horizontal = MaterialTheme.spacing.extraLarge)
                .focusProperties {
                    onEnter = { focusRequesters.getOrNull(focusedIndexProvider())?.requestFocus() }
                }
                .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.large),
        verticalAlignment = Alignment.Bottom,
    ) {
        items.forEachIndexed { index, item ->
            key(item.url) {
                val itemContent =
                    remember(item) {
                        movableContentOf { modifier: Modifier ->
                            FeaturedSectionItem(
                                item = item,
                                progressProvider = remember(progressProvider, item.url) { { progressProvider()[item.url] } },
                                onFocused = { onItemFocused(index) },
                                onClicked = { onItemClicked(index) },
                                onLongClicked = { onItemLongClicked(index) },
                                modifier = modifier,
                            )
                        }
                    }
                itemContent(
                    Modifier
                        .focusRequester(focusRequesters[index])
                        .let {
                            if (index == 0 && firstItemFocusRequester != null) {
                                it.focusRequester(firstItemFocusRequester)
                            } else {
                                it
                            }
                        }
                        .withFocusRestoration("${FEATURED.prefix}${item.url}")
                        .focusProperties {
                            if (index == 0) {
                                left = focusRequesters.last()
                            }

                            if (index == items.lastIndex) {
                                right = focusRequesters.first()
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun FeaturedSectionItem(
    item: MovieItem,
    progressProvider: () -> Float?,
    onFocused: () -> Unit,
    onClicked: () -> Unit,
    onLongClicked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    // 0 = no overlay, 1 = in progress, 2 = watched. Only this discrete value is read in composition.
    val overlayState by remember(progressProvider) {
        derivedStateOf {
            val progress = progressProvider()
            when {
                progress == null -> 0
                progress < MARK_AS_WATCHED_PROGRESS_THRESHOLD -> 1
                else -> 2
            }
        }
    }
    val context = LocalContext.current
    val imageRequest = remember(context, item.posterUrl) {
        ImageRequest
            .Builder(context)
            .data(item.posterUrl)
            .size(200)
            .crossfade(false)
            .build()
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            modifier
                .onFocusChanged { if (it.hasFocus) onFocused() }
                .width(IntrinsicSize.Min)
                .selectablePulse(
                    interactionSource = interactionSource,
                    focusedScale = 1.1f,
                    pressedScale = 1f,
                    borderWidth = null,
                )
                .quickActionsAnchor()
                .handleMenuAsLongClick(onLongClicked)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClicked,
                    onLongClick = onLongClicked,
                ),
    ) {
        Box(
            modifier =
                Modifier
                    .width(itemWidth)
                    .weight(1f)
                    .selectablePulse(
                        interactionSource = interactionSource,
                        shape = MaterialTheme.shapes.medium,
                        focusedScale = 1f,
                        pressedScale = 1f,
                    )
                    .clip(MaterialTheme.shapes.medium),
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = item.titlePl,
                contentScale = ContentScale.Crop,
            )

            (item.tiwiRating ?: item.filmanRating)?.let { rating ->
                Row(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(MaterialTheme.spacing.small)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f))
                            .padding(
                                horizontal = MaterialTheme.spacing.extraSmall,
                                vertical = MaterialTheme.spacing.extraSmall / 2,
                            ),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall / 2),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        modifier = Modifier.size(16.dp),
                        painter = painterResource(R.drawable.ic_star),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                    )

                    Text(
                        text = "%.1f".format(rating.normalizedScore),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                    )
                }
            }

            if (overlayState == 1) {
                TiwiProgressBar(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomStart),
                    progressProvider = { progressProvider() ?: 0f },
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    progressColor = MaterialTheme.colorScheme.primary,
                )
            }

            if (overlayState == 2) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background.copy(0.7f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.common_watched),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        Text(
            modifier = Modifier.fillMaxWidth(),
            text = item.titlePl,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private val itemWidth = 100.dp
private val itemRowHeight = 160.dp
