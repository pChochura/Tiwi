package com.pointlessapps.filman.ui.components.sections

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.ui.core.selectablePulse
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.serialization.Serializable

fun LazyGridScope.tabRowSection(
    items: List<TabRowSectionItem>,
    selectedTabId: Int,
    onTabSelected: (TabRowSectionItem) -> Unit,
) {
    item(
        key = "tab_row_section",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "TabRowSectionContent",
    ) {
        TabRowSectionContent(
            items = items,
            selectedTabId = selectedTabId,
            onTabSelected = onTabSelected,
            modifier = Modifier.padding(bottom = MaterialTheme.spacing.extraLarge),
        )
    }
}

@Composable
fun TabRowSectionContent(
    items: List<TabRowSectionItem>,
    selectedTabId: Int,
    onTabSelected: (TabRowSectionItem) -> Unit,
    modifier: Modifier = Modifier,
    centered: Boolean = false,
) {
    val firstTabFocusRequester = remember { FocusRequester() }
    var selectedTabIndex by remember(selectedTabId, items) {
        mutableIntStateOf(items.indexOfFirst { it.id == selectedTabId }.coerceAtLeast(0))
    }

    val underlineColor = MaterialTheme.colorScheme.onSurface
    val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)

    SubcomposeLayout(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = MaterialTheme.spacing.large)
                .focusRestorer(firstTabFocusRequester)
                .focusGroup(),
    ) { constraints ->
        val tabMeasurables =
            subcompose("Tabs") {
                items.forEachIndexed { index, item ->
                    TabRowSectionItem(
                        item = item,
                        onItemSelected = {
                            selectedTabIndex = index
                            onTabSelected(item)
                        },
                        modifier =
                            if (index == 0) {
                                Modifier
                                    .focusRequester(firstTabFocusRequester)
                                    .focusProperties { left = firstTabFocusRequester }
                            } else {
                                Modifier
                            },
                    )
                }
            }

        val tabConstraints = constraints.copy(minWidth = 0)
        val tabPlaceables = tabMeasurables.map { it.measure(tabConstraints) }
        val totalTabsWidth = tabPlaceables.sumOf { it.width }
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else totalTabsWidth
        val startX = if (centered && width > totalTabsWidth) (width - totalTabsWidth) / 2 else 0

        var layoutHeight = 0
        val tabRects = mutableListOf<Rect>()
        var currentX = startX

        tabPlaceables.forEach { placeable ->
            val rect =
                Rect(
                    left = currentX.toFloat(),
                    top = 0f,
                    right = (currentX + placeable.width).toFloat(),
                    bottom = placeable.height.toFloat(),
                )
            tabRects.add(rect)
            currentX += placeable.width
            layoutHeight = maxOf(layoutHeight, placeable.height)
        }

        val indicatorMeasurables =
            subcompose("Indicator") {
                val targetRect = tabRects.getOrNull(selectedTabIndex) ?: Rect.Zero
                val animatedUnderlineStartX by animateOffsetAsState(
                    targetValue = targetRect.bottomLeft,
                    label = "animatedUnderlineStartX",
                )
                val animatedUnderlineEndX by animateOffsetAsState(
                    targetValue = targetRect.bottomRight,
                    label = "animatedUnderlineEndX",
                )

                Spacer(
                    modifier =
                        Modifier
                            .drawBehind {
                                val trackStartX = if (centered) startX.toFloat() else 0f
                                val trackEndX =
                                    if (centered) (startX + totalTabsWidth).toFloat() else size.width
                                drawLine(
                                    color = trackColor,
                                    strokeWidth = 2f,
                                    start = Offset(trackStartX, size.height),
                                    end = Offset(trackEndX, size.height),
                                )
                                drawLine(
                                    color = underlineColor,
                                    strokeWidth = 2f,
                                    start = animatedUnderlineStartX,
                                    end = animatedUnderlineEndX,
                                )
                            },
                )
            }

        val indicatorPlaceables =
            indicatorMeasurables.map {
                it.measure(
                    constraints.copy(
                        minWidth = width,
                        maxWidth = width,
                        minHeight = layoutHeight,
                        maxHeight = layoutHeight,
                    ),
                )
            }

        layout(width, layoutHeight) {
            indicatorPlaceables.forEach { it.placeRelative(0, 0) }

            var xPosition = startX
            tabPlaceables.forEach { placeable ->
                placeable.placeRelative(xPosition, 0)
                xPosition += placeable.width
            }
        }
    }
}

@Composable
private fun TabRowSectionItem(
    item: TabRowSectionItem,
    onItemSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        modifier =
            modifier
                .selectablePulse(
                    shape =
                        MaterialTheme.shapes.extraSmall.copy(
                            bottomEnd = CornerSize(0),
                            bottomStart = CornerSize(0),
                        ),
                )
                .clickable { onItemSelected() }
                .padding(
                    vertical = MaterialTheme.spacing.small,
                    horizontal = MaterialTheme.spacing.medium,
                )
                .onFocusChanged { if (it.isFocused) onItemSelected() }
                .focusable(),
        text = stringResource(item.title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
    )
}

@Immutable
@Serializable
data class TabRowSectionItem(
    @StringRes val title: Int,
    val id: Int,
)
