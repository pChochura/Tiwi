package com.pointlessapps.filman.data.tv

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import androidx.core.net.toUri
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import com.pointlessapps.filman.config.TiwiConfig
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.telemetry.runCatchingReporting

class TvRecommendationManager(
    private val context: Context,
) {
    private val isTvProviderAvailable by lazy {
        context.packageManager.resolveContentProvider(TvContractCompat.AUTHORITY, 0) != null
    }
    private val channelName = context.getString(R.string.common_tv_channel_continue_watching)
    private val appLinkIntentUri = TiwiConfig.DEEP_LINK_BASE_URI.toUri()

    @SuppressLint("RestrictedApi")
    fun syncContinueWatchingChannel(items: List<ProgressItem>) {
        if (!isTvProviderAvailable) return
        val channelId = getOrCreateChannel(channelName)
        if (channelId == -1L) return

        runCatchingReporting(TAG, "Syncing the continue watching channel failed") {
            // Clear existing programs for this channel
            val programUri = TvContractCompat.buildPreviewProgramsUriForChannel(channelId)
            context.contentResolver.delete(programUri, null, null)

            // Insert new programs
            items.forEach { item ->
                val builder =
                    PreviewProgram
                        .Builder()
                        .setChannelId(channelId)
                        .setTitle(item.displayTitle)
                        .setPosterArtUri(item.posterUrl.toUri())
                        .setType(TvContractCompat.PreviewPrograms.TYPE_MOVIE)

                // Handle TV Show vs Movie deep links
                val intentUriBuilder = TiwiConfig.DEEP_LINK_BASE_URI.toUri().buildUpon()

                if (item is ProgressItem.NextEpisode) {
                    // NextEpisode synthetic item: launch series URL and autoPlay
                    intentUriBuilder.appendQueryParameter(
                        TiwiConfig.DEEP_LINK_PARAM_URL,
                        item.parentUrl ?: item.url,
                    )
                } else if (item.parentUrl != null && item.parentUrl != item.url) {
                    // TV Show: pass parentUrl (series url) and episodeUrl
                    intentUriBuilder.appendQueryParameter(
                        TiwiConfig.DEEP_LINK_PARAM_URL,
                        item.parentUrl,
                    )
                    intentUriBuilder.appendQueryParameter(
                        TiwiConfig.DEEP_LINK_PARAM_EPISODE_URL,
                        item.url,
                    )
                } else {
                    // Movie
                    intentUriBuilder.appendQueryParameter(TiwiConfig.DEEP_LINK_PARAM_URL, item.url)
                }

                intentUriBuilder.appendQueryParameter(
                    TiwiConfig.DEEP_LINK_PARAM_AUTOPLAY,
                    TiwiConfig.DEEP_LINK_PARAM_VALUE_TRUE,
                )
                intentUriBuilder.appendQueryParameter(
                    TiwiConfig.DEEP_LINK_PARAM_FROM_RECOMMENDATION,
                    TiwiConfig.DEEP_LINK_PARAM_VALUE_TRUE,
                )

                val intentUri = intentUriBuilder.build()

                builder.setIntentUri(intentUri)

                context.contentResolver.insert(
                    TvContractCompat.PreviewPrograms.CONTENT_URI,
                    builder.build().toContentValues(),
                )
            }
        }
    }

    fun removeWatchlistChannel() {
        val channelId = findChannelId(context.getString(R.string.common_watchlist)) ?: return
        runCatchingReporting(TAG, "Removing the watchlist channel failed") {
            context.contentResolver.delete(TvContractCompat.buildChannelUri(channelId), null, null)
        }
    }

    private fun findChannelId(nameArg: String): Long? {
        if (!isTvProviderAvailable) return null

        return runCatchingReporting(TAG, "Querying TV channels failed") {
            val cursor =
                context.contentResolver.query(
                    TvContractCompat.Channels.CONTENT_URI,
                    arrayOf(
                        TvContractCompat.Channels._ID,
                        TvContractCompat.Channels.COLUMN_DISPLAY_NAME,
                    ),
                    null,
                    null,
                    null,
                )

            cursor?.use {
                while (it.moveToNext()) {
                    if (it.getString(1) == nameArg) {
                        return@runCatchingReporting it.getLong(0)
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun getOrCreateChannel(nameArg: String = channelName): Long {
        if (!isTvProviderAvailable) return -1L
        findChannelId(nameArg)?.let { return it }

        return runCatchingReporting(TAG, "Creating the TV channel failed") {
            val builder =
                Channel
                    .Builder()
                    .setType(TvContractCompat.Channels.TYPE_PREVIEW)
                    .setDisplayName(nameArg)
                    .setAppLinkIntentUri(appLinkIntentUri)

            val channelUri =
                context.contentResolver.insert(
                    TvContractCompat.Channels.CONTENT_URI,
                    builder.build().toContentValues(),
                )

            if (channelUri != null) {
                val channelId = ContentUris.parseId(channelUri)
                TvContractCompat.requestChannelBrowsable(context, channelId)
                channelId
            } else {
                -1L
            }
        }.getOrDefault(-1L)
    }

    private companion object {
        const val TAG = "TvRecommendations"
    }
}
