package com.harmony.feature.downloads

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The highest quality Harmony asks for (11-download-rules.md R3, decision 5),
 * set in Settings › Adding music. A new install asks for Hi-Res up to
 * 24-bit / 96 kHz; a listener who already saved a format keeps it, since it
 * lives under the same key the old Get music page wrote.
 */
interface QualityCeilingStore {
    val ceiling: StateFlow<SpotiFlacOutputFormat>
    fun set(format: SpotiFlacOutputFormat)
}

@Singleton
class QualityCeiling internal constructor(private val prefs: SharedPreferences) : QualityCeilingStore {
    @Inject constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE))

    private val state = MutableStateFlow(read())
    override val ceiling: StateFlow<SpotiFlacOutputFormat> = state.asStateFlow()

    override fun set(format: SpotiFlacOutputFormat) {
        prefs.edit().putString(KEY, format.name).apply()
        state.value = format
    }

    private fun read(): SpotiFlacOutputFormat =
        prefs.getString(KEY, null)?.let { saved -> SpotiFlacOutputFormat.entries.firstOrNull { it.name == saved } }
            ?: DEFAULT

    companion object {
        /** The same file and key the Get music page and the Spotify import kept the format in. */
        const val PREFERENCES = "harmony_spotiflac_ui"
        const val KEY = "spotiflac_output_format"
        val DEFAULT = SpotiFlacOutputFormat.FLAC_HI_RES_96
    }
}
