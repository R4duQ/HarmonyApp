package com.harmony.feature.downloads.album

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.ui.component.LocalFloatingChromeHeight
import com.harmony.core.ui.room.RoomIconButton
import com.harmony.core.ui.room.RoomTopBar
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.R
import com.harmony.feature.downloads.get.AlbumChoices
import com.harmony.feature.downloads.get.AlbumHit
import com.harmony.feature.downloads.get.GetChoice
import com.harmony.feature.downloads.get.GetOptionsSheet
import com.harmony.feature.downloads.get.GetSource
import com.harmony.feature.downloads.get.OptionsFor

/**
 * One album: its songs, Get, how far it got, what is missing (R6, R11).
 * Reached from Activity, Discover and Add's "Choose songs". Choosing songs
 * is a state of this page, so Back leaves the checkboxes before the page.
 */
@Composable
fun AlbumPageScreen(
    args: AlbumPageArgs,
    onBack: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenSoulseek: () -> Unit,
    /** "Choose which songs to keep", with the saved album's id. */
    onReview: (String) -> Unit,
    viewModel: AlbumPageViewModel = hiltViewModel(),
) {
    LaunchedEffect(args) { viewModel.open(args) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var options by rememberSaveable { mutableStateOf(false) }
    var editions by rememberSaveable { mutableStateOf(false) }
    val leave = { if (state.choosing && state.chosen > 0) viewModel.setChoosing(false) else onBack() }
    BackHandler(enabled = state.choosing && state.chosen > 0) { viewModel.setChoosing(false) }

    val context = LocalContext.current
    LaunchedEffect(state.checkUrl) {
        val url = state.checkUrl ?: return@LaunchedEffect
        val uri = Uri.parse(url)
        val problem = when {
            uri.scheme != "https" -> AlbumMessage.BAD_LINK
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }.isFailure -> AlbumMessage.NO_BROWSER
            else -> null
        }
        viewModel.checkOpened(problem)
    }

    Column(Modifier.fillMaxSize().background(Room.ground)) {
        RoomTopBar("", onBack = leave) { AlbumMenu(state, viewModel, onOpenSources, onReview) }
        AlbumPageContent(
            state,
            remember(viewModel, onOpenSoulseek) {
                AlbumPageActions(
                    onGet = { viewModel.get() },
                    onOptions = { options = true },
                    onEdition = { editions = true },
                    onChoose = viewModel::setChoosing,
                    onSelect = viewModel::select,
                    onPause = viewModel::pause,
                    onResume = viewModel::resume,
                    onCheck = viewModel::check,
                    onRetry = viewModel::retry,
                    onSkip = viewModel::skip,
                    onPlay = viewModel::play,
                    onFavourite = viewModel::toggleFavourite,
                    onSearchAgain = viewModel::searchAgain,
                    onSoulseek = onOpenSoulseek,
                    onDismiss = viewModel::dismissMessage,
                )
            },
            Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = LocalFloatingChromeHeight.current),
        )
    }

    if (options && state.album != null) {
        val edition = state.shownEdition
        GetOptionsSheet(
            OptionsFor.Album(AlbumHit(edition.copy(trackCount = state.songs), state.owned)),
            state.ceiling,
            onDismiss = { options = false },
            wifiDefault = state.wifiOnly,
            initial = GetChoice(
                format = state.format,
                source = if (state.source == DownloadSource.SOULSEEK) GetSource.SOULSEEK else GetSource.AUTOMATIC,
                wifiOnly = state.wifiOnly,
            ),
            choices = AlbumChoices(
                chosen = state.chosen,
                edition = if (state.canPickEdition) editionLine(edition) else null,
                onChooseSongs = { viewModel.setChoice(it); viewModel.setChoosing(true); options = false },
                onEdition = { viewModel.setChoice(it); options = false; editions = true },
            ),
        ) { viewModel.get(it) }
    }
    if (editions && state.editions.isNotEmpty()) {
        EditionSheet(state.editions, state.editionId, onDismiss = { editions = false }) {
            viewModel.pickEdition(it)
            editions = false
        }
    }
}

/** What is rarely needed: the songs to get or keep, stopping, the sources' own page. */
@Composable
private fun AlbumMenu(state: AlbumPageState, viewModel: AlbumPageViewModel, onOpenSources: () -> Unit, onReview: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val album = state.album
    val idle = album != null && !album.active
    Box {
        RoomIconButton(Icons.Rounded.MoreVert, stringResource(R.string.dl_more), { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun Entry(text: Int, onClick: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(text), style = RoomType.body) },
                onClick = { open = false; onClick() },
            )
            if (idle && state.missing > 0 && state.head != AlbumHead.CHOOSING) Entry(R.string.album_choose_songs) { viewModel.setChoosing(true) }
            // Only a saved album has something to review.
            if (idle && state.saved && state.owned > 0) Entry(R.string.album_manage_keep) { onReview(album!!.albumId) }
            if (album?.canCancel == true) Entry(R.string.album_stop) { viewModel.stop() }
            Entry(R.string.get_title, onOpenSources)
        }
    }
}
