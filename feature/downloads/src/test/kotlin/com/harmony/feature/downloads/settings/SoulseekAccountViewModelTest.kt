package com.harmony.feature.downloads.settings

import com.harmony.feature.downloads.SoulseekConnectionState
import com.harmony.feature.downloads.SoulseekConnectionStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Signing in and out of Soulseek from Settings: the name is offered again, the password is never kept. */
@OptIn(ExperimentalCoroutinesApi::class)
class SoulseekAccountViewModelTest {
    private class Access(var saved: String = "") : SoulseekAccess {
        override val connection = MutableStateFlow(SoulseekConnectionState())
        val signIns = mutableListOf<Pair<String, String>>()
        var refuse: String? = null
        var signedOut = 0
        override fun savedUsername() = saved
        override suspend fun connect(username: String, password: String) {
            signIns += username to password
            refuse?.let { throw IllegalStateException(it) }
            connection.value = SoulseekConnectionState(SoulseekConnectionStatus.CONNECTED, username)
        }
        override suspend fun disconnect() {
            signedOut++
            connection.value = SoulseekConnectionState()
        }
    }

    private val scope = TestScope(UnconfinedTestDispatcher())

    @Test fun theSavedNameIsFilledIn() {
        val vm = SoulseekAccountViewModel(Access(saved = "mirasol"), scope)
        assertEquals("mirasol", vm.state.value.username)
        assertEquals("", vm.state.value.password)
        assertFalse(vm.state.value.canSignIn)
    }

    @Test fun signingInSendsTheTrimmedNameAndForgetsThePassword() {
        val access = Access()
        val vm = SoulseekAccountViewModel(access, scope)
        vm.setUsername("  mirasol ")
        vm.setPassword("secret")
        assertTrue(vm.state.value.canSignIn)
        vm.signIn()
        assertEquals(listOf("mirasol" to "secret"), access.signIns)
        assertTrue(vm.state.value.connected)
        assertEquals("", vm.state.value.password)
    }

    @Test fun aRefusedSignInSaysWhyAndKeepsTheForm() {
        val access = Access().apply { refuse = "Wrong password" }
        val vm = SoulseekAccountViewModel(access, scope)
        vm.setUsername("mirasol")
        vm.setPassword("nope")
        vm.signIn()
        assertEquals("Wrong password", vm.state.value.problem)
        assertEquals("nope", vm.state.value.password)
        vm.setPassword("nope2")
        assertNull(vm.state.value.problem)
    }

    @Test fun theSessionsOwnErrorIsShown() {
        val access = Access()
        val vm = SoulseekAccountViewModel(access, scope)
        access.connection.value = SoulseekConnectionState(SoulseekConnectionStatus.ERROR, message = "Signed in somewhere else")
        assertEquals("Signed in somewhere else", vm.state.value.problem)
    }

    @Test fun nothingIsSentWhileSigningIn() {
        val access = Access()
        val vm = SoulseekAccountViewModel(access, scope)
        vm.setUsername("mirasol")
        vm.setPassword("secret")
        access.connection.value = SoulseekConnectionState(SoulseekConnectionStatus.CONNECTING)
        vm.signIn()
        assertTrue(access.signIns.isEmpty())
    }

    @Test fun signingOutEndsTheSession() {
        val access = Access()
        val vm = SoulseekAccountViewModel(access, scope)
        vm.setUsername("mirasol"); vm.setPassword("secret"); vm.signIn()
        vm.signOut()
        assertEquals(1, access.signedOut)
        assertFalse(vm.state.value.connected)
    }
}
