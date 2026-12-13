package com.pointlessapps.filman.data.local

import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import android.content.Context
import android.content.res.Resources
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.pointlessapps.filman.data.local.SettingsConstants.NextEpisodeAppearance
import com.pointlessapps.filman.data.local.SettingsConstants.NextEpisodeAppearance.SHOW_IN_OVERLAY
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.appLanguageKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.autoPlayNextKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.contentRulesKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.initialAppearanceOffsetKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.initialAppearanceTypeKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorDuckingVolumeKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorEdgeCalmModeKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorEdgePitchKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorEdgeRateKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorEdgeVolumeKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorEnabledKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorHideSubtitlesKey
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorTimingOffsetKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.lektorVoiceKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.notificationsEnabledKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.preferredQualityKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.screensaverEnabledKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.screensaverInactivityTimeKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.screensaverSlideDurationKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.screensaverTrailersEnabledKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.detailsTrailerAutoplayKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.secondaryAppearanceOffsetKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.secondaryAppearanceTypeKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.secondaryTimerAmountKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.subtitleStyleKey
import com.pointlessapps.filman.data.local.SettingsPreferenceKeys.volumeNormalizationKey
import com.pointlessapps.filman.data.model.ContentCategory
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import com.pointlessapps.filman.data.model.ContentRule
import com.pointlessapps.filman.data.model.ContentRulesPreferences
import com.pointlessapps.filman.data.model.LektorDucking
import com.pointlessapps.filman.data.model.LektorEdgeVoiceOptions
import com.pointlessapps.filman.data.model.LektorTiming
import com.pointlessapps.filman.data.model.SubtitleStylePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

private val Context.settingsDataStore by preferencesDataStore(name = "filman_settings")

class SettingsManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    // Normalization forces PCM decoding of every audio format, which low-end TVs cannot afford.
    private val defaultVolumeNormalization =
        !com.pointlessapps.filman.config.DevicePerformanceTier.of(context).isLow

    val isLektorEnabled: StateFlow<Boolean> = stateFlow(false) { it[lektorEnabledKey] ?: false }
    val volumeNormalizationEnabled: StateFlow<Boolean> =
        stateFlow(defaultVolumeNormalization) { it[volumeNormalizationKey] ?: defaultVolumeNormalization }
    val lektorHideSubtitles: StateFlow<Boolean> =
        stateFlow(true) { it[lektorHideSubtitlesKey] ?: true }
    val lektorVoiceId: StateFlow<String> =
        stateFlow("edge_marek") { it[lektorVoiceKey] ?: "edge_marek" }
    val lektorDuckingVolume: StateFlow<Float> = stateFlow(LektorDucking.DEFAULT_VOLUME) {
        LektorDucking.fromStored(it[lektorDuckingVolumeKey] ?: LektorDucking.DEFAULT_VOLUME)
    }
    val lektorTimingOffsetMs: StateFlow<Int> = stateFlow(LektorTiming.DEFAULT_OFFSET_MS) {
        it[lektorTimingOffsetKey] ?: LektorTiming.DEFAULT_OFFSET_MS
    }
    val lektorEdgeRate: StateFlow<String> = stateFlow(LektorEdgeVoiceOptions.DEFAULT_RATE) {
        LektorEdgeVoiceOptions.fromStoredRate(it[lektorEdgeRateKey])
    }
    val lektorEdgePitch: StateFlow<String> = stateFlow(LektorEdgeVoiceOptions.DEFAULT_PITCH) {
        LektorEdgeVoiceOptions.fromStoredPitch(it[lektorEdgePitchKey])
    }
    val lektorEdgeVolume: StateFlow<String> = stateFlow(LektorEdgeVoiceOptions.DEFAULT_VOLUME) {
        LektorEdgeVoiceOptions.fromStoredVolume(it[lektorEdgeVolumeKey])
    }
    val lektorEdgeCalmMode: StateFlow<Boolean> =
        stateFlow(LektorEdgeVoiceOptions.DEFAULT_CALM_MODE) {
            it[lektorEdgeCalmModeKey] ?: LektorEdgeVoiceOptions.DEFAULT_CALM_MODE
        }
    val isScreensaverEnabled: StateFlow<Boolean> = stateFlow(true) {
        it[screensaverEnabledKey]?.toBooleanStrictOrNull() ?: true
    }
    val screensaverInactivityTime: StateFlow<Long> = stateFlow(120_000L) {
        it[screensaverInactivityTimeKey]?.toLongOrNull() ?: 120_000L
    }
    val screensaverSlideDuration: StateFlow<Long> = stateFlow(10_000L) {
        it[screensaverSlideDurationKey]?.toLongOrNull() ?: 10_000L
    }

    /** Whether the screensaver plays trailers of some titles. */
    val isScreensaverTrailersEnabled: StateFlow<Boolean> = stateFlow(true) {
        it[screensaverTrailersEnabledKey]?.toBooleanStrictOrNull() ?: true
    }

    /** Whether the details screen plays the trailer behind the hero after a few idle seconds. */
    val isDetailsTrailerAutoplayEnabled: StateFlow<Boolean> = stateFlow(true) {
        it[detailsTrailerAutoplayKey]?.toBooleanStrictOrNull() ?: true
    }
    val subtitleStylePreferencesFlow: StateFlow<SubtitleStylePreferences> =
        stateFlow(SubtitleStylePreferences()) { prefs ->
            val jsonString = prefs[subtitleStyleKey] ?: return@stateFlow SubtitleStylePreferences()
            runCatchingReporting("DataStore", "Corrupt settings data, using defaults") { json.decodeFromString<SubtitleStylePreferences>(jsonString) }
                .getOrDefault(SubtitleStylePreferences())
        }
    val contentRulesFlow: StateFlow<ContentRulesPreferences> =
        stateFlow(ContentRulesPreferences()) { prefs ->
            val jsonString = prefs[contentRulesKey] ?: return@stateFlow ContentRulesPreferences()
            runCatchingReporting("DataStore", "Corrupt settings data, using defaults") {
                val rulesMap = json.decodeFromString<Map<String, ContentRule>>(jsonString)
                ContentRulesPreferences(rules = ContentRulesPreferences.DEFAULT_CONTENT_RULES + rulesMap)
            }.getOrDefault(ContentRulesPreferences())
        }
    val preferredQualityFlow: StateFlow<String> = stateFlow(SettingsConstants.Quality.AUTO) {
        it[preferredQualityKey] ?: SettingsConstants.Quality.AUTO
    }
    val autoPlayNextFlow: StateFlow<Boolean> = stateFlow(true) {
        it[autoPlayNextKey]?.toBoolean() ?: true
    }
    val initialAppearanceTypeFlow: StateFlow<NextEpisodeAppearance> =
        stateFlow(SHOW_IN_OVERLAY) { prefs ->
            runCatchingReporting("DataStore", "Corrupt settings data, using defaults") { prefs[initialAppearanceTypeKey]?.let(NextEpisodeAppearance::valueOf) }
                .getOrNull() ?: SHOW_IN_OVERLAY
        }
    val initialAppearanceOffsetFlow: StateFlow<Long> = stateFlow(2L) {
        it[initialAppearanceOffsetKey]?.toLongOrNull() ?: 2L
    }
    val secondaryAppearanceTypeFlow: StateFlow<NextEpisodeAppearance> =
        stateFlow(NextEpisodeAppearance.SHOW_WITH_TIMER) { prefs ->
            runCatchingReporting("DataStore", "Corrupt settings data, using defaults") { prefs[secondaryAppearanceTypeKey]?.let(NextEpisodeAppearance::valueOf) }
                .getOrNull() ?: if (prefs[autoPlayNextKey]?.toBoolean() == false) {
                NextEpisodeAppearance.SHOW
            } else {
                NextEpisodeAppearance.SHOW_WITH_TIMER
            }
        }
    val secondaryAppearanceOffsetFlow: StateFlow<Long> = stateFlow(15L) {
        it[secondaryAppearanceOffsetKey]?.toLongOrNull() ?: 15L
    }
    val secondaryTimerAmountFlow: StateFlow<Long> = stateFlow(10L) {
        it[secondaryTimerAmountKey]?.toLong() ?: 10L
    }
    val notificationsEnabledFlow: StateFlow<Boolean> = stateFlow(true) {
        it[notificationsEnabledKey]?.toBoolean() ?: true
    }
    val appLanguageFlow: StateFlow<String?> = stateFlow(null) { it[appLanguageKey] }

    /** Home and Details use the XML implementation. Null until the stored value has been read. */

    private fun <T> stateFlow(initialValue: T, mapper: (Preferences) -> T): StateFlow<T> =
        context.settingsDataStore.data
            .map(mapper)
            .stateIn(scope, SharingStarted.Eagerly, initialValue)

    private fun <T> setPref(key: Preferences.Key<T>, value: T) {
        // Key name always, value only when short (no style JSON or free text).
        Telemetry.instance.breadcrumb(
            "settings",
            "changed",
            mapOf("key" to key.name, "value" to value.toString().takeIf { it.length <= 20 }),
        )
        Analytics.instance.track(
            AnalyticsEvent.SETTING_CHANGED,
            mapOf("key" to key.name, "value" to value.toString().takeIf { it.length <= 20 }),
        )
        scope.launch {
            context.settingsDataStore.edit { prefs -> prefs[key] = value }
        }
    }

    fun setPreferredQuality(quality: String) = setPref(preferredQualityKey, quality)
    fun setAppLanguage(language: String) {
        require(language in SettingsConstants.Language.ALL)
        setPref(appLanguageKey, language)
    }

    fun getEffectiveLanguage(savedLanguage: String? = appLanguageFlow.value): String {
        if (savedLanguage in SettingsConstants.Language.ALL) {
            return savedLanguage!!
        }
        val systemLang = runCatching {
            Resources.getSystem().configuration.locales.get(0)?.language
        }.getOrNull() ?: Locale.getDefault().language
        return if (systemLang.lowercase(Locale.ROOT).startsWith("pl")) {
            SettingsConstants.Language.POLISH
        } else {
            SettingsConstants.Language.ENGLISH
        }
    }

    fun getEffectiveLocale(savedLanguage: String? = appLanguageFlow.value): Locale {
        val lang = getEffectiveLanguage(savedLanguage)
        return Locale.forLanguageTag(if (lang == SettingsConstants.Language.POLISH) "pl-PL" else "en-US")
    }

    fun setAutoPlayNext(enabled: Boolean) = setPref(autoPlayNextKey, enabled.toString())
    fun setInitialAppearanceType(type: NextEpisodeAppearance) =
        setPref(initialAppearanceTypeKey, type.name)

    fun setInitialAppearanceOffset(offset: Long) {
        setPref(initialAppearanceOffsetKey, offset.toString())
        if (secondaryAppearanceOffsetFlow.value <= offset) {
            val nextSecondary =
                listOf(0L, 2L, 5L, 10L, 15L, 20L, 30L, 45L, 60L).firstOrNull { it > offset } ?: 60L
            setPref(secondaryAppearanceOffsetKey, nextSecondary.toString())
        }
    }

    fun setSecondaryAppearanceType(type: NextEpisodeAppearance) =
        setPref(secondaryAppearanceTypeKey, type.name)

    fun setSecondaryAppearanceOffset(offset: Long) =
        setPref(secondaryAppearanceOffsetKey, offset.toString())

    fun setSecondaryTimerAmount(amount: Long) = setPref(secondaryTimerAmountKey, amount.toString())
    fun setNotificationsEnabled(enabled: Boolean) =
        setPref(notificationsEnabledKey, enabled.toString())

    fun setSubtitleStylePreferences(preferences: SubtitleStylePreferences) =
        setPref(subtitleStyleKey, json.encodeToString(preferences))

    fun setScreensaverEnabled(enabled: Boolean) = setPref(screensaverEnabledKey, enabled.toString())
    fun setScreensaverTrailersEnabled(enabled: Boolean) =
        setPref(screensaverTrailersEnabledKey, enabled.toString())
    fun setDetailsTrailerAutoplayEnabled(enabled: Boolean) =
        setPref(detailsTrailerAutoplayKey, enabled.toString())
    fun setScreensaverInactivityTime(durationMs: Long) =
        setPref(screensaverInactivityTimeKey, durationMs.toString())

    fun setScreensaverSlideDuration(durationMs: Long) =
        setPref(screensaverSlideDurationKey, durationMs.toString())

    fun setLektorEnabled(enabled: Boolean) = setPref(lektorEnabledKey, enabled)
    fun setVolumeNormalizationEnabled(enabled: Boolean) = setPref(volumeNormalizationKey, enabled)
    fun setLektorHideSubtitles(hide: Boolean) = setPref(lektorHideSubtitlesKey, hide)
    fun setLektorVoiceId(voiceId: String) = setPref(lektorVoiceKey, voiceId)

    fun setLektorDuckingVolume(volume: Float) {
        require(volume in LektorDucking.levels)
        setPref(lektorDuckingVolumeKey, volume)
    }

    fun setLektorTimingOffsetMs(offsetMs: Int) {
        require(offsetMs in LektorTiming.offsetsMs)
        setPref(lektorTimingOffsetKey, offsetMs)
    }

    fun setLektorEdgeRate(rate: String) {
        require(rate in LektorEdgeVoiceOptions.rates)
        setPref(lektorEdgeRateKey, rate)
    }

    fun setLektorEdgePitch(pitch: String) {
        require(pitch in LektorEdgeVoiceOptions.pitches)
        setPref(lektorEdgePitchKey, pitch)
    }

    fun setLektorEdgeVolume(volume: String) {
        require(volume in LektorEdgeVoiceOptions.volumes)
        setPref(lektorEdgeVolumeKey, volume)
    }

    fun setLektorEdgeCalmMode(enabled: Boolean) = setPref(lektorEdgeCalmModeKey, enabled)

    fun setContentRules(preferences: ContentRulesPreferences) =
        setPref(contentRulesKey, json.encodeToString(preferences.rules))

    fun setContentRule(category: ContentCategory, rule: ContentRule) {
        val current = contentRulesFlow.value.rules.toMutableMap()
        current[category.key] = rule
        setContentRules(ContentRulesPreferences(current))
    }

    suspend fun getPreferencesSnapshot(): Map<String, String> =
        context.settingsDataStore.data.first().toSettingsSnapshotMap()

    suspend fun applyPreferencesSnapshot(map: Map<String, String>) {
        if (map.isEmpty()) return
        context.settingsDataStore.edit { prefs -> prefs.applySettingsSnapshotMap(map) }
    }
}
