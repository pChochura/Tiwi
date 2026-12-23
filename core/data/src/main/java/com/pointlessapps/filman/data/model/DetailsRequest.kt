package com.pointlessapps.filman.data.model

import android.os.Parcelable
import com.pointlessapps.filman.data.home.SurpriseSource
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

@Serializable
sealed interface DetailsRequest : Parcelable {
    val mediaRef: MediaRef?

    @Serializable
    @Parcelize
    data class Url(
        val url: String,
        val isTvShow: Boolean = url.startsWith("show_"),
        /** Set when the title was picked at random: the page then offers the next random one. */
        val surprise: SurpriseSource? = null,
    ) : DetailsRequest {
        override val mediaRef: MediaRef?
            get() = MediaRef.parse(url, isTvShow)
    }

    @Serializable
    @Parcelize
    data class ByRef(
        val ref: MediaRef,
    ) : DetailsRequest {
        override val mediaRef: MediaRef
            get() = ref
    }
}
