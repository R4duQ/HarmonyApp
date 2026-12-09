package com.harmony.core.ui.network

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest

@Immutable
data class InternetState(
    val ready: Boolean = false,
    val secondsUntilReady: Int = 0,
) {
    val message: String
        get() = if (secondsUntilReady > 0) {
            "Internet is back. Refreshing in $secondsUntilReady s…"
        } else {
            "Connect to the internet to use Discover and download music."
        }
}

/**
 * First validated emission becomes ready immediately (no fake 5s delay on app launch).
 * A subsequent loss resets to offline and triggers the 5-second recovery countdown once back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun Flow<Boolean>.withInternetRecovery(recoverySeconds: Int = 5): Flow<InternetState> = flow {
    var hadOfflineState = false
    emitAll(
        distinctUntilChanged().transformLatest { validated ->
            if (!validated) {
                hadOfflineState = true
                emit(InternetState(ready = false, secondsUntilReady = 0))
            } else if (!hadOfflineState) {
                emit(InternetState(ready = true, secondsUntilReady = 0))
            } else {
                for (seconds in recoverySeconds downTo 1) {
                    emit(InternetState(ready = false, secondsUntilReady = seconds))
                    delay(1_000)
                }
                hadOfflineState = false
                emit(InternetState(ready = true, secondsUntilReady = 0))
            }
        },
    )
}
