package com.pointlessapps.filman.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.Button
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.Footer
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.Header
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.NestedMenu
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.Option
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.ReorderableOption
import com.pointlessapps.filman.ui.core.LocalInteractionReset
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.core.suppressInitialKeyUp
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

private data class MenuPathEntry(
    val id: String,
    val label: TextValue,
    val items: List<TiwiOverlayMenuItem>,
)

private fun findMenuPath(
    currentItems: List<TiwiOverlayMenuItem>,
    targetId: String,
): List<MenuPathEntry>? {
    for (item in currentItems) {
        when (item) {
            is NestedMenu -> {
                if (item.id == targetId) return listOf(
                    MenuPathEntry(
                        item.id,
                        item.label,
                        item.items,
                    ),
                )
                val path = findMenuPath(item.items, targetId)
                if (path != null) return listOf(
                    MenuPathEntry(
                        item.id,
                        item.label,
                        item.items,
                    ),
                ) + path
            }

            is ReorderableOption -> {
                val nested =
                    item.trailingButtons.filterIsInstance<ReorderableOption.TrailingButton.NestedMenu>()
                        .firstOrNull()
                if (nested != null) {
                    if (item.id == targetId) return listOf(
                        MenuPathEntry(
                            item.id,
                            item.label,
                            nested.items,
                        ),
                    )
                    val path = findMenuPath(nested.items, targetId)
                    if (path != null) return listOf(
                        MenuPathEntry(
                            item.id,
                            item.label,
                            nested.items,
                        ),
                    ) + path
                }
            }

            else -> {}
        }
    }
    return null
}

/**
 * Context menu entry point. With [quickActions] it first shows a compact icon row, and the full
 * list of [items] opens behind its "More" button.
 */
@Composable
fun TiwiOverlayMenu(
    title: TextValue,
    items: List<TiwiOverlayMenuItem>,
    onDismissRequest: () -> Unit,
    initialMenuId: String? = null,
    quickActions: List<QuickAction> = emptyList(),
) {
    var isShowingFullMenu by remember(quickActions.isEmpty()) { mutableStateOf(quickActions.isEmpty()) }

    if (isShowingFullMenu) {
        TiwiFullOverlayMenu(
            title = title,
            items = items,
            onDismissRequest = onDismissRequest,
            initialMenuId = initialMenuId,
        )
    } else {
        TiwiQuickActionsMenu(
            title = title,
            actions = quickActions,
            onMoreClicked = { isShowingFullMenu = true },
            onDismissRequest = onDismissRequest,
        )
    }
}

@Composable
private fun TiwiFullOverlayMenu(
    title: TextValue,
    items: List<TiwiOverlayMenuItem>,
    onDismissRequest: () -> Unit,
    initialMenuId: String? = null,
) {
    val coroutineScope = rememberCoroutineScope()
    val backButtonFocusRequester = remember { FocusRequester() }
    val firstItemFocusRequester = remember { FocusRequester() }

    val initialPath = remember(initialMenuId) {
        if (initialMenuId != null) {
            findMenuPath(items, initialMenuId)
        } else null
    }

    var itemsVersion by remember { mutableIntStateOf(0) }
    val idStack = remember {
        mutableStateListOf<String?>().apply {
            add(null)
            initialPath?.forEach { add(it.id) }
        }
    }
    val titleStack = remember {
        mutableStateListOf(title).apply {
            initialPath?.forEach { add(it.label) }
        }
    }
    val itemsStack = remember {
        mutableStateListOf(items).apply {
            initialPath?.forEach { add(it.items) }
        }
    }
    val isRootMenu by remember { derivedStateOf { itemsStack.size == 1 } }

    LaunchedEffect(items) {
        // Refresh the items on reorder or new links arrived
        itemsStack[0] = items
        for (i in 1 until itemsStack.size) {
            val currentTitle = titleStack[i]
            val currentId = idStack.getOrNull(i)
            val parentItems = itemsStack[i - 1]

            val matchingItems = parentItems.firstNotNullOfOrNull { parentItem ->
                val idMatches = currentId != null && parentItem.id == currentId
                val titleMatches = parentItem.label == currentTitle
                if (idMatches || titleMatches) {
                    when (parentItem) {
                        is NestedMenu -> parentItem.items
                        is ReorderableOption -> {
                            parentItem.trailingButtons
                                .filterIsInstance<ReorderableOption.TrailingButton.NestedMenu>()
                                .firstOrNull()?.items
                        }

                        else -> null
                    }
                } else null
            }

            if (matchingItems != null) {
                itemsStack[i] = matchingItems
            } else {
                val size = itemsStack.size
                for (j in size - 1 downTo i) {
                    itemsStack.removeAt(j)
                    titleStack.removeAt(j)
                    if (j < idStack.size) idStack.removeAt(j)
                }
                break
            }
        }
        itemsVersion++
    }

    var isAnimatingForward by remember { mutableStateOf(false) }

    LaunchedEffect(firstItemFocusRequester) {
        delay(100.milliseconds)
        firstItemFocusRequester.requestFocus()
    }

    TiwiOverlayMenuDialog(onDismissRequest = onDismissRequest) {
        // Reading itemsVersion in the composable body ensures recomposition on live updates
        @Suppress("UNUSED_VARIABLE")
        val version = itemsVersion
        val currentItems = itemsStack.lastOrNull().orEmpty().distinctBy { it.id }
        val currentTitle = titleStack.lastOrNull()?.asString().orEmpty()
        val showBackButton = !isRootMenu
        val firstClickableIndex = currentItems.indexOfFirst { it !is Header }

        val popBackNestedMenu: () -> Unit = {
            isAnimatingForward = false
            if (idStack.size > 1) idStack.removeLastOrNull()
            titleStack.removeLastOrNull()
            itemsStack.removeLastOrNull()
            itemsVersion++
            coroutineScope.launch {
                delay(100.milliseconds)
                firstItemFocusRequester.requestFocus()
            }
        }

        val clickScope = rememberTiwiOverlayClickScope(popBackNestedMenu)

        BackHandler(showBackButton) {
            popBackNestedMenu()
        }

        LazyColumn(
            modifier =
                Modifier
                    .clipToBounds()
                    .suppressInitialKeyUp()
                    .fillMaxSize()
                    .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
            contentPadding =
                PaddingValues(
                    bottom = MaterialTheme.spacing.extraLarge,
                    start = MaterialTheme.spacing.extraLarge,
                    end = MaterialTheme.spacing.extraLarge,
                ),
        ) {
            stickyHeader {
                TiwiOverlayTitleBar(
                    title = currentTitle,
                    showBackButton = showBackButton,
                    onBackClicked = popBackNestedMenu,
                    isAnimatingForward = isAnimatingForward,
                    backButtonFocusRequester = backButtonFocusRequester,
                )
            }

            itemsIndexed(
                items = currentItems,
                key = { _, item -> item.id },
            ) { index, item ->
                when (item) {
                    is Header -> {
                        TiwiOverlayHeaderItem(
                            item = item,
                            modifier = Modifier.animateItem(),
                        )
                    }

                    is Button -> {
                        TiwiOverlayButtonItem(
                            item = item,
                            onClick = { item.onClick(clickScope) },
                            modifier =
                                if (index == firstClickableIndex) {
                                    Modifier.focusRequester(firstItemFocusRequester)
                                } else {
                                    Modifier
                                }
                                    .animateItem()
                                    .focusProperties {
                                        left = FocusRequester.Cancel
                                        right = FocusRequester.Cancel
                                        if (index == firstClickableIndex && showBackButton) {
                                            up = backButtonFocusRequester
                                        }
                                    },
                        )
                    }

                    is Option -> {
                        val hasTrailingAction = item.trailingAction != null
                        TiwiOverlayOptionItem(
                            item = item,
                            modifier =
                                if (index == firstClickableIndex) {
                                    Modifier.focusRequester(firstItemFocusRequester)
                                } else {
                                    Modifier
                                }
                                    .animateItem()
                                    .focusProperties {
                                        left = FocusRequester.Cancel
                                        if (!hasTrailingAction) right = FocusRequester.Cancel
                                        if (index == firstClickableIndex && showBackButton) {
                                            up = backButtonFocusRequester
                                        }
                                    },
                        )
                    }

                    is NestedMenu -> {
                        TiwiOverlayNestedMenuItem(
                            item = item,
                            onClick = {
                                isAnimatingForward = true
                                idStack.add(item.id)
                                titleStack.add(item.label)
                                itemsStack.add(item.items)
                                itemsVersion++
                                coroutineScope.launch {
                                    delay(100.milliseconds)
                                    firstItemFocusRequester.requestFocus()
                                }
                            },
                            modifier = if (index == firstClickableIndex) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            }
                                .animateItem()
                                .focusProperties {
                                    left = FocusRequester.Cancel
                                    right = FocusRequester.Cancel
                                    if (index == firstClickableIndex && showBackButton) {
                                        up = backButtonFocusRequester
                                    }
                                },
                        )
                    }

                    is ReorderableOption -> {
                        TiwiOverlayReorderableOptionItem(
                            item = item,
                            backButtonFocusRequester = backButtonFocusRequester,
                            isFirstClickable = index == firstClickableIndex,
                            showBackButton = showBackButton,
                            onOpenNestedMenu = { nestedItems ->
                                isAnimatingForward = true
                                idStack.add(item.id)
                                titleStack.add(item.label)
                                itemsStack.add(nestedItems)
                                itemsVersion++
                                coroutineScope.launch {
                                    delay(100.milliseconds)
                                    firstItemFocusRequester.requestFocus()
                                }
                            },
                            modifier = if (index == firstClickableIndex) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            }.animateItem(),
                        )
                    }

                    is Footer -> {
                        TiwiOverlayFooterItem(
                            item = item,
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TiwiOverlayMenuDialog(
    onDismissRequest: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val resetInteraction = LocalInteractionReset.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent {
                    resetInteraction()
                    false
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent()
                            resetInteraction()
                        }
                    }
                },
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .width(menuWidth)
                        .background(Color.Black.copy(alpha = 0.7f))
                        .align(Alignment.CenterEnd),
                content = content,
            )
        }
    }
}


internal val menuWidth = 400.dp

@Composable
fun FilmanOverlayMenu(
    title: TextValue,
    items: List<TiwiOverlayMenuItem>,
    onDismissRequest: () -> Unit,
    initialMenuId: String? = null,
) = TiwiOverlayMenu(
    title = title,
    items = items,
    onDismissRequest = onDismissRequest,
    initialMenuId = initialMenuId,
)
