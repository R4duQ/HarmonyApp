package com.harmony.feature.downloads.queue

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The real engines, library and WorkManager behind the queue; tests give it fakes. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class QueueModule {
    @Binds
    abstract fun songEngines(real: RealSongEngines): SongEngines

    @Binds
    abstract fun queueEngine(real: RealQueueEngine): QueueEngine

    @Binds
    abstract fun queueLibrary(real: RealQueueLibrary): QueueLibrary

    @Binds
    abstract fun groupFinisher(real: SpotifyPlaylistGroups): GroupFinisher

    @Binds
    abstract fun queueStarter(real: RealQueueStarter): QueueStarter
}
