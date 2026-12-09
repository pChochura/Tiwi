package com.pointlessapps.filman.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.core.LocalInteractionReset
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.core.suppressInitialKeyUp
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private val MenuWidth = 280.dp
private val AnchorGap = 16.dp

/**
 * Compact context menu: a short vertical list of labeled buttons (icon + text) placed next to the
 * item the user pressed, ending with a "More" button that opens the full overlay menu.
 * Falls back to the screen center when the pressed item is unknown.
 */
@Composable
internal fun TiwiQuickActionsMenu(
    title: TextValue,
    actions: List<QuickAction>,
    onMoreClicked: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val resetInteraction = LocalInteractionReset.current
    val firstFocusRequester = remember { FocusRequester() }
    val anchor = remember { QuickActionsAnchor.bounds }

    LaunchedEffect(Unit) {
        delay(100.milliseconds)
        firstFocusRequester.requestFocus()
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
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
            val gap = with(LocalDensity.current) { AnchorGap.roundToPx() }
            Column(
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            val position = anchoredPosition(
                                anchor = anchor,
                                width = placeable.width,
                                height = placeable.height,
                                containerWidth = constraints.maxWidth,
                                containerHeight = constraints.maxHeight,
                                gap = gap,
                            )
                            placeable.place(position)
                        }
                    }
                    .width(MenuWidth)
                    .background(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                        shape = MaterialTheme.shapes.large,
                    )
                    .padding(MaterialTheme.spacing.medium)
                    .suppressInitialKeyUp()
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
            ) {
                Text(
                    text = title.asString(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = MaterialTheme.spacing.small,
                            vertical = MaterialTheme.spacing.small,
                        ),
                    textAlign = TextAlign.Start,
                )

                actions.forEachIndexed { index, action ->
                    QuickActionButton(
                        icon = action.icon,
                        label = action.label.asString(),
                        onClick = action.onClick,
                        modifier = if (index == 0) Modifier.focusRequester(firstFocusRequester) else Modifier,
                    )
                }
                QuickActionButton(
                    icon = R.drawable.ic_more_horiz,
                    label = TextValue.StringResource(R.string.common_more_options).asString(),
                    onClick = onMoreClicked,
                    isSecondary = true,
                )
            }
        }
    }
}

/** Places the menu beside [anchor] (right side preferred), vertically aligned and kept on screen. */
private fun anchoredPosition(
    anchor: Rect?,
    width: Int,
    height: Int,
    containerWidth: Int,
    containerHeight: Int,
    gap: Int,
): IntOffset {
    if (anchor == null || anchor.isEmpty) {
        return IntOffset((containerWidth - width) / 2, (containerHeight - height) / 2)
    }
    val fitsRight = anchor.right + gap + width <= containerWidth
    val fitsLeft = anchor.left - gap - width >= 0
    val x = when {
        fitsRight -> anchor.right + gap
        fitsLeft -> anchor.left - gap - width
        else -> anchor.center.x - width / 2f // neither side fits: overlay the item
    }.toInt().coerceIn(0, (containerWidth - width).coerceAtLeast(0))
    val y = anchor.top.toInt().coerceIn(0, (containerHeight - height).coerceAtLeast(0))
    return IntOffset(x, y)
}

@Composable
private fun QuickActionButton(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSecondary: Boolean = false,
) {
    // Unfocused rows stay dark and muted; the focused row inverts to a bright pill.
    TiwiButton(
        modifier = modifier,
        text = label,
        iconRes = icon,
        onClick = onClick,
        fullWidth = true,
        shape = MaterialTheme.shapes.medium,
        contentArrangement = Alignment.Start,
        containerColor = if (isSecondary) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedContainerColor = MaterialTheme.colorScheme.onSurface,
        focusedContentColor = MaterialTheme.colorScheme.surface,
    )
}
