package com.pointlessapps.filman.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ClickableSurfaceScale
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.core.horizontalBleed
import com.pointlessapps.filman.ui.core.selectablePulse
import com.pointlessapps.filman.ui.theme.spacing

@Composable
fun CollapsibleDescription(
    description: String?,
    modifier: Modifier = Modifier,
    resetKey: Any? = description,
    textColor: Color = MaterialTheme.colorScheme.onBackground,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
) {
    val text = description?.takeIf { it.isNotEmpty() } ?: return
    var internalExpanded by rememberSaveable(resetKey) { mutableStateOf(false) }
    val showWholeDescription = expanded ?: internalExpanded

    Surface(
        modifier =
            modifier
                .horizontalBleed(MaterialTheme.spacing.small)
                .selectablePulse(
                    shape = MaterialTheme.shapes.small,
                    pressedScale = 0.99f,
                    focusedScale = 1f,
                    borderWidth = 1.dp,
                    borderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                )
                .padding(MaterialTheme.spacing.small),
        onClick = {
            val next = !showWholeDescription
            if (onExpandedChange != null) {
                onExpandedChange(next)
            } else {
                internalExpanded = next
            }
        },
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = textColor,
                focusedContainerColor = Color.Transparent,
            ),
        scale = ClickableSurfaceScale.None,
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.small),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        ) {
            AnimatedContent(
                targetState = showWholeDescription,
                transitionSpec = {
                    fadeIn() togetherWith fadeOut() using SizeTransform(clip = false)
                },
            ) { expanded ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = textColor,
                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text =
                    stringResource(
                        if (showWholeDescription) {
                            R.string.common_show_less
                        } else {
                            R.string.common_read_more
                        },
                    ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
