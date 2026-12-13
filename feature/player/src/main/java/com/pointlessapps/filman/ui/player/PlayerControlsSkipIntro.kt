package com.pointlessapps.filman.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.components.TiwiButton
import com.pointlessapps.filman.ui.player.model.IntroSkipUIState

/**
 * Skip-intro button. Looks like the next-episode button, has no timer, and Back dismisses it.
 * It shares the corner of the next-episode button; the two are never shown at the same time.
 */
@Composable
internal fun PlayerControlsSkipIntroBox(
    areControlsVisible: Boolean,
    playButtonFocusRequester: FocusRequester,
    skipIntroButtonFocusRequester: FocusRequester,
    backButtonFocusRequester: FocusRequester,
    progressBarFocusRequester: FocusRequester,
    uiState: IntroSkipUIState,
    onSkipIntroRequested: () -> Unit,
    onDismissRequested: () -> Unit,
) {
    BackHandler(uiState.isVisible) {
        onDismissRequested()
        playButtonFocusRequester.requestFocus()
    }

    AnimatedVisibility(
        visible = uiState.isVisible,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        val backgroundColor = MaterialTheme.colorScheme.surfaceVariant

        // Request focus from inside the visibility block so the button is already attached to the
        // focus tree. With the controls up the focus stays where the user has it.
        LaunchedEffect(areControlsVisible) {
            if (!areControlsVisible) {
                withFrameNanos { }
                runCatching { skipIntroButtonFocusRequester.requestFocus() }
            }
        }

        TiwiButton(
            text = stringResource(R.string.player_skip_intro),
            iconRes = null,
            onClick = onSkipIntroRequested,
            modifier =
                Modifier
                    .graphicsLayer {
                        clip = false
                        alpha = if (areControlsVisible) 1f else 0.5f
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                    .then(
                        if (!areControlsVisible) {
                            Modifier.drawWithCache {
                                val outline = CircleShape.createOutline(size, layoutDirection, this)
                                onDrawWithContent {
                                    drawOutline(outline = outline, color = backgroundColor.copy(alpha = 0.5f))
                                    drawContent()
                                }
                            }
                        } else {
                            Modifier
                        },
                    )
                    .focusRequester(skipIntroButtonFocusRequester)
                    .focusProperties {
                        up = backButtonFocusRequester
                        down = progressBarFocusRequester
                    },
            containerColor =
                if (areControlsVisible) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
            focusedContainerColor =
                if (areControlsVisible) MaterialTheme.colorScheme.onSurface else Color.Transparent,
            contentColor =
                if (areControlsVisible) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            focusedContentColor =
                if (areControlsVisible) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}
