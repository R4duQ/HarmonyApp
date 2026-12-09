package com.harmony.data.library

import com.harmony.core.database.dao.DolbyVersionDao
import com.harmony.core.database.entity.DolbyVersionEntity
import com.harmony.core.datastore.SettingsRepository
import com.harmony.domain.library.dolby.DolbyChoice
import com.harmony.domain.library.dolby.DolbyCodec
import com.harmony.domain.library.dolby.DolbyDecoders
import com.harmony.domain.library.dolby.DolbyKeys
import com.harmony.domain.library.dolby.DolbyVersion
import com.harmony.domain.library.dolby.DolbyVersionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DolbyVersionRepositoryImpl @Inject constructor(
    private val dao: DolbyVersionDao,
    private val settings: SettingsRepository,
    private val decoders: DolbyDecoders,
) : DolbyVersionRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Eagerly: the player asks synchronously while it prepares a song.
    override val versions: StateFlow<Map<String, DolbyVersion>> = dao.observeAll()
        .map { rows -> rows.mapNotNull { it.toModel() }.associateBy { DolbyKeys.song(it.songUri) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override val playable: StateFlow<Map<String, DolbyVersion>> = combine(
        versions,
        settings.settings.map { it.dolbyPlayback }.distinctUntilChanged(),
    ) { all, enabled -> DolbyChoice.playable(all, enabled, decoders) }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override fun canDecode(codec: DolbyCodec): Boolean = decoders.canDecode(codec)

    override suspend fun downloadsWanted(): Boolean =
        settings.settings.first().dolbyDownloads && DolbyCodec.entries.any(decoders::canDecode)

    override suspend fun record(version: DolbyVersion) {
        val normalizedKey = DolbyKeys.song(version.songUri)
        val obsolete = dao.getAll()
            .filter { DolbyKeys.song(it.songUri) == normalizedKey && it.uri != version.uri }
            .map { it.uri }
        dao.replaceVersion(
            version = DolbyVersionEntity(
                uri = version.uri,
                songUri = version.songUri,
                codec = version.codec.name,
                channels = version.channels,
                sampleRateHz = version.sampleRateHz,
                bitrateKbps = version.bitrateKbps,
                provider = version.provider,
                addedAt = version.addedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
            ),
            obsoleteUris = obsolete,
        )
    }

    override suspend fun forget(uri: String) = dao.delete(uri)

    private fun DolbyVersionEntity.toModel(): DolbyVersion? = DolbyCodec.fromName(codec)?.let {
        DolbyVersion(songUri, uri, it, channels, sampleRateHz, bitrateKbps, provider, addedAt)
    }
}
