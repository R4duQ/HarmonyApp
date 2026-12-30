package com.harmony.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.Bookmark
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.UserData
import com.harmony.desktop.library.LocalTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class SettingsSection(val name: String, val icon: ImageVector)

private val SettingsSections = listOf(
    SettingsSection("General", RichIcons.Settings),
    SettingsSection("Library and folders", RichIcons.Folder),
    SettingsSection("Play actions", RichIcons.Play),
    SettingsSection("Browsing", RichIcons.Grid),
    SettingsSection("Sound and devices", RichIcons.Speaker),
    SettingsSection("Phone link", RichIcons.Phone),
    SettingsSection("History and stats", RichIcons.History),
    SettingsSection("Backups", RichIcons.Download),
    SettingsSection("About Harmony", RichIcons.Info),
)

/**
 * Settings (Figma "Settings"): the sections on the left with a search, each
 * one a card on the right: general and appearance, folders, play actions,
 * browsing, sound, phone link, history, backups and about.
 */
@Composable
fun SettingsPage(app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val settings by app.settingsFlow.collectAsState()
    val user by app.user.data.collectAsState()
    val scan by app.scan.collectAsState()
    val tracks by app.tracks.collectAsState()
    val fx = LocalPlayerFx.current
    val scroll = rememberScrollState()
    val sidebarScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var find by rememberSaveable { mutableStateOf("") }
    var current by rememberSaveable { mutableStateOf("General") }
    val tops = remember(find) { mutableStateMapOf<String, Int>() }
    val topPadPx = with(LocalDensity.current) { 34.dp.roundToPx() }
    val activeSection by remember {
        derivedStateOf {
            if (scroll.maxValue > 0 && scroll.value >= scroll.maxValue - 8) {
                SettingsSections.lastOrNull { tops.containsKey(it.name) }?.name ?: current
            } else {
                val threshold = scroll.value + 40
                SettingsSections.lastOrNull { (tops[it.name] ?: Int.MAX_VALUE) <= threshold }?.name ?: current
            }
        }
    }
    fun shown(vararg words: String) = find.isBlank() || words.any { it.contains(find, true) }
    Row(Modifier.fillMaxSize().background(c.background).testTag("settings_page")) {
        // Left navigation pane stays fixed while the right cards pane scrolls independently.
        Column(
            Modifier
                .width(RichGutter + 220.dp + 18.dp)
                .fillMaxHeight()
                .padding(start = RichGutter, end = 18.dp, top = 34.dp, bottom = 24.dp),
        ) {
            Heading("Settings", 36.sp)
            Row(
                Modifier.padding(top = 14.dp).fillMaxWidth().height(34.dp).clip(RoundedCornerShape(8.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(RichIcons.Search, null, tint = c.muted, modifier = Modifier.size(14.dp))
                Box(Modifier.padding(start = 8.dp).weight(1f)) {
                    if (find.isEmpty()) Body("Find a setting", size = 13.sp)
                    BasicTextField(find, { find = it }, singleLine = true, textStyle = TextStyle(fontFamily = Inter, fontSize = 13.sp, color = c.ink), cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth().typingField().testTag("settings_find"))
                }
            }
            Column(Modifier.padding(top = 14.dp).weight(1f).verticalScroll(sidebarScroll)) {
                SettingsSections.forEach { s ->
                    val selected = s.name == activeSection
                    HoverRow(Modifier.fillMaxWidth().height(36.dp), selected = selected, onClick = {
                        current = s.name
                        tops[s.name]?.let { y -> scope.launch { scroll.animateScrollTo(y) } }
                    }) {
                        Icon(s.icon, null, tint = if (selected) c.accent else c.ink, modifier = Modifier.padding(start = 10.dp).size(15.dp))
                        Body(s.name, Modifier.padding(start = 10.dp), size = 13.sp, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) c.accent else c.ink)
                    }
                }
            }
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(c.line))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(start = 26.dp, end = RichGutter, top = 34.dp, bottom = 44.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                fun Modifier.at(name: String) = onGloballyPositioned {
                    tops[name] = (it.positionInParent().y.toInt() - topPadPx).coerceAtLeast(0)
                }
                if (shown("general", "appearance", "dark", "light", "theme", "name", "computer")) SettingsCard("General", "How Harmony looks and what it's called.", Modifier.at("General")) {
                    SetupRow("Appearance", "Light or dark, the same in every screen.") {
                        RSegmented(listOf("Light", "Dark"), if (settings.darkTheme) 1 else 0, { app.setDarkTheme(it == 1) }, tag = "settings_theme")
                    }
                    SetupRow("Computer name", "What your phone sees in Connect.", last = true) { MonoText(settings.pcName, size = 12.sp, color = c.ink) }
                }
                if (shown("library", "folders", "scan", "music")) SettingsCard("Library and folders", "Where your music is. Harmony watches these folders.", Modifier.at("Library and folders")) {
                    settings.folders.forEach { f ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(RichIcons.Folder, null, tint = c.accent, modifier = Modifier.size(15.dp))
                            Body(f, Modifier.padding(start = 10.dp).weight(1f), size = 13.sp, color = c.ink)
                            RLink("Remove", { app.removeFolder(f) }, size = 12.sp, chevron = false)
                        }
                        HLine()
                    }
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RButton("Add folder", { pickFolder()?.let { app.addFolder(it) } }, icon = RichIcons.Plus, height = 34.dp, tag = "settings_add_folder")
                        RButton("Scan again", { app.rescan() }, icon = RichIcons.Sparkles, kind = RKind.Outline, height = 34.dp, enabled = scan == null)
                        Body(scan?.let { "Scanning ${it.done} of ${it.total}…" } ?: "${grouped(tracks.size)} songs", Modifier.padding(start = 6.dp), size = 12.sp)
                    }
                }
                if (shown("play", "album", "queue", "radio", "actions")) SettingsCard("Play actions", "What happens when you click play on something.", Modifier.at("Play actions")) {
                    SetupRow("Playing an album or a list", "Start it now, or add it after what's playing.") {
                        RSelect(user.pref("playMode", "Replace queue"), listOf("Replace queue", "Add to queue"), { app.user.setPref("playMode", it) })
                    }
                    SetupRow("When the queue ends", "Keep going with songs like the last one.") {
                        RSelect(if (user.flag("radio", false)) "Start radio" else "Stop", listOf("Start radio", "Stop"), { app.user.setPref("radio", it == "Start radio") })
                    }
                    SetupRow("Radio avoids songs played today", null, last = true) { RToggle(user.flag("radioAvoidToday", false), { app.user.setPref("radioAvoidToday", it) }) }
                }
                if (shown("browsing", "online", "wikipedia", "images", "lyrics")) SettingsCard("Browsing", "Where the stories, photos and lyrics come from.", Modifier.at("Browsing")) {
                    SetupRow("Look things up online", "Wikipedia, MusicBrainz, LRCLIB and the Cover Art Archive. Only names are sent.") { RToggle(user.flag("onlineLookups", true), { app.user.setPref("onlineLookups", it) }, tag = "settings_online") }
                    SetupRow("Lyrics follow the song", "Synced lyrics scroll by themselves in Now playing.", last = true) { RToggle(user.flag("lyricsFollow", true), { app.user.setPref("lyricsFollow", it) }) }
                }
                if (shown("sound", "devices", "output", "eq", "crossfade", "volume")) SettingsCard("Sound and devices", "The output, its limits, and Sound studio.", Modifier.at("Sound and devices")) {
                    SetupRow("Output", shortOutput(settings.outputDevice).let { if (settings.outputDevice == null) "Windows default" else it }) { RButton("Device setup", { nav.go(Place.DeviceSetup) }, trailing = RichIcons.Right, kind = RKind.Outline, height = 32.dp, tag = "settings_device") }
                    SetupRow("Sound studio", if (settings.eq.enabled && settings.eq.shapes()) "On · ${user.pref("peqPreset", "Custom")}" else "Off") { RButton("Open", { nav.go(Place.SoundStudio) }, trailing = RichIcons.Right, kind = RKind.Outline, height = 32.dp, tag = "settings_studio") }
                    SetupRow("Crossfade", if (settings.crossfadeSeconds > 0) "${settings.crossfadeSeconds} seconds" else "Songs follow on without a gap", last = true) {
                        RToggle(settings.crossfadeSeconds > 0, { on -> app.setCrossfade(if (on) user.int("crossfadeLast", 6) else 0) })
                    }
                }
                if (shown("phone", "link", "connect", "queue", "cache")) SettingsCard("Phone link", "Your phone plays here, and this computer's songs play there.", Modifier.at("Phone link")) {
                    SetupRow("Paired phones", settings.phones.values.joinToString(", ").ifBlank { "None yet" }) { RButton("Connect", { nav.section(Section.CONNECT) }, trailing = RichIcons.Right, kind = RKind.Outline, height = 32.dp) }
                    SetupRow("Shared queue", "The phone and this computer keep one queue while the phone plays here.") { RToggle(settings.sharedQueue, { app.setSharedQueue(it) }) }
                    SetupRow("Phone songs kept here", "Up to ${settings.cacheLimitGb} GB, never more than a tenth of the free space.", last = true) {
                        RSelect("${settings.cacheLimitGb} GB", listOf(1, 2, 5, 10, 20).map { "$it GB" }, { app.setCacheLimit(it.substringBefore(' ').toInt()) })
                    }
                }
                if (shown("history", "stats", "plays")) SettingsCard("History and stats", "What you listened to, for History, Listen and Discover.", Modifier.at("History and stats")) {
                    SetupRow("Save new plays", "Songs count after 30 seconds or half their length.") { RToggle(user.flag("saveHistory", true), { app.user.setPref("saveHistory", it) }) }
                    SetupRow("Clear history", "Takes every song out of History. Play counts stay.", last = true) {
                        RButton("Clear", { app.history.clear(); fx.toast("History cleared", RichIcons.History) }, kind = RKind.Outline, height = 32.dp, tag = "settings_clear_history")
                    }
                }
                if (shown("backups", "export", "restore", "tags", "playlists", "bookmarks")) SettingsCard("Backups", "Your tags, playlists, bookmarks and choices in one file.", Modifier.at("Backups")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RButton("Back up", { backup(app, fx) }, icon = RichIcons.Download, height = 34.dp)
                        RButton("Restore", { restore(app, fx) }, icon = RichIcons.Folder, kind = RKind.Outline, height = 34.dp)
                    }
                }
                if (shown("about", "harmony", "version", "sources", "licence")) SettingsCard("About Harmony", null, Modifier.at("About Harmony")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(c.accentFill), contentAlignment = Alignment.Center) { Heading("H", 22.sp, color = Color.White) }
                        Column(Modifier.padding(start = 14.dp)) {
                            Heading("Harmony for Windows", 17.sp)
                            Body("Version ${System.getProperty("harmony.version") ?: HarmonyVersion.name}", size = 12.sp)
                        }
                    }
                    Body("Facts from Wikipedia and MusicBrainz, lyrics from LRCLIB, covers from the Cover Art Archive. Fonts: Inter, Instrument Serif and IBM Plex Mono (SIL Open Font License).", Modifier.padding(top = 12.dp), size = 12.sp, maxLines = 4)
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp))
        }
    }
}

/** The app's version, from the package manifest when it has one. */
object HarmonyVersion {
    val name: String get() = HarmonyVersion::class.java.`package`?.implementationVersion ?: "1.0"
}

@Composable
private fun SettingsCard(title: String, subtitle: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    RCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Heading(title, 22.sp)
            if (subtitle != null) Body(subtitle, Modifier.padding(top = 2.dp), size = 12.sp)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

private fun pickFolder(): File? {
    val chooser = javax.swing.JFileChooser().apply { fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY; dialogTitle = "Add a music folder" }
    return if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun backup(app: DesktopApp, fx: PlayerFx) {
    val d = java.awt.FileDialog(null as java.awt.Frame?, "Back up Harmony", java.awt.FileDialog.SAVE).apply { file = "harmony-backup.json"; isVisible = true }
    val f = d.file?.let { File(d.directory, it) } ?: return
    runCatching { f.writeText(app.user.current.toJson()) }
        .onSuccess { fx.toast("Saved ${f.name}", RichIcons.Download) }.onFailure { fx.toast("Couldn't save the file", RichIcons.X) }
}

private fun restore(app: DesktopApp, fx: PlayerFx) {
    val d = java.awt.FileDialog(null as java.awt.Frame?, "Restore Harmony", java.awt.FileDialog.LOAD).apply { isVisible = true }
    val f = d.file?.let { File(d.directory, it) } ?: return
    val data = runCatching { UserData.fromJson(f.readText()) }.getOrNull()
    if (data == null || (data.tags.isEmpty() && data.playlists.isEmpty() && data.bookmarks.isEmpty() && data.prefs.isEmpty())) return fx.toast("${f.name} isn't a Harmony backup", RichIcons.X)
    app.user.update { data }
    fx.toast("Restored ${data.tags.size} tags, ${data.playlists.size} playlists and ${data.bookmarks.size} bookmarks", RichIcons.Check)
}

/** What a place is called in a bookmark, and how to get back to it. */
private fun Place.bookmarkPage(): String? = when (this) {
    is Place.Top -> when (section) {
        Section.ALBUMS -> "albums"
        Section.SONGS -> "tracks"
        Section.FAVORITES -> "favourites"
        else -> "section:${section.name}"
    }
    is Place.AlbumPage -> "album:$artist\u0000$album"
    is Place.ArtistPage -> "artist:$artist"
    is Place.TagPage -> "tag:$tag"
    is Place.GenrePage -> "genre:${family.name}"
    else -> null
}

private fun bookmarkLabel(page: String): String = when {
    page == "albums" -> "Albums"
    page == "tracks" -> "Tracks"
    page == "favourites" -> "Favourites"
    page.startsWith("section:") -> runCatching { Section.valueOf(page.removePrefix("section:")).label }.getOrDefault("Page")
    page.startsWith("album:") -> "Album · " + page.substringAfter('\u0000')
    page.startsWith("artist:") -> "Artist · " + page.removePrefix("artist:")
    page.startsWith("tag:") -> "Tag · " + page.removePrefix("tag:").removePrefix("genre:")
    page.startsWith("genre:") -> "Genre · " + runCatching { GenreFamily.valueOf(page.removePrefix("genre:")).label }.getOrDefault("")
    else -> page
}

private fun bookmarkIcon(page: String): ImageVector = when {
    page == "albums" || page.startsWith("album:") -> RichIcons.Disc
    page == "tracks" -> RichIcons.Tracks
    page == "favourites" -> RichIcons.Heart
    page.startsWith("artist:") -> RichIcons.User
    page.startsWith("tag:") -> RichIcons.Tag
    page.startsWith("genre:") -> RichIcons.Genres
    else -> RichIcons.Bookmark
}

/** Opens [b]: its page, with its Focus. */
fun openBookmark(b: Bookmark, nav: Nav) {
    val p = b.page
    when {
        p == "albums" -> { FocusMemory.albums = FocusState.fromJson(b.detail); nav.section(Section.ALBUMS) }
        p == "tracks" -> { FocusMemory.tracks = FocusState.fromJson(b.detail); nav.section(Section.SONGS) }
        p == "favourites" -> { FocusMemory.tracks = FocusState.fromJson(b.detail); nav.section(Section.FAVORITES) }
        p.startsWith("section:") -> runCatching { nav.section(Section.valueOf(p.removePrefix("section:"))) }
        p.startsWith("album:") -> nav.album(p.substringAfter('\u0000'), p.removePrefix("album:").substringBefore('\u0000'))
        p.startsWith("artist:") -> nav.artist(p.removePrefix("artist:"))
        p.startsWith("tag:") -> nav.go(Place.TagPage(p.removePrefix("tag:")))
        p.startsWith("genre:") -> runCatching { nav.genre(GenreFamily.valueOf(p.removePrefix("genre:"))) }
    }
}

/**
 * Bookmarks (Figma "Bookmarks"): save the view you're on (its page, Focus and
 * sort) under a name, and go back to any saved one; Ctrl+1 to Ctrl+9 open them.
 */
@Composable
fun BookmarksMenu(app: DesktopApp, onClose: () -> Unit) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val fx = LocalPlayerFx.current
    val user by app.user.data.collectAsState()
    val page = nav.place.bookmarkPage()
    val focus = when (page) { "albums" -> FocusMemory.albums; "tracks", "favourites" -> FocusMemory.tracks; else -> null }
    val chips = focus?.chips()?.joinToString(" · ") { it.first }.orEmpty()
    val suggested = (chips.ifBlank { page?.let(::bookmarkLabel) ?: "" }).take(48)
    var name by remember(page, chips) { mutableStateOf(suggested) }
    var manage by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose))
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 46.dp, end = 12.dp).width(380.dp).popIn(1f)
                .richShadow(c, 28.dp, RoundedCornerShape(12.dp), 0.14f).clip(RoundedCornerShape(12.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(12.dp))
                .clickable(remember { MutableInteractionSource() }, indication = null) {}.padding(14.dp).testTag("bookmarks_menu"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(RichIcons.Bookmark, null, tint = c.accent, modifier = Modifier.size(15.dp))
                Heading("Bookmarks", 16.sp, Modifier.padding(start = 8.dp).weight(1f))
                MonoText("CTRL + B", size = 9.sp)
            }
            if (page != null) Column(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(c.selected.copy(alpha = 0.55f)).padding(12.dp)) {
                MonoText("SAVE THIS VIEW", size = 9.sp, color = c.accent)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(7.dp)).background(c.surface).border(1.5.dp, c.accent, RoundedCornerShape(7.dp)).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                        BasicTextField(
                            name, { name = it }, singleLine = true, textStyle = TextStyle(fontFamily = Inter, fontSize = 13.sp, color = c.ink), cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth().typingField().testTag("bookmark_name").onPreviewKeyEvent { if (it.key == Key.Enter) { save(app, name, page, focus, fx); onClose(); true } else false },
                        )
                    }
                    RButton("Save", { save(app, name, page, focus, fx); onClose() }, Modifier.padding(start = 8.dp), icon = RichIcons.Check, kind = RKind.Primary, height = 36.dp, enabled = name.isNotBlank(), tag = "bookmark_save")
                }
                Body(bookmarkLabel(page) + if (chips.isNotBlank()) " · Focus: $chips" else "", Modifier.padding(top = 8.dp), size = 11.sp, maxLines = 2)
            }
            Column(Modifier.padding(top = 10.dp)) {
                if (user.bookmarks.isEmpty()) Body("No bookmarks yet. Set up a page the way you like it and save it here.", Modifier.padding(8.dp), size = 12.sp, maxLines = 3)
                user.bookmarks.forEachIndexed { i, b ->
                    HoverRow(Modifier.fillMaxWidth().height(48.dp), onClick = { openBookmark(b, nav); onClose() }) {
                        Box(Modifier.padding(start = 6.dp).size(28.dp).clip(RoundedCornerShape(7.dp)).background(c.soft), contentAlignment = Alignment.Center) { Icon(bookmarkIcon(b.page), null, tint = c.ink, modifier = Modifier.size(14.dp)) }
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Body(b.name, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                            val n = runCatching { FocusState.fromJson(b.detail).chips().size }.getOrDefault(0)
                            Body(bookmarkLabel(b.page) + if (n > 0) " · $n filter${if (n == 1) "" else "s"}" else "", size = 11.sp)
                        }
                        if (i < 9) MonoText("CTRL ${i + 1}", Modifier.padding(end = 8.dp), size = 9.sp)
                        if (manage) SmallRound(RichIcons.X, "Delete ${b.name}", { app.user.update { d -> d.copy(bookmarks = d.bookmarks.filter { it != b }) } }, 26.dp)
                    }
                }
            }
            HLine(Modifier.padding(top = 8.dp))
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Body("A bookmark keeps the page, Focus, sort and view.", Modifier.weight(1f), size = 11.sp)
                if (user.bookmarks.isNotEmpty()) RLink(if (manage) "Done" else "Manage", { manage = !manage }, size = 12.sp, chevron = false)
            }
        }
    }
}

private fun save(app: DesktopApp, name: String, page: String, focus: FocusState?, fx: PlayerFx) {
    val n = name.trim().ifBlank { return }
    app.user.update { d -> d.copy(bookmarks = d.bookmarks.filterNot { it.name == n } + Bookmark(n, page, (focus ?: FocusState()).toJson())) }
    fx.toast("Saved to Bookmarks · $n", RichIcons.Bookmark)
}

private data class FileStatInfo(val lengthBytes: Long, val isFile: Boolean, val exists: Boolean)

/**
 * File info (Figma "File info"): the song's file: its waveform and format,
 * its tags, the other copies of its album, and where it is.
 */
@Composable
fun FileInfoDialog(app: DesktopApp, loader: ImageLoader, track: LocalTrack, onClose: () -> Unit) {
    val c = LocalHarmonyColors.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    var tab by remember { mutableIntStateOf(0) }
    val file = remember(track.path) { File(track.path) }
    val fileStat by produceState<FileStatInfo?>(null, track.path) {
        value = withContext(Dispatchers.IO) {
            val f = File(track.path)
            val exists = runCatching { f.exists() }.getOrDefault(false)
            val isFile = if (exists) runCatching { f.isFile }.getOrDefault(false) else false
            val len = if (isFile) runCatching { f.length() }.getOrDefault(0L) else 0L
            FileStatInfo(len, isFile, exists)
        }
    }
    val wave by produceState(com.harmony.desktop.engine.Waveforms.cached(track.path), track.path) {
        value = com.harmony.desktop.engine.Waveforms.cached(track.path) ?: try {
            com.harmony.desktop.engine.Waveforms.of(track.path)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }
    val album = index.albumByKey[albumKey(track.album, track.albumArtist ?: track.artist)]
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (c.dark) 0.5f else 0.28f)).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(600.dp).popIn(1f).richShadow(c, 40.dp, RoundedCornerShape(14.dp), 0.2f).clip(RoundedCornerShape(14.dp)).background(c.surface)
                .clickable(remember { MutableInteractionSource() }, indication = null) {}.testTag("file_info"),
        ) {
            Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(track.art(), loader, 54.dp, radius = 5.dp)
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    MonoText("FILE INFO", size = 9.sp, color = c.accent)
                    SerifTitle(plainTitle(track.title), 28.sp, maxLines = 1)
                    Body(listOfNotNull(track.artist, track.album, track.trackNumber?.let { "track $it" }).joinToString(" · "), size = 12.sp)
                }
                RIconButton(RichIcons.X, "Close", onClose, size = 34.dp, iconSize = 16.dp, tag = "file_info_close")
            }
            Row(Modifier.padding(start = 18.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                listOf("Audio", "Tags", "Versions", "Path").forEachIndexed { i, l ->
                    Column(Modifier.press({ tab = i }, label = l, tag = "fileinfo_tab_$i"), horizontalAlignment = Alignment.CenterHorizontally) {
                        Body(l, size = 13.sp, weight = if (i == tab) FontWeight.SemiBold else FontWeight.Normal, color = if (i == tab) c.ink else c.muted)
                        Box(Modifier.padding(top = 6.dp).width(30.dp).height(2.dp).background(if (i == tab) c.accentFill else Color.Transparent))
                    }
                }
            }
            HLine()
            Column(Modifier.padding(18.dp)) {
                when (tab) {
                    0 -> {
                        FileInfoWaveform(app, track, wave)
                        Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            InfoBox(Modifier.weight(1f), listOf("Format" to (track.codec?.uppercase() ?: "—"), "Bit depth" to (track.bitDepth?.let { "$it-bit" } ?: "—"), "Sample rate" to sampleRateLabel(track.sampleRate), "Channels" to "Stereo", "Bitrate" to (track.bitrateKbps?.let { "${grouped(it)} kbps" } ?: "—")))
                            InfoBox(Modifier.weight(1f), listOf("Quality" to signalQuality(track, null, com.harmony.desktop.engine.EqConfig()).label, "Lossless" to if (track.lossless) "Yes" else "No", "Hi-res" to if ((track.bitDepth ?: 0) > 16 || (track.sampleRate ?: 0) > 48_000) "Yes" else "No", "Genre" to (track.genre ?: "—"), "Year" to (track.year?.toString() ?: "—")))
                            val sizeLabel = fileStat?.let { "${String.format(java.util.Locale.ROOT, "%.1f", it.lengthBytes / 1_048_576.0)} MB" } ?: "—"
                            InfoBox(Modifier.weight(1f), listOf("Duration" to clock(track.durationMs), "Size" to sizeLabel, "Modified" to dateLabel(track.modified), "Plays" to index.plays(track.path).toString(), "Last played" to (index.lastPlayed(track.path).takeIf { it > 0 }?.let { agoLabel(it) } ?: "Never")))
                        }
                    }
                    1 -> InfoBox(Modifier.fillMaxWidth(), listOf("Title" to track.title, "Artist" to track.artist, "Album artist" to (track.albumArtist ?: "—"), "Album" to track.album, "Track" to (track.trackNumber?.toString() ?: "—"), "Disc" to (track.discNumber?.toString() ?: "—"), "Year" to (track.year?.toString() ?: "—"), "Genre" to (track.genre ?: "—")))
                    2 -> {
                        val versions = album?.let { versionsOf(it, index) }.orEmpty()
                        if (versions.isEmpty()) Body("Only this copy is in your library.", size = 13.sp)
                        versions.forEach { (n, ts) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Cover(ts.first().art(), loader, 32.dp, radius = 4.dp)
                                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                    Body(n, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                                    Body(formatLong(ts.first(), null).removeSuffix(" · stereo") + " · ${ts.size} tracks", size = 11.sp)
                                }
                                if (ts.any { it.path == track.path }) RBadge("This file")
                            }
                        }
                    }
                    else -> {
                        val existsLabel = when (fileStat?.isFile) {
                            true -> "Yes"
                            false -> "No · moved or deleted"
                            null -> "Checking…"
                        }
                        InfoBox(Modifier.fillMaxWidth(), listOf("File" to file.name, "Folder" to (file.parent ?: ""), "Type" to file.extension.uppercase(), "Exists" to existsLabel))
                    }
                }
                Row(Modifier.padding(top = 12.dp).fillMaxWidth().height(34.dp).clip(RoundedCornerShape(7.dp)).background(c.soft).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(RichIcons.Folder, null, tint = c.ink, modifier = Modifier.size(14.dp))
                    MonoText(track.path, Modifier.padding(start = 8.dp).weight(1f), size = 10.sp, color = c.ink)
                    RLink("Copy", {
                        runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(track.path), null) }
                        fx.toast("Path copied", RichIcons.Check)
                    }, size = 12.sp, chevron = false)
                }
            }
            HLine()
            Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                RButton("Show in folder", { showInFolder(file) }, icon = RichIcons.External, kind = RKind.Outline, height = 36.dp, enabled = fileStat?.exists == true, tag = "file_show")
                RButton("Play", { app.play(listOf(track)); onClose() }, icon = RichIcons.Play, kind = RKind.Outline, height = 36.dp)
                Spacer(Modifier.weight(1f))
                RButton("Done", onClose, kind = RKind.Primary, height = 36.dp, tag = "file_done")
            }
        }
    }
    LaunchedEffect(track.path) { tab = 0 }
}

@Composable
private fun FileInfoWaveform(app: DesktopApp, track: LocalTrack, bars: FloatArray?) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    val playing by app.deck.playing.collectAsState()
    val isCurrent = np?.key == track.path
    val position by rememberPosition(playing && isCurrent) { if (isCurrent) app.deck.positionMs() else 0L }
    val k = if (isCurrent) (position.toFloat() / track.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) else 0f
    Canvas(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(8.dp)).background(c.soft)) {
        val n = bars?.size ?: 96
        val bw = size.width / n
        for (i in 0 until n) {
            val v = bars?.get(i) ?: 0.15f
            val h = v * (size.height - 16f)
            drawRoundRect(if (i < k * n) c.accentFill else c.accent.copy(alpha = 0.35f), Offset(i * bw + bw * 0.2f, (size.height - h) / 2), Size(bw * 0.6f, h), CornerRadius(2f))
        }
    }
}

@Composable
private fun InfoBox(modifier: Modifier, rows: List<Pair<String, String>>) {
    val c = LocalHarmonyColors.current
    Column(modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, c.line, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 4.dp)) {
        rows.forEachIndexed { i, (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Body(k, Modifier.weight(1f), size = 12.sp)
                Body(v, size = 12.sp, weight = FontWeight.SemiBold, color = c.ink, maxLines = 2)
            }
            if (i < rows.lastIndex) HLine()
        }
    }
}

private fun showInFolder(f: File) {
    runCatching {
        if (System.getProperty("os.name").lowercase().contains("win")) ProcessBuilder("explorer.exe", "/select,", f.absolutePath).start()
        else java.awt.Desktop.getDesktop().open(f.parentFile)
    }
}

/** The keyboard, from anywhere in the window. */
object Shortcuts {
    /** Space, Ctrl+B, Ctrl+1…9 and Esc: before anything in the window sees them. */
    var handler: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null

    /** Seek, next, volume and find: only what nothing in the window took for itself. */
    var fallback: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null

    /** Puts the keyboard in the page's filter; null on a page without one. */
    var filter: (() -> Unit)? = null

    /** The text field being typed in: letters, space and arrows are its own. */
    internal var typing: Any? = null
}

/** Marks a text field, so the player's keys leave it alone while it has the keyboard. */
@Composable
fun Modifier.typingField(): Modifier {
    val me = remember { Any() }
    androidx.compose.runtime.DisposableEffect(me) { onDispose { if (Shortcuts.typing === me) Shortcuts.typing = null } }
    return onFocusChanged { if (it.isFocused) Shortcuts.typing = me else if (Shortcuts.typing === me) Shortcuts.typing = null }
}
