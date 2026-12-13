package com.harmony.feature.downloads

/** Whether a track can be had from a provider, as far as can be told without downloading it. */
internal enum class SpotiFlacAvailabilityState {
    /** The provider confirmed it has the recording in a lossless quality. */
    AVAILABLE,
    /** The provider confirmed it does not. */
    UNAVAILABLE,
    /**
     * Nothing confirmed it either way. The runtimes Harmony ships (SpotiFLAC
     * 4.9.6, Mornye 5.3.1) only check availability as part of a download, so
     * this is the answer until one of them offers the check on its own.
     */
    UNKNOWN,
}

/** What is known about one provider for one track before any transfer. */
internal data class SpotiFlacAvailability(
    val provider: String,
    /** The provider's own id for this exact recording is known (the match is confirmed). */
    val matched: Boolean,
    val state: SpotiFlacAvailabilityState,
    val reason: String,
)

/** Which provider ids are already exact, so nothing needs to be asked before trying that provider. */
internal object SpotiFlacProviderMatch {
    /** True when [providerId] can be tried with the ids the track already carries. */
    fun hasExactId(providerId: String, deezerId: String?, tidalId: String?, qobuzId: String?): Boolean = when (providerId) {
        "deezer" -> !deezerId.isNullOrBlank()
        "tidal-web" -> !tidalId.isNullOrBlank()
        "qobuz-web" -> !qobuzId.isNullOrBlank()
        // Amazon is found through the links song.link returns; there is no id to carry.
        else -> false
    }
}
