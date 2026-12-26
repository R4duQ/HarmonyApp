package com.harmony.data.analysis.discogs

import android.content.Context
import com.harmony.core.common.coroutines.DispatcherProvider
import com.harmony.domain.analysis.repository.AnalysisTrigger
import com.harmony.domain.analysis.repository.DiscogsModelManager
import com.harmony.domain.analysis.repository.DiscogsModelState
import com.harmony.domain.analysis.repository.SemanticVectorStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Downloads, validates, tracks, and removes the optional ~18 MB
 * `discogs-effnet-bsdynamic-1.onnx` model stored inside app files.
 */
@Singleton
class DiscogsModelManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runner: DiscogsEffNetRunner,
    private val semanticVectors: SemanticVectorStore,
    private val analysisTrigger: AnalysisTrigger,
    private val dispatchers: DispatcherProvider,
) : DiscogsModelManager {

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val modelFile: File get() = File(context.filesDir, "models/$MODEL_FILE_NAME")

    private val _state = MutableStateFlow<DiscogsModelState>(
        if (modelFile.exists() && modelFile.length() >= MIN_VALID_BYTES) {
            DiscogsModelState.Ready(modelFile.length(), 0)
        } else {
            DiscogsModelState.NotInstalled
        },
    )
    override val state: StateFlow<DiscogsModelState> = _state.asStateFlow()

    override val isAvailable: Boolean
        get() = modelFile.exists() && modelFile.length() >= MIN_VALID_BYTES

    init {
        if (isAvailable) {
            scope.launch { refreshIndexedCount() }
        }
    }

    override fun modelFilePath(): String? = modelFile.takeIf { it.exists() && it.length() >= MIN_VALID_BYTES }?.absolutePath

    override suspend fun refreshIndexedCount() {
        val file = modelFile
        if (!file.exists() || file.length() < MIN_VALID_BYTES) return
        val count = runCatching { withContext(dispatchers.io) { semanticVectors.countMeasured() } }
            .getOrElse { return }
        if (_state.value is DiscogsModelState.Ready) {
            _state.value = DiscogsModelState.Ready(file.length(), count)
        }
    }

    /** Runs in the manager's own scope, so leaving Settings doesn't cut it short. */
    override suspend fun downloadModel() = scope.launch { mutex.withLock { download() } }.join()

    private suspend fun download() {
        val target = modelFile
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$MODEL_FILE_NAME.tmp")
        _state.value = DiscogsModelState.Downloading(0L, EXPECTED_BYTES)
        try {
            withContext(dispatchers.io) {
                val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                }
                try {
                    val status = connection.responseCode
                    if (status !in 200..299) {
                        error("Server returned HTTP $status")
                    }
                    val total = connection.contentLengthLong.takeIf { it > 0L } ?: EXPECTED_BYTES
                    var downloaded = 0L
                    var lastReport = 0L
                    connection.inputStream.use { input ->
                        tmp.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                if (downloaded - lastReport >= REPORT_STEP_BYTES || downloaded >= total) {
                                    lastReport = downloaded
                                    _state.value = DiscogsModelState.Downloading(downloaded, total)
                                }
                            }
                        }
                    }
                    if (tmp.length() < MIN_VALID_BYTES) {
                        error("Downloaded file is incomplete (${tmp.length()} bytes)")
                    }
                    if (!runner.validateModel(tmp.absolutePath)) {
                        error("Downloaded model failed ONNX validation")
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                } finally {
                    connection.disconnect()
                }
            }
            val indexed = runCatching { withContext(dispatchers.io) { semanticVectors.countMeasured() } }.getOrDefault(0)
            _state.value = DiscogsModelState.Ready(target.length(), indexed)
            analysisTrigger.scheduleNow()
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            _state.value = DiscogsModelState.Error(e.message ?: "Download failed")
        }
    }

    override suspend fun deleteModel() = mutex.withLock {
        runner.closeSession()
        withContext(dispatchers.io) {
            runCatching { modelFile.delete() }
            runCatching { File(modelFile.parentFile, "$MODEL_FILE_NAME.tmp").delete() }
            runCatching { semanticVectors.clear() }
        }
        _state.value = DiscogsModelState.NotInstalled
    }

    companion object {
        const val MODEL_FILE_NAME = "discogs-effnet-bsdynamic-1.onnx"
        const val MODEL_URL =
            "https://essentia.upf.edu/models/feature-extractors/discogs-effnet/discogs-effnet-bsdynamic-1.onnx"
        const val EXPECTED_BYTES = 18_027_718L
        const val MIN_VALID_BYTES = 10_000_000L
        private const val REPORT_STEP_BYTES = 128L * 1024L
    }
}
