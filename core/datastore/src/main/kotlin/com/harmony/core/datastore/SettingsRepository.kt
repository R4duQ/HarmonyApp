package com.harmony.core.datastore

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.harmony.core.common.online.OnlineMixServer
import com.harmony.core.model.EqAuto
import com.harmony.core.model.EqClarity
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.EqSettings
import com.harmony.core.model.ProEq
import com.harmony.core.model.OutputForm
import com.harmony.core.model.OutputForms
import com.harmony.core.model.ReplayGainMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** What to restore into the (empty, freshly-started) session at next launch. */
data class LastPlaybackState(
    val songIds: List<Long>,
    val index: Int,
    val positionMs: Long,
)

/** Everything the settings screens read/write, as one typed snapshot. */
data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val amoledDark: Boolean = false,
    val dynamicColors: Boolean = true,
    val chargingOnlyAnalysis: Boolean = false,
    /**
     * Albums download up to three tracks at once where the download engine
     * can (the Mornye build), back to one at a time while music plays or after
     * a source says it is asked too often. On unless switched off; the stored
     * key keeps its old name, so a choice made while it was an experiment stays.
     */
    val parallelAlbumDownloads: Boolean = true,
    /**
     * Swiping Harmony away from Recents while music plays: false (the
     * default, "strict close") stops playback and removes the notification;
     * true ("smart close") keeps playing in the background, and only a
     * paused player is closed.
     */
    val keepPlayingAfterSwipe: Boolean = false,
    val crossfadeSeconds: Int = 0,
    val replayGainMode: ReplayGainMode = ReplayGainMode.OFF,
    val eq: EqSettings = EqSettings(),
    val energySliderValue: Float? = null,
    val smartShuffleStyle: String = "BALANCED",
    val smartShuffleFamiliarity: Float = 0.55f,
    val smartShuffleDiscovery: Float = 0.45f,
    val smartShuffleVariety: Float = 0.45f,
    val userEqPresets: Map<String, List<Float>> = emptyMap(),
    /** Name of a SoulseekFormatPreference entry; kept as a String so :core:datastore stays feature-agnostic. */
    val soulseekFormatPreference: String = "FLAC_ONLY",
    /**
     * The feature flag of online mixes: off unless
     * switched on. While off, "Mix din piesa asta" is the library's mix only
     * and nothing is asked online.
     */
    val onlineMixEnabled: Boolean = false,
    /** Name of a MixSource entry (OFFLINE, ONLINE, COMBINED); used only while [onlineMixEnabled]. */
    val onlineMixSource: String = "COMBINED",
    /** Whether online mixes may download over mobile data (metered networks); Wi-Fi only by default. */
    val onlineMixOnMobileData: Boolean = false,
    /** FLAC through the lossless engine. Without it, YouTube's own AAC, or the paired library's MP3 ([onlineMixPython]). */
    val onlineMixLossless: Boolean = false,
    val onlineMixPython: Boolean = false,
    val onlineMixServer: OnlineMixServer? = null,
    val onlineMixFolder: String? = null,
    val onlineMixBitrate: Int = 256,
    /** Whether an online mix's song played to the end twice is kept in the library by itself. Off by default. */
    val onlineMixAutoKeep: Boolean = false,
    /** The artists picked on the Online page, for recommendations until enough was played. */
    val onlineArtists: List<String> = emptyList(),
    /**
     * Songs that have a Dolby Atmos version play from it when this phone has
     * a Dolby decoder. On by default; off plays every song from its own file.
     */
    val dolbyPlayback: Boolean = true,
    /**
     * Downloads also get a song's Dolby Atmos version, next to the FLAC, when
     * the source has one and this phone can play it. On by default.
     */
    val dolbyDownloads: Boolean = false,
    /** Whether the listener has completed a vinyl scrub gesture and dismissed the first-time hint. */
    val vinylScrubHintSeen: Boolean = false,
)

private val Context.settingsStore by preferencesDataStore(
    name = "harmony_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

private val Context.playbackStateStore by preferencesDataStore(
    name = "harmony_playback_state",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Preferences DataStore over one file for UI/EQ settings, plus a dedicated
 * DataStore for the last playback queue so large queues never bloat or
 * re-serialize every settings edit. EQ band gains are packed into a CSV
 * string — a full serialization framework for one 10-float list is not worth
 * the dependency weight, and the format is versioned by key name.
 */
@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @Volatile
    private var legacyQueueKeysCleaned = false

    // The pairing code grants access to the PC library and belongs only to this phone.
    private val mixPairing = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = { File(context.noBackupFilesDir, "online_mix_server.preferences_pb") },
    )

    private object Keys {
        val THEME = stringPreferencesKey("theme_mode")
        val AMOLED = booleanPreferencesKey("amoled_dark")
        val DYNAMIC = booleanPreferencesKey("dynamic_colors")
        val CHARGING_ONLY = booleanPreferencesKey("charging_only_analysis")
        val PARALLEL_DOWNLOADS = booleanPreferencesKey("experimental_parallel_downloads")
        val KEEP_PLAYING_AFTER_SWIPE = booleanPreferencesKey("keep_playing_after_swipe")
        val CROSSFADE = intPreferencesKey("crossfade_seconds")
        val REPLAYGAIN = stringPreferencesKey("replaygain_mode")
        val EQ_ENABLED = booleanPreferencesKey("eq_enabled")
        val EQ_BANDS = stringPreferencesKey("eq_bands_csv_v1")
        val EQ_STYLE = stringPreferencesKey("eq_style")
        val EQ_WINAMP_BANDS = stringPreferencesKey("eq_winamp_bands_csv_v1")

        // The native engine's equalizer (31 Hz … 16 kHz, ±12 dB).
        val EQ_BANDS_V2 = stringPreferencesKey("eq_bands_v2")
        val EQ_PREAMP_V2 = floatPreferencesKey("eq_preamp_v2")
        val EQ_AUTO = booleanPreferencesKey("eq_auto")
        val EQ_BIT_PERFECT_USB = booleanPreferencesKey("eq_bit_perfect_usb")
        val EQ_CLARITY = booleanPreferencesKey("eq_clarity_live")
        val EQ_CLARITY_INTENSITY = floatPreferencesKey("eq_clarity_intensity")
        val EQ_CLARITY_BALANCE = floatPreferencesKey("eq_clarity_balance")
        val EQ_STUDIO = stringPreferencesKey("eq_clarity_studio")
        val EQ_PRO = stringPreferencesKey("eq_pro")
        val ENERGY = floatPreferencesKey("energy_slider") // -1 sentinel = off
        val SOULSEEK_FORMAT = stringPreferencesKey("soulseek_format_preference")
        val ONLINE_MIX = booleanPreferencesKey("online_mix_enabled")
        val ONLINE_MIX_SOURCE = stringPreferencesKey("online_mix_source")
        val ONLINE_MIX_MOBILE = booleanPreferencesKey("online_mix_mobile_data")
        val ONLINE_MIX_LOSSLESS = booleanPreferencesKey("online_mix_lossless")
        val ONLINE_MIX_PYTHON = booleanPreferencesKey("online_mix_python")
        val ONLINE_MIX_SERVER = stringPreferencesKey("online_mix_server")
        val ONLINE_MIX_FOLDER = stringPreferencesKey("online_mix_phone_folder")
        val ONLINE_MIX_BITRATE = intPreferencesKey("online_mix_bitrate")
        val ONLINE_MIX_AUTO_KEEP = booleanPreferencesKey("online_mix_auto_keep")
        val ONLINE_ARTISTS = stringPreferencesKey("online_artists")
        val DOLBY_PLAYBACK = booleanPreferencesKey("dolby_playback")
        val DOLBY_DOWNLOADS = booleanPreferencesKey("dolby_downloads")
        val VINYL_SCRUB_HINT_SEEN = booleanPreferencesKey("vinyl_scrub_hint_seen")
        val SMART_SHUFFLE_STYLE = stringPreferencesKey("smart_shuffle_style_v2")
        val SMART_SHUFFLE_FAMILIARITY = floatPreferencesKey("smart_shuffle_familiarity_v2")
        val SMART_SHUFFLE_DISCOVERY = floatPreferencesKey("smart_shuffle_discovery_v2")
        val SMART_SHUFFLE_VARIETY = floatPreferencesKey("smart_shuffle_variety_v2")
        val EQ_USER_PRESETS = stringPreferencesKey("eq_user_presets_v1") // "name=csv;name=csv"
        val OUTPUT_FORMS = stringPreferencesKey("output_forms_v1") // one "FORM<tab>device name" per line
        val AUTO_EQ_TONE = booleanPreferencesKey("auto_eq_tone") // the old Auto; carried into EQ_AUTO
        val LAST_QUEUE_IDS = stringPreferencesKey("last_queue_song_ids") // csv of Longs
        val LAST_QUEUE_INDEX = intPreferencesKey("last_queue_index")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
    }

    val settings: Flow<UserSettings> = combine(context.settingsStore.data, mixPairing.data) { p, privatePrefs ->
        UserSettings(
            themeMode = p[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
            amoledDark = p[Keys.AMOLED] ?: false,
            dynamicColors = p[Keys.DYNAMIC] ?: true,
            chargingOnlyAnalysis = p[Keys.CHARGING_ONLY] ?: false,
            parallelAlbumDownloads = p[Keys.PARALLEL_DOWNLOADS] ?: true,
            keepPlayingAfterSwipe = p[Keys.KEEP_PLAYING_AFTER_SWIPE] ?: false,
            crossfadeSeconds = (p[Keys.CROSSFADE] ?: 0).coerceIn(0, 12),
            replayGainMode = p[Keys.REPLAYGAIN]
                ?.let { runCatching { ReplayGainMode.valueOf(it) }.getOrNull() }
                ?: ReplayGainMode.OFF,
            eq = readEq(p),
            energySliderValue = p[Keys.ENERGY]?.takeIf { it >= 0f },
            soulseekFormatPreference = p[Keys.SOULSEEK_FORMAT] ?: "FLAC_ONLY",
            smartShuffleStyle = p[Keys.SMART_SHUFFLE_STYLE] ?: "BALANCED",
            smartShuffleFamiliarity = (p[Keys.SMART_SHUFFLE_FAMILIARITY] ?: 0.55f).coerceIn(0f, 1f),
            smartShuffleDiscovery = (p[Keys.SMART_SHUFFLE_DISCOVERY] ?: 0.45f).coerceIn(0f, 1f),
            smartShuffleVariety = (p[Keys.SMART_SHUFFLE_VARIETY] ?: 0.45f).coerceIn(0f, 1f),
            userEqPresets = decodePresets(p[Keys.EQ_USER_PRESETS]),
            onlineMixEnabled = p[Keys.ONLINE_MIX] ?: false,
            onlineMixSource = p[Keys.ONLINE_MIX_SOURCE] ?: "COMBINED",
            onlineMixOnMobileData = p[Keys.ONLINE_MIX_MOBILE] ?: false,
            onlineMixLossless = p[Keys.ONLINE_MIX_LOSSLESS] ?: false,
            onlineMixPython = p[Keys.ONLINE_MIX_PYTHON] ?: false,
            onlineMixServer = privatePrefs[Keys.ONLINE_MIX_SERVER]?.let(OnlineMixServer::parse),
            onlineMixFolder = privatePrefs[Keys.ONLINE_MIX_FOLDER],
            onlineMixBitrate = if (p[Keys.ONLINE_MIX_BITRATE] == 320) 320 else 256,
            onlineMixAutoKeep = p[Keys.ONLINE_MIX_AUTO_KEEP] ?: false,
            onlineArtists = p[Keys.ONLINE_ARTISTS].orEmpty().lines().filter { it.isNotBlank() },
            dolbyPlayback = p[Keys.DOLBY_PLAYBACK] ?: true,
            dolbyDownloads = p[Keys.DOLBY_DOWNLOADS] ?: false,
            vinylScrubHintSeen = p[Keys.VINYL_SCRUB_HINT_SEEN] ?: false,
        )
    }

    /**
     * The equalizer as the native engine runs it. Listeners coming from the
     * old Winamp equalizer keep their curve, moved onto the new bands
     * (EqAuto.fromWinampBands), and the old Auto's switch; the preamp starts
     * at 0 because the engine now makes its own headroom.
     */
    private fun readEq(p: Preferences): EqSettings {
        val bands = csv(p[Keys.EQ_BANDS_V2])
            ?: csv(p[Keys.EQ_WINAMP_BANDS])?.let(EqAuto::fromWinampBands)
            ?: csv(p[Keys.EQ_BANDS])?.takeIf { p[Keys.EQ_STYLE] == null || p[Keys.EQ_STYLE] == "HARMONY" }
        return EqSettings(
            enabled = p[Keys.EQ_ENABLED] ?: false,
            bandGainsDb = EqSettings.sanitize(bands),
            preampDb = (p[Keys.EQ_PREAMP_V2]?.takeIf { it.isFinite() } ?: 0f)
                .coerceIn(-EqSettings.MAX_PREAMP_DB, EqSettings.MAX_PREAMP_DB),
            auto = p[Keys.EQ_AUTO] ?: p[Keys.AUTO_EQ_TONE] ?: false,
            bitPerfectUsb = p[Keys.EQ_BIT_PERFECT_USB] ?: false,
            clarity = p[Keys.EQ_CLARITY] ?: false,
            clarityIntensity = EqClarity.intensity(p[Keys.EQ_CLARITY_INTENSITY] ?: EqClarity.DEFAULT_INTENSITY),
            clarityBalance = EqClarity.balance(p[Keys.EQ_CLARITY_BALANCE] ?: 0f),
            studio = ClarityStudio.decode(p[Keys.EQ_STUDIO]) ?: if (p[Keys.EQ_CLARITY] == true ||
                p[Keys.EQ_CLARITY_INTENSITY]?.let { it != EqClarity.DEFAULT_INTENSITY } == true ||
                (p[Keys.EQ_CLARITY_BALANCE] ?: 0f) != 0f
            ) ClarityStudio.fromAndroid(
                p[Keys.EQ_CLARITY_INTENSITY] ?: EqClarity.DEFAULT_INTENSITY,
                p[Keys.EQ_CLARITY_BALANCE] ?: 0f,
            ) else ClarityStudio(),
            pro = ProEq.decode(p[Keys.EQ_PRO]),
        )
    }

    private fun csv(raw: String?): List<Float>? =
        raw?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == EqSettings.BAND_COUNT }

    /** The kind of device the listener picked for each output, keyed by [OutputForms.key]. */
    val outputForms: Flow<Map<String, OutputForm>> = context.settingsStore.data.map { decodeForms(it[Keys.OUTPUT_FORMS]) }

    /** Saves what kind of device [name] is; null goes back to Harmony's own guess. */
    suspend fun setOutputForm(name: String, form: OutputForm?) = edit { p ->
        val key = OutputForms.key(name).replace('\t', ' ').replace('\n', ' ')
        if (key.isBlank()) return@edit
        val forms = decodeForms(p[Keys.OUTPUT_FORMS]).toMutableMap()
        if (form == null) forms.remove(key) else forms[key] = form
        p[Keys.OUTPUT_FORMS] = forms.entries.joinToString("\n") { (device, kind) -> "${kind.name}\t$device" }
    }

    private fun decodeForms(raw: String?): Map<String, OutputForm> =
        raw?.lines()?.mapNotNull { line ->
            val kind = runCatching { OutputForm.valueOf(line.substringBefore('\t')) }.getOrNull() ?: return@mapNotNull null
            line.substringAfter('\t', "").takeIf { it.isNotBlank() }?.let { it to kind }
        }?.toMap() ?: emptyMap()

    private fun decodePresets(raw: String?): Map<String, List<Float>> =
        raw?.split(';')?.mapNotNull { entry ->
            val (name, csv) = entry.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            val gains = csv.split(',').mapNotNull { it.toFloatOrNull() }
            if (gains.size == EqSettings.BAND_COUNT) name to gains else null
        }?.toMap() ?: emptyMap()

    suspend fun setThemeMode(mode: ThemeMode) = edit { it[Keys.THEME] = mode.name }
    suspend fun setAmoledDark(on: Boolean) = edit { it[Keys.AMOLED] = on }
    suspend fun setDynamicColors(on: Boolean) = edit { it[Keys.DYNAMIC] = on }
    suspend fun setChargingOnlyAnalysis(on: Boolean) = edit { it[Keys.CHARGING_ONLY] = on }
    suspend fun setParallelAlbumDownloads(on: Boolean) = edit { it[Keys.PARALLEL_DOWNLOADS] = on }

    suspend fun setKeepPlayingAfterSwipe(on: Boolean) = edit { it[Keys.KEEP_PLAYING_AFTER_SWIPE] = on }
    suspend fun setCrossfadeSeconds(seconds: Int) = edit { it[Keys.CROSSFADE] = seconds.coerceIn(0, 12) }
    suspend fun setReplayGainMode(mode: ReplayGainMode) = edit { it[Keys.REPLAYGAIN] = mode.name }
    suspend fun setEnergySlider(value: Float?) = edit { it[Keys.ENERGY] = value ?: -1f }
    suspend fun setSoulseekFormatPreference(name: String) = edit { it[Keys.SOULSEEK_FORMAT] = name }
    suspend fun setOnlineMixEnabled(on: Boolean) = edit { it[Keys.ONLINE_MIX] = on }
    suspend fun setOnlineMixSource(name: String) = edit { it[Keys.ONLINE_MIX_SOURCE] = name }
    suspend fun setOnlineMixOnMobileData(on: Boolean) = edit { it[Keys.ONLINE_MIX_MOBILE] = on }
    suspend fun setOnlineMixEngine(lossless: Boolean, python: Boolean) = edit {
        it[Keys.ONLINE_MIX_LOSSLESS] = lossless
        it[Keys.ONLINE_MIX_PYTHON] = python
    }
    suspend fun setOnlineMixServer(server: OnlineMixServer?) {
        mixPairing.edit {
            if (server == null) it.remove(Keys.ONLINE_MIX_SERVER) else it[Keys.ONLINE_MIX_SERVER] = server.code
        }
    }
    suspend fun setOnlineMixFolder(uri: String?) {
        mixPairing.edit {
            if (uri == null) it.remove(Keys.ONLINE_MIX_FOLDER) else it[Keys.ONLINE_MIX_FOLDER] = uri
        }
    }

    suspend fun setOnlineMixBitrate(bitrate: Int) = edit {
        require(bitrate == 256 || bitrate == 320)
        it[Keys.ONLINE_MIX_BITRATE] = bitrate
    }
    suspend fun setOnlineMixAutoKeep(on: Boolean) = edit { it[Keys.ONLINE_MIX_AUTO_KEEP] = on }
    suspend fun setOnlineArtists(names: List<String>) = edit { it[Keys.ONLINE_ARTISTS] = names.joinToString("\n") }
    suspend fun setDolbyPlayback(on: Boolean) = edit { it[Keys.DOLBY_PLAYBACK] = on }
    suspend fun setDolbyDownloads(on: Boolean) = edit { it[Keys.DOLBY_DOWNLOADS] = on }
    suspend fun markVinylScrubHintSeen() = edit { it[Keys.VINYL_SCRUB_HINT_SEEN] = true }
    suspend fun setSmartShuffleStyle(style: String) = edit { it[Keys.SMART_SHUFFLE_STYLE] = style }
    suspend fun setSmartShuffleFamiliarity(value: Float) = edit {
        it[Keys.SMART_SHUFFLE_FAMILIARITY] = value.coerceIn(0f, 1f)
    }
    suspend fun setSmartShuffleDiscovery(value: Float) = edit {
        it[Keys.SMART_SHUFFLE_DISCOVERY] = value.coerceIn(0f, 1f)
    }
    suspend fun setSmartShuffleVariety(value: Float) = edit {
        it[Keys.SMART_SHUFFLE_VARIETY] = value.coerceIn(0f, 1f)
    }
    suspend fun setSmartShuffleProfile(
        style: String,
        familiarity: Float,
        discovery: Float,
        variety: Float,
    ) = edit {
        it[Keys.SMART_SHUFFLE_STYLE] = style
        it[Keys.SMART_SHUFFLE_FAMILIARITY] = familiarity.coerceIn(0f, 1f)
        it[Keys.SMART_SHUFFLE_DISCOVERY] = discovery.coerceIn(0f, 1f)
        it[Keys.SMART_SHUFFLE_VARIETY] = variety.coerceIn(0f, 1f)
    }

    suspend fun saveUserEqPreset(name: String, gains: List<Float>) = edit { p ->
        val safe = name.replace('=', ' ').replace(';', ' ').trim().take(24)
        if (safe.isBlank() || gains.size != EqSettings.BAND_COUNT) return@edit
        val current = decodePresets(p[Keys.EQ_USER_PRESETS]).toMutableMap()
        current[safe] = gains
        p[Keys.EQ_USER_PRESETS] = current.entries
            .joinToString(";") { entry -> entry.key + "=" + entry.value.joinToString(",") }
    }

    suspend fun deleteUserEqPreset(name: String) = edit { p ->
        val current = decodePresets(p[Keys.EQ_USER_PRESETS]).toMutableMap()
        current.remove(name)
        p[Keys.EQ_USER_PRESETS] = current.entries
            .joinToString(";") { entry -> entry.key + "=" + entry.value.joinToString(",") }
    }

    /**
     * Persisted once, right when the app is closed (see PlaybackService.
     * onTaskRemoved), and read once at the next cold start — this is what
     * lets Harmony behave like a podcast app rather than a continuous
     * background player: closing stops playback, reopening restores exactly
     * where you were without auto-resuming.
     */
    suspend fun saveLastPlaybackState(songIds: List<Long>, index: Int, positionMs: Long) {
        val safeIndex = if (songIds.isEmpty()) 0 else index.coerceIn(0, songIds.lastIndex)
        val safePositionMs = positionMs.coerceAtLeast(0L)
        context.playbackStateStore.edit {
            it[Keys.LAST_QUEUE_IDS] = songIds.joinToString(",")
            it[Keys.LAST_QUEUE_INDEX] = safeIndex
            it[Keys.LAST_POSITION_MS] = safePositionMs
        }
        clearLegacyPlaybackStateIfPresent()
    }

    suspend fun getLastPlaybackState(): LastPlaybackState? {
        val playbackPrefs = context.playbackStateStore.data.first()
        val rawIds = playbackPrefs[Keys.LAST_QUEUE_IDS]
        if (rawIds != null) {
            return parseLastPlaybackState(
                rawIds = rawIds,
                rawIndex = playbackPrefs[Keys.LAST_QUEUE_INDEX],
                rawPositionMs = playbackPrefs[Keys.LAST_POSITION_MS],
            )
        }
        // One-time migration from older versions that stored queue keys in harmony_settings.
        val legacyPrefs = context.settingsStore.data.first()
        val legacyRawIds = legacyPrefs[Keys.LAST_QUEUE_IDS] ?: return null
        val state = parseLastPlaybackState(
            rawIds = legacyRawIds,
            rawIndex = legacyPrefs[Keys.LAST_QUEUE_INDEX],
            rawPositionMs = legacyPrefs[Keys.LAST_POSITION_MS],
        )
        if (state != null) {
            context.playbackStateStore.edit {
                it[Keys.LAST_QUEUE_IDS] = state.songIds.joinToString(",")
                it[Keys.LAST_QUEUE_INDEX] = state.index
                it[Keys.LAST_POSITION_MS] = state.positionMs
            }
        }
        clearLegacyPlaybackStateIfPresent()
        return state
    }

    private fun parseLastPlaybackState(
        rawIds: String,
        rawIndex: Int?,
        rawPositionMs: Long?,
    ): LastPlaybackState? {
        val ids = rawIds.split(",").mapNotNull { it.toLongOrNull() }
        if (ids.isEmpty()) return null
        return LastPlaybackState(
            songIds = ids,
            index = (rawIndex ?: 0).coerceIn(0, ids.lastIndex),
            positionMs = (rawPositionMs ?: 0L).coerceAtLeast(0L),
        )
    }

    private suspend fun clearLegacyPlaybackStateIfPresent() {
        if (legacyQueueKeysCleaned) return
        val prefs = context.settingsStore.data.first()
        if (
            prefs.contains(Keys.LAST_QUEUE_IDS) ||
            prefs.contains(Keys.LAST_QUEUE_INDEX) ||
            prefs.contains(Keys.LAST_POSITION_MS)
        ) {
            context.settingsStore.edit {
                it.remove(Keys.LAST_QUEUE_IDS)
                it.remove(Keys.LAST_QUEUE_INDEX)
                it.remove(Keys.LAST_POSITION_MS)
            }
        }
        legacyQueueKeysCleaned = true
    }

    suspend fun setEq(eq: EqSettings) = edit {
        it[Keys.EQ_ENABLED] = eq.enabled
        it[Keys.EQ_BANDS_V2] = EqSettings.sanitize(eq.bandGainsDb).joinToString(",")
        it[Keys.EQ_PREAMP_V2] = eq.preampDb.takeIf { v -> v.isFinite() }
            ?.coerceIn(-EqSettings.MAX_PREAMP_DB, EqSettings.MAX_PREAMP_DB) ?: 0f
        it[Keys.EQ_AUTO] = eq.auto
        it[Keys.EQ_BIT_PERFECT_USB] = eq.bitPerfectUsb
        it[Keys.EQ_CLARITY] = eq.clarity
        it[Keys.EQ_CLARITY_INTENSITY] = EqClarity.intensity(eq.clarityIntensity)
        it[Keys.EQ_CLARITY_BALANCE] = EqClarity.balance(eq.clarityBalance)
        it[Keys.EQ_STUDIO] = eq.studio.encode()
        it[Keys.EQ_PRO] = eq.pro.safe().encode()
    }

    private suspend inline fun edit(
        crossinline block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit,
    ) {
        context.settingsStore.edit { block(it) }
    }
}
