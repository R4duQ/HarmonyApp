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
 * Settings › Adding music › Only on Wi-Fi. When on, the download queue waits
 * for an unmetered network, and an album's Get options start with Wi-Fi only
 * ticked (the listener can still untick it for that one album). Off on a new
 * install.
 */
interface WifiOnlyStore {
    val on: StateFlow<Boolean>
    fun set(on: Boolean)
}

@Singleton
class WifiOnly internal constructor(private val prefs: SharedPreferences) : WifiOnlyStore {
    @Inject constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE))

    private val state = MutableStateFlow(prefs.getBoolean(KEY, false))
    override val on: StateFlow<Boolean> = state.asStateFlow()

    override fun set(on: Boolean) {
        prefs.edit().putBoolean(KEY, on).apply()
        state.value = on
    }

    companion object {
        const val PREFERENCES = "harmony_download_network"
        const val KEY = "wifi_only"
    }
}
