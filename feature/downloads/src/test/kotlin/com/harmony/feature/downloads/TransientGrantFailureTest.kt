package com.harmony.feature.downloads

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransientGrantFailureTest {
    @Test fun `a timeout behind caused by is retried`() =
        assertTrue(isTransientGrantExchangeFailure("Caused by: java.net.SocketTimeoutException: timeout"))

    @Test fun `a number containing 400 is not a 400`() =
        assertTrue(isTransientGrantExchangeFailure("HTTP 503 after 14002 ms"))

    @Test fun `final errors are not retried`() {
        assertFalse(isTransientGrantExchangeFailure("grant already used"))
        assertFalse(isTransientGrantExchangeFailure("HTTP 400 network rejected"))
        assertFalse(isTransientGrantExchangeFailure(null))
    }
}
