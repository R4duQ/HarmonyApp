package com.harmony.playback.service.di

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.harmony.domain.playback.ConnectController
import com.harmony.domain.playback.PlaybackController
import com.harmony.playback.service.connect.ConnectSession
import com.harmony.playback.service.controller.PlaybackConnection
import com.harmony.playback.service.player.HarmonyPlayer
import dagger.Binds
import com.harmony.core.media.artwork.ArtworkCache
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.components.ServiceComponent
import dagger.hilt.android.scopes.ServiceScoped
import javax.inject.Singleton

/**
 * Wires the playback stack:
 *  - [PlaybackController] (domain interface) -> [PlaybackConnection] for the app process
 *  - [HarmonyPlayer] owned by one service instance
 *
 * Note the two halves talk only through the MediaSession, never directly,
 * which is what keeps this working when the service is started by Android
 * Auto or a Bluetooth button with no activity alive.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackBindsModule {

    @Binds
    @Singleton
    abstract fun bindPlaybackController(impl: PlaybackConnection): PlaybackController

    @Binds
    @Singleton
    abstract fun bindPhoneLink(impl: com.harmony.playback.service.connect.PhoneLink): com.harmony.domain.playback.PhoneLinkController

    @Binds
    @Singleton
    abstract fun bindConnectController(impl: ConnectSession): ConnectController

    @Binds
    @Singleton
    abstract fun bindPairedComputers(impl: ConnectSession): com.harmony.domain.playback.PairedComputers
}

@OptIn(UnstableApi::class)
@Module
@InstallIn(ServiceComponent::class)
object PlaybackProvidesModule {

    @Provides
    @ServiceScoped
    fun provideHarmonyPlayer(
        @ApplicationContext context: Context,
        artworkCache: ArtworkCache,
        remoteMedia: com.harmony.playback.service.connect.RemoteMedia,
        dolby: com.harmony.domain.library.dolby.DolbyVersionRepository,
    ): HarmonyPlayer = HarmonyPlayer(context, artworkCache, remoteMedia, dolby)

}

@Module
@InstallIn(SingletonComponent::class)
object PlaybackContextModule {
    @Provides
    @Singleton
    fun provideContext(@ApplicationContext context: Context): Context = context
}
