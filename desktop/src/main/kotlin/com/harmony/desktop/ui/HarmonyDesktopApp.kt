package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp

enum class Section(val label: String) {
    HOME("Listen"),
    SONGS("Songs"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    FAVORITES("Favourites"),
    NOW_PLAYING("Now Playing"),
    EQUALIZER("Equalizer"),
    /** The linked phone's library. */
    PHONE("Phone library"),
    CONNECT("Connect"),
    FOLDERS("Music folders"),
}

/** Where the main area is: a section, or a page opened from one. */
sealed interface Place {
    data class Top(val section: Section) : Place
    data class AlbumPage(val album: String, val artist: String) : Place
    data class ArtistPage(val artist: String) : Place
    data class Search(val query: String) : Place
    data class PhoneAlbum(val albumId: Long) : Place
    data class PhoneArtist(val artist: String) : Place
    data object AudioDetails : Place
    data object Queue : Place
    data object Pair : Place
}

/** The sidebar item a page belongs to. */
private fun Place.section(): Section? = when (this) {
    is Place.Top -> section
    is Place.AlbumPage -> Section.ALBUMS
    is Place.ArtistPage -> Section.ARTISTS
    is Place.Search -> null
    is Place.PhoneAlbum, is Place.PhoneArtist -> Section.PHONE
    Place.AudioDetails, Place.Queue -> Section.NOW_PLAYING
    Place.Pair -> Section.CONNECT
}

/**
 * Harmony for Windows (Figma "Harmony Desktop"): its own title bar, the
 * sidebar, the page, and the transport along the bottom. The queue drawer and
 * the output picker open over all of it.
 */
@Composable
fun HarmonyDesktopApp(app: DesktopApp, chrome: WindowChrome? = null) {
    val settings by app.settingsFlow.collectAsState()
    val loader = remember(app) { ImageLoader(app.covers) }
    var place by remember { mutableStateOf<Place>(Place.Top(Section.HOME)) }
    var queueOpen by remember { mutableStateOf(false) }
    var outputOpen by remember { mutableStateOf(false) }
    val phone by app.player.phone.collectAsState()
    val link by app.connect.link.collectAsState()
    val phoneLibrary by app.remote.library.collectAsState()
    val go: (Place) -> Unit = { place = it; queueOpen = false; outputOpen = false }
    val openAlbum: (String, String) -> Unit = { a, ar -> go(Place.AlbumPage(a, ar)) }

    HarmonyTheme(dark = settings.darkTheme) {
        val c = LocalHarmonyColors.current
        CompositionLocalProvider(LocalWindowChrome provides chrome) {
            Column(Modifier.fillMaxSize().background(c.background)) {
                TitleBar(onSearch = { go(Place.Search("")) })
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Row(Modifier.fillMaxSize()) {
                        Sidebar(
                            current = place.section(),
                            connectBadge = when {
                                link is com.harmony.core.remote.PhoneLink.Reconnecting -> Accent.Amber
                                phone != null -> Accent.Green
                                else -> null
                            },
                            phoneBadge = phoneLibrary?.let { if (it.linked) Accent.Green else null },
                            phoneLabel = "Phone library",
                            dark = settings.darkTheme,
                            onSelect = { go(Place.Top(it)) },
                            onToggleTheme = { app.setDarkTheme(!settings.darkTheme) },
                        )
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                AnimatedContent(
                                    targetState = place,
                                    transitionSpec = { (fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 50 }).togetherWith(fadeOut(tween(110))) },
                                ) { p -> Page(app, loader, p, go, openAlbum, onOpenQueue = { queueOpen = true }, onOpenOutput = { outputOpen = true }) }
                            }
                            Transport(
                                app, loader,
                                onOpenNowPlaying = { go(Place.Top(Section.NOW_PLAYING)) },
                                onOpenQueue = { outputOpen = false; queueOpen = true },
                                onOpenOutput = { queueOpen = false; outputOpen = !outputOpen },
                            )
                        }
                    }
                    OutputPicker(app, outputOpen, onClose = { outputOpen = false }, onOpenConnect = { go(Place.Top(Section.CONNECT)) })
                    QueueDrawer(app, loader, queueOpen, onClose = { queueOpen = false }, onFullQueue = { go(Place.Queue) })
                }
            }
        }
    }
}

@Composable
private fun Page(
    app: DesktopApp,
    loader: ImageLoader,
    p: Place,
    go: (Place) -> Unit,
    openAlbum: (String, String) -> Unit,
    onOpenQueue: () -> Unit,
    onOpenOutput: () -> Unit,
) {
    val openArtist: (String) -> Unit = { go(Place.ArtistPage(it)) }
    val nowPlaying = { go(Place.Top(Section.NOW_PLAYING)) }
    when (p) {
        is Place.Top -> when (p.section) {
            Section.HOME -> ListenPage(app, loader, onOpenAlbum = openAlbum, onOpenNowPlaying = nowPlaying, onOpenQueue = onOpenQueue)
            Section.SONGS -> SongsPage(app, loader, favoritesOnly = false, onOpenAlbum = openAlbum, onOpenArtist = openArtist, onOpenFolders = { go(Place.Top(Section.FOLDERS)) })
            Section.FAVORITES -> SongsPage(app, loader, favoritesOnly = true, onOpenAlbum = openAlbum, onOpenArtist = openArtist, onOpenFolders = { go(Place.Top(Section.FOLDERS)) })
            Section.ALBUMS -> AlbumsPage(app, loader, onOpen = openAlbum)
            Section.ARTISTS -> ArtistsPage(app, loader, onOpen = openArtist)
            Section.NOW_PLAYING -> NowPlayingPage(
                app, loader, onOpenQueue = onOpenQueue, onOpenEqualizer = { go(Place.Top(Section.EQUALIZER)) },
                onOpenOutput = onOpenOutput, onOpenDetails = { go(Place.AudioDetails) },
            )
            Section.EQUALIZER -> EqualizerPage(app)
            Section.CONNECT -> ConnectPage(app, onOpenPhoneLibrary = { go(Place.Top(Section.PHONE)) }, onPair = { go(Place.Pair) })
            Section.PHONE -> PhoneLibraryPage(app, loader, onOpenAlbum = { go(Place.PhoneAlbum(it)) }, onOpenArtist = { go(Place.PhoneArtist(it)) }, onOpenConnect = { go(Place.Top(Section.CONNECT)) })
            Section.FOLDERS -> MusicFoldersPage(app)
        }
        is Place.PhoneAlbum -> PhoneAlbumPage(app, loader, p.albumId, onBack = { go(Place.Top(Section.PHONE)) })
        is Place.PhoneArtist -> PhoneArtistPage(app, loader, p.artist, onBack = { go(Place.Top(Section.PHONE)) })
        is Place.AlbumPage -> AlbumPage(app, loader, p.album, p.artist, onOpenAlbum = openAlbum, onOpenArtist = openArtist)
        is Place.ArtistPage -> ArtistPage(app, loader, p.artist, onOpenAlbum = openAlbum, onOpenArtist = openArtist, onOpenAlbums = { go(Place.Top(Section.ALBUMS)) })
        is Place.Search -> SearchPage(app, loader, p.query, onOpenAlbum = openAlbum, onOpenArtist = openArtist)
        Place.AudioDetails -> AudioDetailsPage(app, loader, onBack = nowPlaying)
        Place.Queue -> QueuePage(app, loader, onBack = nowPlaying)
        Place.Pair -> PairPage(app, onBack = { go(Place.Top(Section.CONNECT)) }, onOpenPhoneLibrary = { go(Place.Top(Section.PHONE)) })
    }
}
