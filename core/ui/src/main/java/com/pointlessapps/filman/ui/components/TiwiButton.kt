package com.pointlessapps.filman.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ButtonScale
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.pointlessapps.filman.ui.core.handleMenuAsLongClick
import com.pointlessapps.filman.ui.core.selectablePulse
import com.pointlessapps.filman.ui.theme.spacing

@Composable
fun TiwiButton(
    text: String,
    @DrawableRes iconRes: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isLoading: Boolean = false,
    enabled: Boolean = true,
    fullWidth: Boolean = false,
    shape: Shape = CircleShape,
    contentArrangement: Alignment.Horizontal = Alignment.CenterHorizontally,
    containerColor: Color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
    focusedContainerColor: Color = MaterialTheme.colorScheme.onBackground,
    contentColor: Color = MaterialTheme.colorScheme.surface,
    focusedContentColor: Color = MaterialTheme.colorScheme.surface,
) {
    Button(
        modifier =
            modifier
                .handleMenuAsLongClick(onLongClick)
                .selectablePulse(shape = shape)
                .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier),
        onClick = onClick,
        onLongClick = onLongClick,
        scale = ButtonScale.None,
        colors =
            ButtonDefaults.colors(
                focusedContainerColor = focusedContainerColor,
                focusedContentColor = focusedContentColor,
                containerColor = containerColor,
                contentColor = contentColor,
            ),
        shape = ButtonDefaults.shape(shape),
        enabled = enabled && !isLoading,
    ) {
        Row(
            modifier = if (fullWidth) Modifier.weight(1f) else Modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement =
                Arrangement.spacedBy(
                    space = MaterialTheme.spacing.extraSmall,
                    alignment = contentArrangement,
                ),
        ) {
            if (isLoading) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            } else {
                iconRes?.let {
                    Icon(
                        modifier = Modifier.size(24.dp),
                        painter = painterResource(iconRes),
                        contentDescription = null,
                    )
                }

                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun FilmanButton(
    text: String,
    @DrawableRes iconRes: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isLoading: Boolean = false,
    enabled: Boolean = true,
    fullWidth: Boolean = false,
    shape: Shape = CircleShape,
    containerColor: Color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
    focusedContainerColor: Color = MaterialTheme.colorScheme.onBackground,
    contentColor: Color = MaterialTheme.colorScheme.surface,
    focusedContentColor: Color = MaterialTheme.colorScheme.surface,
) = TiwiButton(
    text = text,
    iconRes = iconRes,
    onClick = onClick,
    modifier = modifier,
    onLongClick = onLongClick,
    isLoading = isLoading,
    enabled = enabled,
    fullWidth = fullWidth,
    shape = shape,
    containerColor = containerColor,
    focusedContainerColor = focusedContainerColor,
    contentColor = contentColor,
    focusedContentColor = focusedContentColor,
)
