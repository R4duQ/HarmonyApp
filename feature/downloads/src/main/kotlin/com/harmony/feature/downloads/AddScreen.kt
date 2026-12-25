package com.harmony.feature.downloads

import com.harmony.feature.downloads.get.GetChoice
import com.harmony.feature.downloads.get.AlbumChoices
import com.harmony.feature.downloads.album.editionLine
import com.harmony.feature.downloads.album.EditionSheet
import com.harmony.feature.downloads.album.AlbumPageArgs
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.ui.component.isWideWindow
import com.harmony.core.ui.room.RoomTopBar
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.activity.ActivityCallbacks
import com.harmony.feature.downloads.activity.ActivityRow
import com.harmony.feature.downloads.activity.DownloadActivity
import com.harmony.feature.downloads.activity.DownloadActivityViewModel
import com.harmony.feature.downloads.get.AddedSnackbar
import com.harmony.feature.downloads.get.AlbumResultRow
import com.harmony.feature.downloads.get.GetCallbacks
import com.harmony.feature.downloads.get.GetOptionsSheet
import com.harmony.feature.downloads.get.GetSearchField
import com.harmony.feature.downloads.get.GetSectionTitle
import com.harmony.feature.downloads.get.GetUiState
import com.harmony.feature.downloads.get.GetViewModel
import com.harmony.feature.downloads.get.Hint
import com.harmony.feature.downloads.get.LinkCard
import com.harmony.feature.downloads.get.YouTubeNote
import com.harmony.feature.downloads.get.OwnedHint
import com.harmony.feature.downloads.get.TopHit
import com.harmony.feature.downloads.get.LinkCardView
import com.harmony.feature.downloads.get.MoreRow
import com.harmony.feature.downloads.get.NothingFound
import com.harmony.feature.downloads.get.Offline
import com.harmony.feature.downloads.get.OptionsFor
import com.harmony.feature.downloads.get.OtherWays
import com.harmony.feature.downloads.get.SearchFailed
import com.harmony.feature.downloads.get.Searching
import com.harmony.feature.downloads.get.SongResultRow
import com.harmony.feature.downloads.get.TopResultCard
import kotlinx.coroutines.delay

/** Where Add's doors and results lead; the shell turns these into navigation. */
class AddActions(
    val onIdentify: () -> Unit = {},
    val onSpotify: () -> Unit = {},
    val onDiscover: () -> Unit = {},
    val onComputer: () -> Unit = {},
    /** The Downloads page (Activity). */
    val onOpenDownloads: () -> Unit = {},
    /** Playlist import with a pasted playlist link. */
    val onOpenImport: (String) -> Unit = {},
    /** The album page, with its songs' checkboxes. */
    val onChooseSongs: (AlbumPageArgs) -> Unit = {},
)

/**
 * Add (R5-R7): one field for a song, an album or a link, results right
 * under it, Get on every row. Empty, it shows the other ways in, what is
 * on its way and what came in today. The source is never asked first:
 * Get options holds the override, for this one download.
 */
@Composable
fun AddScreen(
    actions: AddActions,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    topActions: @Composable RowScope.() -> Unit = {},
    activityCallbacks: ActivityCallbacks = ActivityCallbacks(),
    initialQuery: String? = null,
    viewModel: GetViewModel = hiltViewModel(),
    activityViewModel: DownloadActivityViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activity by activityViewModel.activity.collectAsStateWithLifecycle()
    var options by remember { mutableStateOf<OptionsFor?>(null) }
    LaunchedEffect(initialQuery) { if (!initialQuery.isNullOrBlank()) viewModel.setText(initialQuery) }
    LaunchedEffect(state.added?.id) {
        if (state.added != null) {
            delay(5_000)
            viewModel.dismissAdded()
        }
    }
    val callbacks = GetCallbacks(
        onText = viewModel::setText,
        onSearchNow = viewModel::searchNow,
        onIdentify = actions.onIdentify,
        onGetSong = { viewModel.get(it) },
        onSongOptions = { options = OptionsFor.Song(it) },
        onPlaySong = activityViewModel::play,
        onGetAlbum = { viewModel.get(it) },
        onAlbumOptions = { options = OptionsFor.Album(it) },
        onMoreSongs = viewModel::showAllSongs,
        onMoreAlbums = viewModel::showAllAlbums,
        onYouTubeAudio = viewModel::getYouTubeAudio,
        onFile = viewModel::getFile,
        onOpenImport = actions.onOpenImport,
        onOpenDownloads = actions.onOpenDownloads,
        onSpotify = actions.onSpotify,
        onDiscover = actions.onDiscover,
        onComputer = actions.onComputer,
    )
    val wired = activityCallbacks.copy(onAct = activityViewModel::act, onPlay = activityViewModel::play, onSkip = activityViewModel::skip)
    Box(modifier.fillMaxSize()) {
        AddContent(state, activity, callbacks, wired, contentPadding = contentPadding, topActions = topActions, onRetry = viewModel::searchNow)
        state.added?.let { note ->
            AddedSnackbar(
                note, onAction = { viewModel.dismissAdded(); actions.onOpenDownloads() },
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 12.dp)
                    .widthIn(max = 560.dp),
            )
        }
    }
    var kept by remember { mutableStateOf<GetChoice?>(null) }
    var pickEdition by remember { mutableStateOf<OptionsFor.Album?>(null) }
    options?.let { target ->
        val album = (target as? OptionsFor.Album)?.hit
        val editions = album?.let(state::editionsOf).orEmpty()
        GetOptionsSheet(
            target, state.ceiling, onDismiss = { options = null; kept = null }, wifiDefault = state.wifiOnly, initial = kept,
            choices = AlbumChoices(
                edition = album?.takeIf { editions.size > 1 }?.let { editionLine(it.edition) },
                onChooseSongs = { choice ->
                    options = null
                    kept = null
                    album?.edition?.let { e ->
                        actions.onChooseSongs(AlbumPageArgs(downloadsAlbumId(e.id), e.title, e.artist, choosing = true, choice = choice))
                    }
                },
                onEdition = { choice -> kept = choice; pickEdition = target as? OptionsFor.Album; options = null },
            ),
        ) { choice ->
            when (target) {
                is OptionsFor.Song -> viewModel.get(target.hit, choice)
                is OptionsFor.Album -> viewModel.get(target.hit, choice)
            }
        }
    }
    pickEdition?.let { target ->
        val editions = state.editionsOf(target.hit)
        // Picked or not, back to Get options with what was already chosen there.
        EditionSheet(editions.map { it.edition }, target.hit.edition.id, onDismiss = { options = target; pickEdition = null }) { picked ->
            options = OptionsFor.Album(editions.first { it.edition.id == picked.id })
            pickEdition = null
        }
    }
}

/** Add as drawn, from its state: the screen above and the Figma comparisons both use it. */
@Composable
fun AddContent(
    state: GetUiState,
    activity: DownloadActivity,
    callbacks: GetCallbacks,
    activityCallbacks: ActivityCallbacks,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    topActions: @Composable RowScope.() -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val r = Room
    val hPad = if (isWideWindow()) 24.dp else 16.dp
    Column(
        modifier
            .fillMaxSize()
            .background(r.ground)
            .verticalScroll(rememberScrollState())
            .padding(bottom = contentPadding.calculateBottomPadding() + 24.dp),
    ) {
        RoomTopBar(stringResource(R.string.add_title), actions = topActions)
        Column(
            Modifier.padding(horizontal = hPad).padding(top = 4.dp).fillMaxWidth().widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            GetSearchField(state.text, callbacks, Modifier.testTag("add_search"), link = state.link != null)
            Spacer(Modifier.height(4.dp))
            val results = state.results
            when {
                state.text.isBlank() -> Start(state, activity, callbacks, activityCallbacks)
                !state.online && state.link == null && results == null -> {
                    Offline()
                    Spacer(Modifier.height(4.dp))
                    Getting(activity, callbacks, activityCallbacks)
                }
                state.link != null -> {
                    LinkCardView(state.link, state.rows, state.ceiling, callbacks)
                    if (results != null && results.songs.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        GetSectionTitle(stringResource(R.string.get_link_also))
                        results.songs.forEach { SongResultRow(it, state.rows[it.key], state.ceiling, callbacks) }
                    }
                    if ((state.link as? LinkCard.Song)?.youTube == true) YouTubeNote()
                }
                state.tooShort -> Hint(stringResource(R.string.get_hint_short))
                state.searching && results == null -> {
                    Searching()
                    Hint(stringResource(R.string.get_hint_short))
                }
                state.failed -> SearchFailed(onRetry)
                state.nothingFound -> NothingFound(state.text.trim())
                results != null -> {
                    if (!state.online) Offline()
                    results.top?.let { TopResultCard(it, state.rows, state.ceiling, callbacks) }
                    if (results.songs.isNotEmpty()) {
                        GetSectionTitle(stringResource(R.string.get_songs))
                        results.songs.forEach { SongResultRow(it, state.rows[it.key], state.ceiling, callbacks) }
                        if (results.moreSongs > 0) MoreRow(stringResource(R.string.get_more_songs), callbacks.onMoreSongs)
                    }
                    // The top result is already in the library: say where "Get it anyway" lives.
                    if ((results.top as? TopHit.OfSong)?.hit?.owned != null) {
                        Spacer(Modifier.height(4.dp))
                        OwnedHint()
                    }
                    if (results.albums.isNotEmpty()) {
                        GetSectionTitle(stringResource(R.string.get_albums))
                        results.albums.forEach { AlbumResultRow(it, state.rows[it.key], state.ceiling, callbacks) }
                        if (results.moreAlbums > 0) MoreRow(stringResource(R.string.get_more_albums), callbacks.onMoreAlbums)
                    }
                }
            }
        }
    }
}

/** The empty field: other ways in, what is on its way, what came in today. */
@Composable
private fun Start(state: GetUiState, activity: DownloadActivity, callbacks: GetCallbacks, activityCallbacks: ActivityCallbacks) {
    if (!state.online) {
        // Offline the other ways in need the internet too: only what is waiting.
        Offline()
        Spacer(Modifier.height(4.dp))
        Getting(activity, callbacks, activityCallbacks)
        return
    }
    GetSectionTitle(stringResource(R.string.get_other_ways))
    OtherWays(callbacks)
    Spacer(Modifier.height(4.dp))
    Getting(activity, callbacks, activityCallbacks)
    val recent = activity.doneToday.take(RECENT)
    if (recent.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        GetSectionTitle(stringResource(R.string.get_recently_added))
        recent.forEach { androidx.compose.runtime.key(it.key) { ActivityRow(it, activityCallbacks) } }
    }
}

@Composable
private fun Getting(activity: DownloadActivity, callbacks: GetCallbacks, activityCallbacks: ActivityCallbacks) {
    val now = (activity.needsYou + activity.gettingNow + activity.upNext).take(RECENT)
    if (now.isEmpty()) return
    GetSectionTitle(stringResource(R.string.get_getting_now), stringResource(R.string.get_see_all), callbacks.onOpenDownloads)
    now.forEach { androidx.compose.runtime.key(it.key) { ActivityRow(it, activityCallbacks) } }
}

private const val RECENT = 3
