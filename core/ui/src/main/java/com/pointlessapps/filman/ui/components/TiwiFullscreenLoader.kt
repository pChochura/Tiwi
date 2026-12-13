package com.pointlessapps.filman.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.tv.material3.MaterialTheme
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun TiwiFullscreenLoader(
    isVisibleProvider: () -> Boolean = { true },
    longLoadingContent: (@Composable () -> Unit)? = null,
    // The "still waiting" timer restarts whenever this changes (e.g. a new source), so a wait that
    // belongs to the previous source is never counted against the new one.
    loadKey: Any? = null,
) {
    if (isVisibleProvider()) {
        var showLongLoadingContent by remember { mutableStateOf(false) }

        LaunchedEffect(loadKey) {
            showLongLoadingContent = false
            delay(LONG_LOADING_TIMEOUT_MS.milliseconds)
            showLongLoadingContent = true
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
            content = {
                var indicatorSize by remember { mutableIntStateOf(0) }
                var longLoadingContentHeight by remember { mutableIntStateOf(0) }
                CircularProgressIndicator(
                    modifier =
                        Modifier.onSizeChanged {
                            indicatorSize = maxOf(it.width, it.height)
                        },
                    color = MaterialTheme.colorScheme.primary,
                )

                AnimatedVisibility(
                    modifier =
                        Modifier
                            .onSizeChanged { longLoadingContentHeight = it.height }
                            .padding(
                                top =
                                    with(LocalDensity.current) {
                                        (indicatorSize + longLoadingContentHeight).toDp()
                                    },
                            ),
                    visible = showLongLoadingContent && longLoadingContent != null,
                    // Slow fade-in with a short lead: if the video starts right as the prompt would
                    // appear, it is gone before it becomes noticeable. Fade-out is quick.
                    enter = fadeIn(tween(durationMillis = 400, delayMillis = 300)),
                    exit = fadeOut(tween(durationMillis = 100)),
                    content = { longLoadingContent?.invoke() },
                )
            },
        )
    }
}

@Composable
fun FilmanFullscreenLoader(
    isVisibleProvider: () -> Boolean = { true },
    longLoadingContent: (@Composable () -> Unit)? = null,
) = TiwiFullscreenLoader(
    isVisibleProvider = isVisibleProvider,
    longLoadingContent = longLoadingContent,
)

private const val LONG_LOADING_TIMEOUT_MS = 5000
