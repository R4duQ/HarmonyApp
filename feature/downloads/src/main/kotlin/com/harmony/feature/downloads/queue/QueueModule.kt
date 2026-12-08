package com.harmony.feature.downloads.queue

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The real engine behind [SongDownloader]; tests give it a fake. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class QueueModule {
    @Binds
    abstract fun songEngines(real: RealSongEngines): SongEngines
}
