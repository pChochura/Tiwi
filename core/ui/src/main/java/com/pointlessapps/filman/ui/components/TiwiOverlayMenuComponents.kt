package com.pointlessapps.filman.ui.components

import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.ListItemScale
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Text
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.Button
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.Footer
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.Header
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.NestedMenu
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.Option
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem.ReorderableOption
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.core.gradientBackground
import com.pointlessapps.filman.ui.core.selectablePulse
import com.pointlessapps.filman.ui.theme.spacing

@Composable
internal fun TiwiOverlayTitleBar(
    title: String,
    showBackButton: Boolean,
    onBackClicked: () -> Unit,
    isAnimatingForward: Boolean,
    backButtonFocusRequester: FocusRequester,
) {
    val multiplier = if (isAnimatingForward) 1 else -1
    // The menu list is padded horizontally; the title bar bleeds into that padding so its
    // gradient spans the whole panel width instead of floating over the content area
    val bleed = MaterialTheme.spacing.extraLarge

    AnimatedContent(
        modifier = Modifier.layout { measurable, constraints ->
            val extra = (bleed * 2).roundToPx()
            val placeable = measurable.measure(constraints.offset(horizontal = extra))
            layout(constraints.maxWidth, placeable.height) {
                placeable.place(-extra / 2, 0)
            }
        },
        targetState = title to showBackButton,
        transitionSpec = {
            fadeIn() + slideInHorizontally { multiplier * it / 2 } togetherWith
                    fadeOut() + slideOutHorizontally { -multiplier * it / 2 } using
                    SizeTransform(clip = false)
        },
        contentAlignment = Alignment.Center,
    ) { (title, showBackButton) ->
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .gradientBackground(invert = true)
                    .padding(top = MaterialTheme.spacing.large)
                    .padding(horizontal = bleed),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showBackButton) {
                FilmanButton(
                    modifier =
                        Modifier
                            .focusRequester(backButtonFocusRequester)
                            .focusProperties {
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            },
                    text = stringResource(R.string.overlay_menu_back),
                    iconRes = R.drawable.ic_back,
                    onClick = onBackClicked,
                )
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(MaterialTheme.spacing.large))
        }
    }
}

@Composable
internal fun TiwiOverlayHeaderItem(
    item: Header,
    modifier: Modifier = Modifier,
) {
    Text(
        modifier = modifier,
        text = item.label.asString(),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun TiwiOverlayFooterItem(
    item: Footer,
    modifier: Modifier = Modifier,
) {
    Text(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = MaterialTheme.spacing.large),
        text = item.label.asString(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun TiwiOverlayButtonItem(
    item: Button,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        modifier = modifier.selectablePulse(shape = MaterialTheme.shapes.small),
        selected = false,
        onClick = if (item.isLoading) {
            {}
        } else onClick,
        headlineContent = {
            if (item.isLoading) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                TiwiOverlayItemLabel(item.label)
            }
        },
        leadingContent = if (item.isLoading) null else item.icon?.let { TiwiOverlayItemIcon(it) },
        supportingContent = if (item.isLoading) null else item.value?.let { value ->
            {
                Text(
                    text = value.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                )
            }
        },
        scale = ListItemScale.None,
        shape = ListItemDefaults.shape(shape = MaterialTheme.shapes.small),
    )
}

@Composable
internal fun TiwiOverlayOptionItem(
    item: Option,
    modifier: Modifier = Modifier,
) {
    val action = item.trailingAction
    if (action == null) {
        TiwiOverlayOptionRow(item, modifier)
        return
    }
    val rowFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // The caller's modifier carries lazy-list parent data (animateItem) and focus properties, so it goes on
    // the Row. On the ListItem it would replace the Row weight and push the button out of view.
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TiwiOverlayOptionRow(item, Modifier.weight(1f).focusRequester(rowFocusRequester))
        FilmanIconButton(
            modifier = Modifier
                .padding(start = MaterialTheme.spacing.small, end = MaterialTheme.spacing.medium)
                .focusProperties { right = FocusRequester.Cancel }
                // Handled by key, not focusProperties: the menu's "left = Cancel" on the parent overrides those.
                // Left returns to this row; up and down move between rows, never between report buttons.
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> rowFocusRequester.requestFocus()
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            rowFocusRequester.requestFocus()
                            focusManager.moveFocus(FocusDirection.Up)
                        }

                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            rowFocusRequester.requestFocus()
                            focusManager.moveFocus(FocusDirection.Down)
                        }

                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
            icon = action.icon,
            contentDescription = action.contentDescription,
            onClick = action.onClick,
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            showTooltip = true,
        )
    }
}

@Composable
private fun TiwiOverlayOptionRow(
    item: Option,
    modifier: Modifier,
) {
    ListItem(
        modifier = modifier.selectablePulse(shape = MaterialTheme.shapes.small),
        selected = item.isSelected,
        onClick = item.onClick,
        headlineContent = { TiwiOverlayItemLabel(item.label) },
        supportingContent = item.value?.let { value ->
            {
                Text(
                    text = value.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                )
            }
        },
        trailingContent = {
            RadioButton(
                selected = item.isSelected,
                onClick = null,
            )
        },
        scale = ListItemScale.None,
        shape = ListItemDefaults.shape(shape = MaterialTheme.shapes.small),
    )
}

@Composable
internal fun TiwiOverlayNestedMenuItem(
    item: NestedMenu,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        modifier = modifier.selectablePulse(shape = MaterialTheme.shapes.small),
        selected = false,
        onClick = onClick,
        headlineContent = { TiwiOverlayItemLabel(item.label) },
        leadingContent = item.icon?.let { TiwiOverlayItemIcon(it) },
        trailingContent = {
            item.value?.let { value ->
                Text(
                    text = value.asString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                )
            }
        },
        scale = ListItemScale.None,
        shape = ListItemDefaults.shape(shape = MaterialTheme.shapes.small),
    )
}

@Composable
internal fun TiwiOverlayReorderableOptionItem(
    item: ReorderableOption,
    backButtonFocusRequester: FocusRequester,
    onOpenNestedMenu: (List<TiwiOverlayMenuItem>) -> Unit,
    modifier: Modifier = Modifier,
    isFirstClickable: Boolean = false,
    showBackButton: Boolean = false,
) {
    var isReordering by remember { mutableStateOf(false) }
    val itemFocusRequester = remember { FocusRequester() }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ListItem(
            modifier = Modifier
                .focusRequester(itemFocusRequester)
                .focusProperties {
                    left = FocusRequester.Cancel
                    if (isFirstClickable && showBackButton) {
                        up = backButtonFocusRequester
                    }
                }
                .weight(1f)
                .selectablePulse(shape = MaterialTheme.shapes.small)
                .onPreviewKeyEvent { keyEvent ->
                    if (isReordering && keyEvent.type == KeyEventType.KeyDown) {
                        when (keyEvent.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                item.onMoveUp?.invoke()
                                return@onPreviewKeyEvent true
                            }

                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                item.onMoveDown?.invoke()
                                return@onPreviewKeyEvent true
                            }

                            KeyEvent.KEYCODE_BACK,
                            KeyEvent.KEYCODE_ESCAPE,
                                -> {
                                isReordering = false
                                return@onPreviewKeyEvent true
                            }
                        }
                    }
                    false
                },
            selected = isReordering,
            onClick = { isReordering = !isReordering },
            headlineContent = { TiwiOverlayItemLabel(item.label) },
            supportingContent = item.value?.let { value ->
                {
                    Text(
                        text = value.asString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.7f),
                    )
                }
            },
            trailingContent = {
                if (isReordering) {
                    Icon(
                        painter = painterResource(R.drawable.ic_swap),
                        contentDescription = null,
                    )
                }
            },
            scale = ListItemScale.None,
            shape = ListItemDefaults.shape(shape = MaterialTheme.shapes.small),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        ) {
            val focusModifier = Modifier.focusProperties { left = itemFocusRequester }

            item.trailingButtons.forEachIndexed { index, button ->
                val isFirst = index == 0
                val isLast = index == item.trailingButtons.size - 1

                val btnModifier = Modifier
                    .then(if (isFirst) focusModifier else Modifier)
                    .then(
                        if (isLast) Modifier.focusProperties {
                            right = FocusRequester.Cancel
                        } else Modifier,
                    )
                    .then(if (isLast) Modifier.padding(end = MaterialTheme.spacing.medium) else Modifier)

                when (button) {
                    is ReorderableOption.TrailingButton.Toggle -> {
                        FilmanIconButton(
                            modifier = btnModifier,
                            icon = if (button.isEnabled) {
                                R.drawable.ic_check
                            } else {
                                R.drawable.ic_delete
                            },
                            contentDescription = button.contentDescription,
                            onClick = button.onToggle,
                            containerColor = Color.Transparent,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            showTooltip = button.contentDescription != null,
                        )
                    }

                    is ReorderableOption.TrailingButton.NestedMenu -> {
                        FilmanIconButton(
                            modifier = btnModifier,
                            icon = button.icon,
                            contentDescription = button.contentDescription,
                            onClick = { onOpenNestedMenu(button.items) },
                            containerColor = Color.Transparent,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            showTooltip = button.contentDescription != null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TiwiOverlayItemLabel(label: TextValue) {
    Text(
        text = label.asString(),
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Bold,
    )
}

private fun TiwiOverlayItemIcon(@DrawableRes icon: Int): @Composable (BoxScope.() -> Unit) = {
    Icon(
        painter = painterResource(icon),
        contentDescription = null,
        modifier = Modifier.size(24.dp),
    )
}
