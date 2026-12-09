package com.harmony.feature.downloads.settings

import android.net.Uri
import com.harmony.feature.downloads.SoulseekSharedFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StorageSettingsViewModelTest {
    private class Music : MusicFolderStore {
        var chosen: String? = null
        var writable = true
        var refuse = false
        override fun chosen() = chosen != null
        override fun label() = chosen ?: MusicFolders.DEFAULT_LABEL
        override fun canWrite() = writable
        override fun choose(uri: Uri) {
            if (refuse) throw SecurityException("no lasting grant")
            chosen = uri.lastPathSegment
            writable = true
        }
        override fun useDefault() { chosen = null }
    }

    private class Upload : UploadFolderStore {
        override val shared = MutableStateFlow<SoulseekSharedFolder?>(null)
        override val reading = MutableStateFlow(false)
        override val connected = MutableStateFlow(true)
        var refuse = false
        val shares = mutableListOf<Uri>()
        override fun keepReading(uri: Uri) = !refuse
        override fun share(uri: Uri) { shares += uri }
        override fun stop() { shared.value = null }
    }

    private val music = Music()
    private val upload = Upload()

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private fun vm() = StorageSettingsViewModel(music, upload)

    private fun folder(name: String, files: Int, truncated: Boolean = false) = SoulseekSharedFolder(
        treeUri = "content://tree/$name", displayName = name,
        entries = List(files) { com.harmony.feature.downloads.SharedEntry(
            documentUri = "content://doc/$it", virtualPath = "$name\\$it.flac", sizeBytes = 1) },
        truncated = truncated,
    )

    @Test fun `nothing chosen is the default folder, and nothing shared`() {
        val state = vm().state.value
        assertEquals(MusicFolder.Default("Music/Harmony/Downloads"), state.music)
        assertEquals(UploadFolder.Off, state.upload)
        assertNull(state.notice)
    }

    @Test fun `choosing a folder shows it, and back to default undoes it`() {
        val vm = vm()
        vm.chooseMusicFolder(Uri.parse("content://tree/SD card%2FMusic%2FFLAC"))
        assertEquals(MusicFolder.Chosen("SD card/Music/FLAC"), vm.state.value.music)
        vm.useDefaultMusicFolder()
        assertEquals(MusicFolder.Default("Music/Harmony/Downloads"), vm.state.value.music)
    }

    @Test fun `a folder Android stopped letting Harmony write to is lost, seen when Settings comes back`() {
        music.chosen = "SD card/Music/FLAC"
        val vm = vm()
        assertEquals(MusicFolder.Chosen("SD card/Music/FLAC"), vm.state.value.music)
        music.writable = false // the card was taken out while Harmony was in the background
        vm.refresh()
        assertEquals(MusicFolder.Lost("SD card/Music/FLAC"), vm.state.value.music)
        vm.chooseMusicFolder(Uri.parse("content://tree/Music%2FHarmony"))
        assertEquals(MusicFolder.Chosen("Music/Harmony"), vm.state.value.music)
    }

    @Test fun `a refused folder keeps the old one and says so once`() {
        music.refuse = true
        val vm = vm()
        vm.chooseMusicFolder(Uri.parse("content://tree/Elsewhere"))
        assertEquals(MusicFolder.Default("Music/Harmony/Downloads"), vm.state.value.music)
        assertEquals(StorageNotice.MUSIC_FOLDER_REFUSED, vm.state.value.notice)
        vm.noticeShown()
        assertNull(vm.state.value.notice)
    }

    @Test fun `sharing reads the folder, then counts its songs, then stops`() {
        val vm = vm()
        val uri = Uri.parse("content://tree/Music%2FShared")
        vm.shareFolder(uri)
        assertEquals(listOf(uri), upload.shares)
        upload.reading.value = true
        assertEquals(UploadFolder.Reading(null), vm.state.value.upload)
        upload.shared.value = folder("Music/Shared", 3, truncated = true)
        upload.reading.value = false
        assertEquals(UploadFolder.Sharing("Music/Shared", 3, truncated = true), vm.state.value.upload)
        vm.stopSharing()
        assertEquals(UploadFolder.Off, vm.state.value.upload)
    }

    @Test fun `a shared folder waits while Soulseek is not connected`() {
        upload.shared.value = folder("Music/Shared", 2)
        upload.connected.value = false
        val vm = vm()
        assertEquals(UploadFolder.Waiting("Music/Shared"), vm.state.value.upload)
        upload.connected.value = true
        assertEquals(UploadFolder.Sharing("Music/Shared", 2, truncated = false), vm.state.value.upload)
    }

    @Test fun `a folder without lasting read access is not shared`() {
        upload.refuse = true
        val vm = vm()
        vm.shareFolder(Uri.parse("content://tree/Downloads"))
        assertEquals(emptyList<Uri>(), upload.shares)
        assertEquals(StorageNotice.UPLOAD_FOLDER_REFUSED, vm.state.value.notice)
    }
}
