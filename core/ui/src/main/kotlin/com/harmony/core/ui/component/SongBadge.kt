package com.harmony.core.ui.component

import androidx.compose.runtime.compositionLocalOf
import com.harmony.core.model.Song

/**
 * A second tag a song list can show next to the quality: "ATMOS" for a song
 * that plays from its Dolby Atmos version on this phone. Null for none; the
 * screen that knows provides it.
 */
val LocalSongBadge = compositionLocalOf<(Song) -> String?> { { null } }
