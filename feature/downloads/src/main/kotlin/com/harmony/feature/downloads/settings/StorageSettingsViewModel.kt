package com.harmony.feature.downloads.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.feature.downloads.MusicDownloadRepository
import com.harmony.feature.downloads.SoulseekClient
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SoulseekShareIndexer
import com.harmony.feature.downloads.SoulseekSharedFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import javax.inject.Inject

/** Where new music goes (docs/redesign/11-download-rules.md, R17). */
sealed interface MusicFolder {
    val label: String

    /** Music/Harmony/Downloads, through MediaStore. */
    data class Default(override val label: String) : MusicFolder

    /** A folder the listener chose, which Harmony can still write to. */
    data class Chosen(override val label: String) : MusicFolder

    /** A chosen folder Android no longer lets Harmony write to. */
    data class Lost(override val label: String) : MusicFolder
}

/** What is shared back on Soulseek. */
sealed interface UploadFolder {
    data object Off : UploadFolder

    /** The folder is being read; [label] is null until the first read ends. */
    data class Reading(val label: String?) : UploadFolder

    data class Sharing(val label: String, val songs: Int, val truncated: Boolean) : UploadFolder

    /** Chosen and read, but Soulseek is not connected, so nobody sees it yet. */
    data class Waiting(val label: String) : UploadFolder
}

/** A choice Android refused: said once, as a toast. */
enum class StorageNotice { MUSIC_FOLDER_REFUSED, UPLOAD_FOLDER_REFUSED }

data class StorageState(
    val music: MusicFolder = MusicFolder.Default(MusicFolders.DEFAULT_LABEL),
    val upload: UploadFolder = UploadFolder.Off,
    val notice: StorageNotice? = null,
)

/** The two cards' states from what the repository and Soulseek report. Pure, so it is tested on its own. */
object MusicFolders {
    const val DEFAULT_LABEL = "Music/Harmony/Downloads"

    fun music(chosen: Boolean, label: String, canWrite: Boolean): MusicFolder = when {
        !chosen -> MusicFolder.Default(label)
        canWrite -> MusicFolder.Chosen(label)
        else -> MusicFolder.Lost(label)
    }

    fun upload(shared: SoulseekSharedFolder?, reading: Boolean, connected: Boolean): UploadFolder = when {
        reading -> UploadFolder.Reading(shared?.displayName)
        shared == null -> UploadFolder.Off
        !connected -> UploadFolder.Waiting(shared.displayName)
        else -> UploadFolder.Sharing(shared.displayName, shared.fileCount, shared.truncated)
    }
}

/** The download folder, as the repository keeps it. */
internal interface MusicFolderStore {
    fun chosen(): Boolean
    fun label(): String
    fun canWrite(): Boolean
    /** Takes lasting read and write access; throws when Android refuses it. */
    fun choose(uri: Uri)
    fun useDefault()
}

/** The Soulseek share, as the client keeps it. */
internal interface UploadFolderStore {
    val shared: StateFlow<SoulseekSharedFolder?>
    val reading: StateFlow<Boolean>
    val connected: Flow<Boolean>
    /** Takes lasting read access; false when Android refuses it. */
    fun keepReading(uri: Uri): Boolean
    fun share(uri: Uri)
    fun stop()
}

/**
 * Settings › Adding music › Where music is saved: the folder new music goes
 * to, and the folder shared on Soulseek. The only place either is chosen.
 *
 * Android's folder grants are not observable, so [refresh] re-reads the
 * download folder whenever Settings comes back to the front.
 */
@HiltViewModel
class StorageSettingsViewModel internal constructor(
    private val music: MusicFolderStore,
    private val upload: UploadFolderStore,
) : ViewModel() {

    @Inject constructor(
        repository: MusicDownloadRepository,
        soulseek: SoulseekClient,
        @ApplicationContext context: Context,
    ) : this(RealMusicFolderStore(repository), RealUploadFolderStore(soulseek, context))

    private val musicFolder = MutableStateFlow(readMusic())
    private val notice = MutableStateFlow<StorageNotice?>(null)

    val state: StateFlow<StorageState> = combine(
        musicFolder,
        combine(upload.shared, upload.reading, upload.connected, MusicFolders::upload),
        notice,
    ) { musicFolder, uploadFolder, notice -> StorageState(musicFolder, uploadFolder, notice) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, StorageState(musicFolder.value))

    fun refresh() {
        musicFolder.value = readMusic()
    }

    fun chooseMusicFolder(uri: Uri) {
        runCatching { music.choose(uri) }.onFailure { notice.value = StorageNotice.MUSIC_FOLDER_REFUSED }
        refresh()
    }

    fun useDefaultMusicFolder() {
        music.useDefault()
        refresh()
    }

    fun shareFolder(uri: Uri) {
        if (upload.keepReading(uri)) upload.share(uri) else notice.value = StorageNotice.UPLOAD_FOLDER_REFUSED
    }

    fun stopSharing() = upload.stop()

    fun noticeShown() = notice.update { null }

    private fun readMusic(): MusicFolder = MusicFolders.music(music.chosen(), music.label(), music.canWrite())
}

internal class RealMusicFolderStore(private val repository: MusicDownloadRepository) : MusicFolderStore {
    override fun chosen() = repository.hasCustomDownloadFolder()
    override fun label() = repository.downloadFolderLabel()
    override fun canWrite() = !repository.downloadFolderAccessLost()
    override fun choose(uri: Uri) = repository.selectDownloadFolder(uri)
    override fun useDefault() = repository.useDefaultDownloadFolder()
}

internal class RealUploadFolderStore(
    private val soulseek: SoulseekClient,
    private val context: Context,
) : UploadFolderStore {
    override val shared get() = soulseek.sharedFolder
    override val reading get() = soulseek.indexingShare
    override val connected = soulseek.connectionState.map { it.status == SoulseekConnectionStatus.CONNECTED }

    // The grant can only be taken from the exact Uri the picker returned;
    // without it the share dies with the Activity, silently, on the next start.
    override fun keepReading(uri: Uri) = runCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.isSuccess

    override fun share(uri: Uri) = soulseek.setSharedFolder(uri, SoulseekShareIndexer.treeDisplayName(uri))
    override fun stop() = soulseek.clearSharedFolder()
}
