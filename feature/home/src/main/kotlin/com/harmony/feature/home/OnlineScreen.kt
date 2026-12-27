package com.harmony.feature.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.model.Song
import com.harmony.core.ui.component.Artwork
import com.harmony.core.ui.component.isWideWindow
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.room.RoomCard
import com.harmony.core.ui.room.RoomChip
import com.harmony.core.ui.room.RoomSectionTitle
import com.harmony.core.ui.room.RoomTopBar
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.domain.online.ArtistMix
import com.harmony.domain.online.CatalogArtist
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.playback.OnlineSongs

/** Everything the Online page can ask for. */
class OnlineActions(
    val onEnable: () -> Unit = {},
    val onQuery: (String) -> Unit = {},
    val onSearch: () -> Unit = {},
    val onPlay: (CatalogTrack) -> Unit = {},
    val onToggleArtist: (String) -> Unit = {},
    val onStartWithArtists: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onPlayReady: (Song) -> Unit = {},
    val onMood: (OnlineMood) -> Unit = {},
    val onArtist: (String) -> Unit = {},
)

/** The Online destination (route "online"), wired to [OnlineHomeViewModel]. */
@Composable
fun OnlineScreen(
    contentPadding: PaddingValues = PaddingValues(0.dp),
    topActions: @Composable RowScope.() -> Unit = {},
    viewModel: OnlineHomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.onShown()
        onPauseOrDispose {}
    }
    val actions = remember(viewModel) {
        OnlineActions(
            viewModel::enable, viewModel::onQuery, viewModel::search, viewModel::play,
            viewModel::toggleArtist, viewModel::startWithArtists, viewModel::retry, viewModel::playReady,
            viewModel::onMood, viewModel::onArtist,
        )
    }
    OnlineContent(state, actions, contentPadding = contentPadding, topActions = topActions)
}

private const val PAGE_ROWS = 4

/**
 * Songs from YouTube Music: a search, moods, and sections that follow what was
 * listened to, Quick picks (four songs a page, swiped sideways) first. Before anything was, artists
 * to pick; with no connection, the online songs that still play.
 */
@Composable
fun OnlineContent(
    state: OnlineHomeState,
    actions: OnlineActions,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    topActions: @Composable RowScope.() -> Unit = {},
) {
    val r = Room
    val wide = isWideWindow()
    val hPad = if (wide) 24.dp else 16.dp
    val bottom = contentPadding.calculateBottomPadding()
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val picking = state.artists != null && state.results == null && state.mood == null && state.recommended.isEmpty() && state.enabled == true && !state.offline
    val showStart = picking && state.picked.isNotEmpty()
    Box(modifier.fillMaxSize().background(r.ground)) {
    LazyColumn(
        Modifier.fillMaxSize().testTag("online"),
        contentPadding = PaddingValues(bottom = bottom + if (showStart) 96.dp else 24.dp),
    ) {
        item("top") { RoomTopBar(stringResource(R.string.online_title), actions = topActions) }
        if (state.enabled == null) return@LazyColumn
        if (state.enabled == false) {
            item("off") {
                Column(Modifier.padding(horizontal = hPad, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(R.string.online_off_body), style = RoomType.body, color = r.muted)
                    RoomButton(stringResource(R.string.online_turn_on), actions.onEnable)
                }
            }
            return@LazyColumn
        }

        if (state.offline) {
            item("offline") { OfflineCard(state, actions, Modifier.padding(horizontal = hPad, vertical = 8.dp)) }
            if (state.ready.isNotEmpty()) {
                item("ready") {
                    SectionHeader(
                        stringResource(R.string.online_ready), stringResource(R.string.online_ready_body), stringResource(R.string.online_play_all),
                        { actions.onPlayReady(state.ready.first()) }, Modifier.padding(horizontal = hPad).padding(top = 16.dp, bottom = 8.dp),
                    )
                }
                items(state.ready, key = { it.id }) { song ->
                    SongRow(OnlineSongs.keyOf(song.uri)?.let(OnlineSongs::videoIdOf), song.title, song.artist, hPad) { actions.onPlayReady(song) }
                }
            }
            if (!state.weak) return@LazyColumn
        }

        item("search") { SearchField(state.query, actions, Modifier.padding(horizontal = hPad).padding(bottom = 8.dp).fillMaxWidth()) }

        item("moods") {
            LazyRow(contentPadding = PaddingValues(horizontal = hPad), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(OnlineMood.entries, key = { it.name }) { RoomChip(stringResource(it.label), state.mood == it, { actions.onMood(it) }) }
            }
        }

        val tracks = state.results ?: if (state.mood == null) state.recommended else emptyList()
        val status = when {
            state.loading && (tracks.isEmpty() || state.query.isNotBlank()) -> R.string.online_loading
            state.message != null && state.messageFor == null -> state.message
            tracks.isEmpty() && !picking && !state.weak -> R.string.online_start
            else -> null
        }
        if (status != null) {
            item("status") {
                Text(
                    stringResource(status), style = RoomType.body, color = r.muted,
                    modifier = Modifier.padding(horizontal = hPad, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }

        if (picking) {
            item("artists-title") {
                Column(Modifier.padding(horizontal = hPad).padding(top = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RoomSectionTitle(stringResource(R.string.online_pick_artists))
                    Text(stringResource(R.string.online_pick_artists_body), style = RoomType.bodySmall, color = r.muted)
                }
            }
            val perRow = if (wide) 6 else if (largeText) 2 else 3
            items(state.artists.orEmpty().chunked(perRow), key = { it.first().name }) { row ->
                Row(Modifier.padding(horizontal = hPad, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    row.forEach { artist ->
                        ArtistPick(artist, artist.name in state.picked, Modifier.weight(1f)) { actions.onToggleArtist(artist.name) }
                    }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        if (state.results != null) {
            items(state.results, key = { it.videoId }) { OnlineSongRow(it, state, actions.onPlay, hPad) }
        } else if (state.recommended.isNotEmpty()) {
            if (state.mood != null) return@LazyColumn
            item("quick-picks") { QuickPicks(state, actions, hPad, wide) }
            feed(state, actions, hPad, perRow = if (wide) 6 else if (largeText) 2 else 3)
        }
    }
    if (showStart) {
        RoomButton(
            pluralStringResource(R.plurals.online_start_with, state.picked.size, state.picked.size), actions.onStartWithArtists,
            Modifier.align(Alignment.BottomCenter).padding(horizontal = hPad).padding(bottom = bottom + 16.dp).widthIn(max = 480.dp),
            prominent = true, fillWidth = true,
        )
    }
    }
}

@Composable
private fun OfflineCard(state: OnlineHomeState, actions: OnlineActions, modifier: Modifier) {
    val r = Room
    RoomCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Rounded.CloudOff, null, tint = r.amberText, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                    Text(stringResource(if (state.weak) R.string.online_weak_internet else R.string.online_no_internet), style = RoomType.nameM, color = r.ink)
                    Text(
                        stringResource(
                            when {
                                state.weak && state.ready.isEmpty() -> R.string.online_weak_internet_empty
                                state.weak -> R.string.online_weak_internet_body
                                state.ready.isEmpty() -> R.string.online_no_internet_empty
                                else -> R.string.online_no_internet_body
                            },
                        ),
                        style = RoomType.bodySmall, color = r.muted,
                    )
                }
            }
            RoomButton(stringResource(R.string.online_retry), actions.onRetry, loading = state.loading, fillWidth = true)
        }
    }
}

/** One artist to pick: the portrait gets a ring and a tick. */
@Composable
private fun ArtistPick(artist: CatalogArtist, picked: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val r = Room
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).toggleable(picked, role = Role.Checkbox, onValueChange = { onToggle() }),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Artwork(
                artist.imageUrl, contentDescription = null, fallback = { ArtworkFallback() }, cornerRadius = 999.dp,
                modifier = Modifier.fillMaxSize().then(if (picked) Modifier.border(3.dp, r.amber, CircleShape).padding(6.dp) else Modifier),
            )
            if (picked) {
                Icon(
                    Icons.Rounded.Check, null, tint = r.onAmber,
                    modifier = Modifier.align(Alignment.BottomEnd).size(30.dp).background(r.ground, CircleShape).padding(3.dp).background(r.amber, CircleShape).padding(3.dp),
                )
            }
        }
        ArtistName(artist.name)
    }
}

@Composable
private fun ArtistName(name: String) = Text(
    // Kept off the rounded corners, which would cut a long name's letters.
    name, Modifier.padding(6.dp), style = RoomType.labelSmall, color = Room.ink, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
)

/** A section's name, why it is there, and a button that plays it. */
@Composable
private fun SectionHeader(title: String, reason: String?, play: String?, onPlay: () -> Unit, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            RoomSectionTitle(title)
            if (reason != null) Text(reason, style = RoomType.bodySmall, color = Room.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (play != null) RoomButton(play, onPlay, kind = RoomButtonKind.Tonal, icon = Icons.Rounded.PlayArrow)
    }
}

@Composable
private fun SearchField(query: String, actions: OnlineActions, modifier: Modifier) {
    val r = Room
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value = query,
        onValueChange = actions.onQuery,
        modifier = modifier,
        singleLine = true,
        textStyle = RoomType.body,
        shape = RoundedCornerShape(28.dp),
        placeholder = { Text(stringResource(R.string.online_search), style = RoomType.body, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = if (query.isEmpty()) null else {
            { IconButton(onClick = { actions.onQuery("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.online_clear)) } }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); actions.onSearch() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = r.ink, unfocusedTextColor = r.ink, cursorColor = r.amber,
            focusedContainerColor = r.surface, unfocusedContainerColor = r.surface,
            focusedBorderColor = r.amber, unfocusedBorderColor = r.line,
            focusedPlaceholderColor = r.muted, unfocusedPlaceholderColor = r.muted,
            focusedLeadingIconColor = r.muted, unfocusedLeadingIconColor = r.muted,
            focusedTrailingIconColor = r.muted, unfocusedTrailingIconColor = r.muted,
        ),
    )
}

@Composable
private fun QuickPicks(state: OnlineHomeState, actions: OnlineActions, hPad: Dp, wide: Boolean) {
    val pages = remember(state.recommended) { state.recommended.chunked(PAGE_ROWS) }
    val listState = rememberLazyListState()
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
            stringResource(R.string.online_quick_picks),
            state.because?.let { stringResource(if (state.becausePicked) R.string.online_because_picked else R.string.online_because, it) },
            stringResource(R.string.listen_play), { actions.onPlay(state.recommended.first()) }, Modifier.padding(horizontal = hPad),
        )
        LazyRow(
            state = listState,
            flingBehavior = rememberSnapFlingBehavior(listState),
            contentPadding = PaddingValues(horizontal = hPad),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The next page's covers show at the edge, so the swipe is seen.
            items(pages, key = { it.first().videoId }) { page ->
                Column(if (wide) Modifier.width(340.dp) else Modifier.fillParentMaxWidth(0.88f)) {
                    page.forEach { OnlineSongRow(it, state, actions.onPlay, 0.dp) }
                }
            }
        }
    }
}

/** The sections under Quick picks: each only when there is something in it. */
private fun LazyListScope.feed(state: OnlineHomeState, actions: OnlineActions, hPad: Dp, perRow: Int) {
    if (state.mixes.isNotEmpty()) item("mixes") {
        Section(stringResource(R.string.online_mixes), stringResource(R.string.online_mixes_body), state, state.mixes.map { it.tracks.first() }, hPad) {
            LazyRow(contentPadding = PaddingValues(horizontal = hPad), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(state.mixes, key = { it.artist }) { MixCard(it, state, actions.onPlay) }
            }
        }
    }
    if (state.again.isNotEmpty()) item("again") {
        Section(stringResource(R.string.online_again), stringResource(R.string.online_again_body), state, state.again, hPad) {
            Column(Modifier.padding(horizontal = hPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.again.chunked(perRow).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { track ->
                            CoverCard(track, state, Modifier.weight(1f).aspectRatio(1f), 12.dp, { actions.onPlay(track) }) {
                                Text(
                                    track.title, Modifier.align(Alignment.BottomStart).padding(10.dp),
                                    style = RoomType.labelSmall, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    val more = state.more?.takeIf { it.tracks.isNotEmpty() }
    if (more != null) item("more") {
        val finished = if (state.moreFinished > 1) pluralStringResource(R.plurals.online_more_finished, state.moreFinished, state.moreFinished) else null
        Section(stringResource(R.string.online_more_like, more.artist), finished, state, more.tracks, hPad) {
            LazyRow(contentPadding = PaddingValues(horizontal = hPad), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(more.tracks, key = { it.videoId }) { track ->
                    Column(
                        Modifier.width(148.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { actions.onPlay(track) },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        SongCover(track.videoId, Modifier.fillMaxWidth().aspectRatio(1f), 12.dp, state.preparing == track.videoId, large = true)
                        Text(track.title, Modifier.padding(top = 6.dp), style = RoomType.title, color = Room.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, Modifier.padding(bottom = 6.dp), style = RoomType.bodySmall, color = Room.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    if (state.similarArtists.isNotEmpty()) item("artists") {
        Section(stringResource(R.string.online_artists), stringResource(R.string.online_artists_body), state, emptyList(), hPad) {
            LazyRow(contentPadding = PaddingValues(horizontal = hPad), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(state.similarArtists, key = { it.name }) { artist ->
                    Column(
                        Modifier.width(104.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { actions.onArtist(artist.name) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Artwork(artist.imageUrl, null, Modifier.size(104.dp), cornerRadius = 999.dp, fallback = { ArtworkFallback() })
                        ArtistName(artist.name)
                    }
                }
            }
        }
    }
}

/** A titled section. Its covers have no room for words, so why one of [tracks] can't play is said under the title. */
@Composable
private fun Section(title: String, reason: String?, state: OnlineHomeState, tracks: List<CatalogTrack>, hPad: Dp, content: @Composable () -> Unit) {
    val problem = state.message?.takeIf { tracks.any { it.videoId == state.messageFor } }
    Column(Modifier.padding(top = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = hPad).semantics { if (problem != null) liveRegion = LiveRegionMode.Polite }) {
            SectionHeader(title, problem?.let { stringResource(it) } ?: reason, null, {}, Modifier)
        }
        content()
    }
}

/** A mix: its first song starts it, and songs like it go on. */
@Composable
private fun MixCard(mix: ArtistMix, state: OnlineHomeState, onPlay: (CatalogTrack) -> Unit) {
    val first = mix.tracks.first()
    CoverCard(first, state, Modifier.size(248.dp, 296.dp), 20.dp, { onPlay(first) }) {
        Row(Modifier.align(Alignment.BottomStart).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.online_mix_name, mix.artist), style = RoomType.nameM, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    mix.tracks.mapNotNull { it.artists.firstOrNull() }.distinct().take(3).joinToString(", "),
                    style = RoomType.bodySmall, color = Color.White.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(48.dp).background(Room.amber, CircleShape).padding(12.dp), tint = Room.onAmber)
        }
    }
}

/** A cover to tap with [words] over it, darkened towards the bottom so they can be read. */
@Composable
private fun CoverCard(track: CatalogTrack, state: OnlineHomeState, modifier: Modifier, radius: Dp, onClick: () -> Unit, words: @Composable BoxScope.() -> Unit) {
    Box(modifier.clip(RoundedCornerShape(radius)).clickable(role = Role.Button, onClick = onClick)) {
        SongCover(track.videoId, Modifier.fillMaxSize(), radius, preparing = false, large = true)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.2f to Color.Transparent, 0.5f to Color.Black.copy(alpha = 0.6f), 1f to Color.Black.copy(alpha = 0.85f))))
        words()
        if (state.preparing == track.videoId) PreparingOverlay(announce = true)
    }
}

@Composable
private fun BoxScope.PreparingOverlay(announce: Boolean) {
    val said = stringResource(R.string.online_preparing)
    Box(
        Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.55f))
            .then(if (announce) Modifier.semantics { contentDescription = said; liveRegion = LiveRegionMode.Polite } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 2.5.dp)
    }
}

/** A song's cover from YouTube: the small one weighs a tenth of the [large] one. */
@Composable
private fun SongCover(videoId: String?, modifier: Modifier, radius: Dp, preparing: Boolean, large: Boolean = false) {
    Box(modifier.clip(RoundedCornerShape(radius)), contentAlignment = Alignment.Center) {
        Artwork(
            videoId?.let { "https://i.ytimg.com/vi/$it/${if (large) "hq720" else "mqdefault"}.jpg" },
            contentDescription = null, modifier = Modifier.fillMaxSize(), cornerRadius = radius, fallback = { ArtworkFallback() },
        )
        if (preparing) PreparingOverlay(announce = large)
    }
}

/** One song to play. While it is prepared, or when it could not be, the row itself says so. */
@Composable
private fun OnlineSongRow(track: CatalogTrack, state: OnlineHomeState, onPlay: (CatalogTrack) -> Unit, hPad: Dp) = SongRow(
    track.videoId, track.title, track.artist, hPad,
    preparing = state.preparing == track.videoId,
    problem = state.message.takeIf { state.messageFor == track.videoId },
) { onPlay(track) }

@Composable
private fun SongRow(
    videoId: String?, title: String, artist: String, hPad: Dp,
    preparing: Boolean = false, @StringRes problem: Int? = null, onClick: () -> Unit,
) {
    val r = Room
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = hPad, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SongCover(videoId, Modifier.size(56.dp), 10.dp, preparing)
        Column(Modifier.weight(1f)) {
            Text(title, style = RoomType.title, color = r.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val said = if (preparing) R.string.online_preparing else problem
            Text(
                if (said != null) stringResource(said) else artist,
                style = RoomType.bodySmall,
                color = if (preparing) r.amberText else r.muted,
                maxLines = if (problem != null) 3 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (said != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            )
        }
    }
}
