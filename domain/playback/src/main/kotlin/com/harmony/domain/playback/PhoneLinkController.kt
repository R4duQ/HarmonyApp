package com.harmony.domain.playback

import kotlinx.coroutines.flow.StateFlow

/** The phone link as Play on shows it. */
sealed interface PhoneLinkStatus {
    /** Switched off, or nothing to link (nothing loaded, playing on a computer, no computer paired). */
    data object Off : PhoneLinkStatus

    /** Looking for a paired computer on this network. */
    data object Searching : PhoneLinkStatus

    /** Shown on [computer], which can steer the music. */
    data class Linked(val computerId: String, val computer: String) : PhoneLinkStatus
}

/**
 * The phone link: while this phone plays, a paired computer running Harmony
 * shows what it plays, live, and can play, pause, skip and seek it. It runs
 * by itself; [setEnabled] switches it off (and on).
 */
interface PhoneLinkController {
    val enabled: StateFlow<Boolean>
    val status: StateFlow<PhoneLinkStatus>
    /** Latest synced phone volume change while linked to a computer. */
    val volumeFeedback: StateFlow<VolumeFeedback?>
    fun setEnabled(on: Boolean)
}
