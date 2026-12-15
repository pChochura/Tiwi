package com.pointlessapps.filman.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
@Immutable
data class ActorInfo(
    val role: ActorRole,
    val name: String,
    val avatarUrl: String?,
    val url: String,
    /** The role the person plays in this title (cast only). */
    val character: String? = null,
)

enum class ActorRole {
    DIRECTOR,
    WRITER,
    ACTOR,
    UNKNOWN,
}
