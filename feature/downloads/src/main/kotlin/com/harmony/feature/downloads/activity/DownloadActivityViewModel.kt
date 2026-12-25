package com.harmony.feature.downloads.activity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.playback.PlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The Activity pill, sheet and Downloads page read the same [DownloadActivitySource]. */
@HiltViewModel
class DownloadActivityViewModel @Inject constructor(
    private val source: DownloadActivitySource,
    private val library: LibraryRepository,
    private val playback: PlaybackController,
) : ViewModel() {
    val activity: StateFlow<DownloadActivity> = source.activity

    fun act(item: ActivityItem) = source.act(item)
    fun skip(item: ActivityItem) = source.skip(item)
    fun pauseAll() = source.pauseAll()
    fun resumeAll() = source.resumeAll()
    fun retryAll() = source.retryAll()

    /** Plays a song that was just added, on its own. */
    fun play(songId: Long) {
        viewModelScope.launch {
            val song = runCatching { library.songById(songId) }.getOrNull() ?: return@launch
            playback.setQueue(listOf(song))
        }
    }
}
