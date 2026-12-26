package com.harmony.domain.analysis.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Lifecycle state of the optional on-demand Discogs-EffNet ONNX model. */
sealed interface DiscogsModelState {
    data object NotInstalled : DiscogsModelState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : DiscogsModelState
    data class Ready(val sizeBytes: Long, val indexedSongs: Int) : DiscogsModelState
    data class Error(val message: String) : DiscogsModelState
}

/**
 * Manages the optional 18 MB Discogs-EffNet ONNX model stored in app files so
 * the APK stays small and users opt in to semantic audio understanding.
 */
interface DiscogsModelManager {
    val state: StateFlow<DiscogsModelState>
    val isAvailable: Boolean
    fun modelFilePath(): String?
    suspend fun downloadModel()
    suspend fun deleteModel()
    suspend fun refreshIndexedCount()

    object NoOp : DiscogsModelManager {
        private val _state = MutableStateFlow<DiscogsModelState>(DiscogsModelState.NotInstalled)
        override val state: StateFlow<DiscogsModelState> = _state
        override val isAvailable: Boolean = false
        override fun modelFilePath(): String? = null
        override suspend fun downloadModel() {}
        override suspend fun deleteModel() {}
        override suspend fun refreshIndexedCount() {}
    }
}
