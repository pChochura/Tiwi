package com.pointlessapps.filman.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlin.time.Duration

@Serializable
@Immutable
data class MediaMetadata(
    val year: Int? = null,
    val views: Int? = null,
    val duration: Duration? = null,
    val countries: List<String> = emptyList(),
    val isEstimatedDuration: Boolean = false,
)
