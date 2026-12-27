package com.harmony.feature.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.component.isExpandedWindow
import com.harmony.core.ui.component.isWideWindow
import com.harmony.core.ui.room.RoomCard
import com.harmony.core.ui.room.RoomSectionTitle
import com.harmony.core.ui.room.RoomTopBar
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType

/** Where each door on Add leads; the shell turns these into navigation. */
class AddActions(
    val onSearch: (String) -> Unit = {},
    /** Straight to songs, albums or a link, with whatever is already typed. */
    val onOpen: (GetMusicMode, String) -> Unit = { _, _ -> },
    val onIdentify: () -> Unit = {},
    val onSpotify: () -> Unit = {},
    val onComputer: () -> Unit = {},
)

/**
 * Add: every way music comes into the library, behind one search
 * (principle 2). Type a song or an album, or paste a link, and the search
 * opens with the best source already chosen; the sources themselves are an
 * override there, never a question asked first (principle 1). Below it, the
 * three kinds of thing to get, open without typing first, then the three
 * other ways in, and what is on its way right now.
 */
@Composable
fun AddScreen(
    actions: AddActions,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    topActions: @Composable RowScope.() -> Unit = {},
    inProgress: @Composable () -> Unit = { ActivityList() },
) {
    val r = Room
    val wide = isWideWindow()
    val expanded = isExpandedWindow()
    val hPad = if (wide) 24.dp else 16.dp
    var query by rememberSaveable { mutableStateOf("") }
    Column(
        modifier
            .fillMaxSize()
            .background(r.ground)
            .verticalScroll(rememberScrollState())
            .padding(bottom = contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        RoomTopBar(stringResource(R.string.add_title), actions = topActions)

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .padding(horizontal = hPad)
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .testTag("add_search"),
            label = { Text(stringResource(R.string.add_search_label)) },
            placeholder = { Text(stringResource(R.string.add_search_placeholder)) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    Row {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.add_clear))
                        }
                        IconButton(onClick = { if (query.isNotBlank()) actions.onSearch(query.trim()) }, modifier = Modifier.testTag("add_go")) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = stringResource(R.string.get_search), tint = r.amberText)
                        }
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            textStyle = RoomType.body,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) actions.onSearch(query.trim()) }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = r.surface,
                unfocusedContainerColor = r.surface,
                focusedBorderColor = r.ink,
                unfocusedBorderColor = r.outline,
                focusedLabelColor = r.ink,
                unfocusedLabelColor = r.muted,
                cursorColor = r.ink,
            ),
        )

        // Two by two; one per row when the system text is large, so nothing is squeezed.
        val stacked = LocalDensity.current.fontScale > 1.3f
        val open = { mode: GetMusicMode -> actions.onOpen(mode, query.trim()) }
        val kinds: List<@Composable (Modifier) -> Unit> = listOf(
            { m -> Kind(Icons.Rounded.MusicNote, stringResource(R.string.get_mode_songs), m) { open(GetMusicMode.Songs) } },
            { m -> Kind(Icons.Rounded.Album, stringResource(R.string.get_mode_albums), m) { open(GetMusicMode.Albums) } },
            { m -> Kind(Icons.Rounded.Link, stringResource(R.string.get_mode_youtube), m) { open(GetMusicMode.YouTube) } },
        )
        if (stacked) {
            Column(Modifier.padding(horizontal = hPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                kinds.forEach { it(Modifier.fillMaxWidth()) }
            }
        } else {
            Row(Modifier.padding(horizontal = hPad).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kinds.forEach { it(Modifier.weight(1f)) }
            }
        }

        val doors: List<@Composable (Modifier) -> Unit> = listOf(
            { m -> Door(Icons.Rounded.GraphicEq, stringResource(R.string.add_door_identify), stringResource(R.string.add_door_identify_body), m, actions.onIdentify) },
            { m -> Door(Icons.Rounded.PlaylistAdd, stringResource(R.string.add_door_spotify), stringResource(R.string.add_door_spotify_body), m, actions.onSpotify) },
            { m -> Door(Icons.Rounded.Computer, stringResource(R.string.add_door_computer), stringResource(R.string.add_door_computer_body), m, actions.onComputer) },
        )
        if (expanded && !stacked) {
            Row(
                Modifier.padding(horizontal = hPad).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    doors.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { pair.forEach { it(Modifier.weight(1f)) } }
                    }
                }
                Column(Modifier.weight(0.75f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RoomSectionTitle(stringResource(R.string.add_in_progress))
                    inProgress()
                }
            }
        } else {
            Column(Modifier.padding(horizontal = hPad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (stacked) {
                    doors.forEach { it(Modifier.fillMaxWidth()) }
                } else {
                    doors.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { pair.forEach { it(Modifier.weight(1f)) } }
                    }
                }
            }

            Column(Modifier.padding(horizontal = hPad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RoomSectionTitle(stringResource(R.string.add_in_progress))
                inProgress()
            }
        }
    }
}

@Composable
private fun Kind(icon: ImageVector, title: String, modifier: Modifier, onClick: () -> Unit) {
    val r = Room
    RoomCard(modifier, onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 14.dp)) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = r.amberText, modifier = Modifier.size(24.dp))
            Text(title, style = RoomType.labelSmall, color = r.ink, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Door(icon: ImageVector, title: String, body: String, modifier: Modifier, onClick: () -> Unit) {
    val r = Room
    RoomCard(modifier.heightIn(min = 120.dp), onClick = onClick, contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = r.amberText, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(4.dp))
            Text(title, style = RoomType.title, color = r.ink)
            Text(body, style = RoomType.bodySmall, color = r.muted)
        }
    }
}
