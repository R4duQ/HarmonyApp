package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.player.NowPlaying
import com.harmony.desktop.player.UpNext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The grey over the window behind a drawer or a popover; a click on it closes them. */
@Composable
fun BoxScope.Scrim(visible: Boolean, onClose: () -> Unit) {
    AnimatedVisibility(visible, enter = fadeIn(tween(160)), exit = fadeOut(tween(160)), modifier = Modifier.matchParentSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.2f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        )
    }
}

/** Swallows clicks so they don't reach the scrim under a panel. */
private fun Modifier.solid() = clickable(MutableInteractionSource(), indication = null) {}

/** The queue's songs, grouped as the design groups them: where each comes from. */
fun queueGroups(song: NowPlaying): List<Pair<String, List<Pair<Int, UpNext>>>> {
    val fallback = if (song.fromPhone != null) "From ${song.fromPhone}" else "From your queue"
    return song.upNext.withIndex()
        .groupBy { it.value.label ?: fallback }
        .map { (label, items) -> label to items.map { it.index to it.value } }
}

/** The song's length, where it is known: the computer's own queue. */
@Composable
fun upNextDuration(app: DesktopApp, item: UpNext): Long? {
    val queue by app.player.queue.collectAsState()
    return item.queueIndex?.let { queue.getOrNull(it)?.durationMs }?.takeIf { it > 0 }
}

/**
 * The queue as rows: the song playing, then the rest by where they come from.
 * The computer's queue can be jumped around; the shared queue edited.
 */
fun LazyListScope.queueRows(app: DesktopApp, loader: ImageLoader, song: NowPlaying, compact: Boolean) {
    item(key = "now-label") { Mono("Now playing", LocalHarmonyColors.current.accent, Modifier.padding(bottom = 12.dp)) }
    item(key = "now") {
        QueueRow(
            art = { ArtImage(song.art, loader, RoundedCornerShape(4.dp), Modifier.size(56.dp)) },
            title = song.title, artist = song.artist, durationMs = song.durationMs.takeIf { it > 0 }, onClick = null, compact = compact,
        )
    }
    if (song.upNext.isEmpty()) {
        item(key = "empty") { Text("Nothing after this song.", fontSize = 14.sp, color = LocalHarmonyColors.current.muted, modifier = Modifier.padding(top = 28.dp)) }
    }
    queueGroups(song).forEach { (label, entries) ->
        item(key = "label-$label") { Mono(label, modifier = Modifier.padding(top = 46.dp, bottom = 12.dp)) }
        items(entries, key = { "q-" + it.first }) { (_, item) ->
            val entry = item.entryId
            QueueRow(
                art = { ArtImage(item.art, loader, RoundedCornerShape(4.dp), Modifier.size(56.dp)) },
                title = item.title, artist = item.artist, durationMs = upNextDuration(app, item), compact = compact,
                onClick = when {
                    entry != null -> { { app.player.sharedPlay(entry) } }
                    else -> item.queueIndex?.let { qi -> { app.deck.playQueueItem(qi) } }
                },
                actions = if (entry == null) null else {
                    {
                        QueueAction(Icons.Rounded.PlaylistPlay, "Play next") { app.player.sharedPlayNext(entry) }
                        QueueAction(Icons.Rounded.KeyboardArrowUp, "Move up") { app.player.sharedMoveUp(entry) }
                        QueueAction(Icons.Rounded.KeyboardArrowDown, "Move down") { app.player.sharedMoveDown(entry) }
                        QueueAction(Icons.Rounded.Close, "Remove") { app.player.sharedRemove(entry) }
                    }
                },
            )
        }
    }
    if (song.fromPhone != null) {
        item(key = "phone-note") {
            val shared = song.upNext.any { it.entryId != null }
            Text(
                if (shared) "Shared with your phone: changes made here go to the phone, which stays in charge."
                else "This is your phone's queue: change it on the phone, or use next, shuffle and repeat here.",
                fontSize = 13.sp, color = LocalHarmonyColors.current.muted, modifier = Modifier.padding(top = 20.dp),
            )
        }
    }
}

/** A queue row: cover 56, title and artist, the length in mono on the right, a divider under it. */
@Composable
private fun QueueRow(
    art: @Composable () -> Unit,
    title: String,
    artist: String,
    durationMs: Long?,
    onClick: (() -> Unit)?,
    compact: Boolean,
    actions: (@Composable () -> Unit)? = null,
) {
    val c = LocalHarmonyColors.current
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.hoverClick(onClick) else Modifier)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            art()
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(artist, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            }
            if (actions != null) Row(verticalAlignment = Alignment.CenterVertically) { actions() }
            if (durationMs != null) Mono(formatTime(durationMs), c.ink, Modifier.padding(start = 12.dp, end = if (compact) 22.dp else 26.dp))
        }
        HLine()
    }
}

@Composable
private fun QueueAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .testTag("queue_action_" + label.lowercase().replace(' ', '_')),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = c.muted, modifier = Modifier.size(18.dp)) }
}

/**
 * Up next (Figma "Queue drawer"): a panel from the right over the whole
 * window under the title bar, with the queue and a way to the full page.
 */
@Composable
fun BoxScope.QueueDrawer(app: DesktopApp, loader: ImageLoader, open: Boolean, onClose: () -> Unit, onFullQueue: () -> Unit) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    Scrim(open, onClose)
    AnimatedVisibility(
        open,
        enter = slideInHorizontally(tween(240)) { it } + fadeIn(tween(160)),
        exit = slideOutHorizontally(tween(180)) { it } + fadeOut(tween(140)),
        modifier = Modifier.align(Alignment.CenterEnd),
    ) {
        Column(
            Modifier
                .width(455.dp)
                .fillMaxHeight()
                .background(c.surface)
                .solid()
                .padding(start = 27.dp, end = 23.dp, top = 37.dp, bottom = 46.dp)
                .testTag("queue_drawer"),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).padding(top = 10.dp)) {
                    Mono("Playback", c.accent)
                    Text("Up next", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = c.ink, modifier = Modifier.padding(top = 8.dp))
                }
                PillButton("Close", onClose, kind = PillKind.Tonal, tag = "queue_close")
            }
            Spacer(Modifier.size(38.dp))
            val song = np
            LazyColumn(Modifier.weight(1f).padding(end = 5.dp).testTag("queue_list")) {
                if (song != null) queueRows(app, loader, song, compact = true)
                else item { Text("Nothing is playing.", fontSize = 14.sp, color = c.muted) }
            }
            PillButton("View full queue", onFullQueue, kind = PillKind.Tonal, modifier = Modifier.padding(top = 24.dp), tag = "queue_full")
        }
    }
}

/**
 * Play on (Figma "Output picker"): a card above the transport's right end:
 * this computer and its sound outputs, then the phones paired with it.
 */
@Composable
fun BoxScope.OutputPicker(app: DesktopApp, open: Boolean, onClose: () -> Unit, onOpenConnect: () -> Unit) {
    val c = LocalHarmonyColors.current
    Scrim(open, onClose)
    AnimatedVisibility(
        open,
        enter = slideInVertically(tween(200)) { it / 8 } + fadeIn(tween(160)),
        exit = slideOutVertically(tween(160)) { it / 8 } + fadeOut(tween(120)),
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 44.dp, bottom = 115.dp),
    ) {
        val settings by app.settingsFlow.collectAsState()
        val phone by app.player.phone.collectAsState()
        val connect by app.connect.state.collectAsState()
        val link by app.connect.link.collectAsState()
        val outputs by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { app.outputDevices() } }
        val chosen = settings.outputDevice
        val onPhone = app.deck.nowPlaying.collectAsState().value?.onPhone == true
        Column(
            Modifier
                .width(442.dp)
                .heightIn(max = 560.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.surface)
                .solid()
                .padding(start = 25.dp, end = 24.dp, top = 20.dp, bottom = 26.dp)
                .testTag("devices_panel"),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).padding(top = 11.dp)) {
                    Mono("Harmony Connect", c.accent)
                    Text("Play on", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = c.ink, modifier = Modifier.padding(top = 12.dp))
                }
                PillButton("Close", onClose, kind = PillKind.Tonal, tag = "devices_close")
            }
            Column(Modifier.padding(top = 22.dp).verticalScroll(rememberScrollState())) {
                DeviceRow("This computer", "Windows · ${if (chosen == null) "System default" else shortOutput(chosen)}", selected = !onPhone)
                Mono("Sound output", modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                OutputRow("System default", chosen == null, "output_default") { app.setOutputDevice(null) }
                val list = outputs
                if (list == null) {
                    Text("Looking for outputs…", fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    // A chosen output that's unplugged now still shows, so it can be seen and changed.
                    val all = if (chosen != null && chosen !in list) list + chosen else list
                    all.forEachIndexed { i, name ->
                        OutputRow(if (name in list) name else "$name · not connected", name == chosen, "output_$i") { app.setOutputDevice(name) }
                    }
                }
                HLine(Modifier.padding(top = 14.dp))
                val names = (listOfNotNull(phone) + connect.phones.values).distinct()
                names.forEach { name ->
                    val playing = name == phone
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DeviceRow(
                            name,
                            when {
                                playing && link is com.harmony.core.remote.PhoneLink.Reconnecting -> "Android · Reconnecting…"
                                playing -> "Android · Playing here now"
                                else -> "Android · Paired"
                            },
                            selected = false, modifier = Modifier.weight(1f),
                        )
                        if (playing) PillButton("Stop", { app.connect.stopPhone() }, kind = PillKind.Tonal, height = 36.dp)
                    }
                    HLine()
                }
                if (names.isEmpty()) Text("No phone paired yet.", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 14.dp))
                PillButton("Pair a phone", { onClose(); onOpenConnect() }, kind = PillKind.Tonal, modifier = Modifier.padding(top = 18.dp), height = 40.dp)
            }
        }
    }
}

@Composable
private fun DeviceRow(name: String, detail: String, selected: Boolean, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    Row(modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
        }
        if (selected) Mono("Selected", c.accent, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun OutputRow(name: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .hoverClick(onClick, role = Role.RadioButton)
            .padding(horizontal = 4.dp, vertical = 9.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (selected) c.accent else c.line))
        Text(name, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) c.ink else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
