package nl.detussenpartij.tick.core.notify

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.ServerError
import org.junit.Assert.assertEquals
import org.junit.Test

/** Push stays asleep until the server offers it; then the phone's address is registered and kept up to date. */
class PushRegistrarTest {
    private val account = MutableStateFlow<AccountState>(AccountState.Loading)
    private val config = MutableStateFlow<PushConfig?>(null)
    private val tick = MutableStateFlow(0L)
    private val log = ArrayList<String>()
    private var answer: ApiResult = ApiResult.Ok(200, "{}")
    private var locale = "nl"

    private val tokens = object : PushSource {
        var token: String? = "token-1"
        var broken = false
        override suspend fun address(config: PushConfig, appId: String): PushAddress? {
            log += "token ${config.projectId} $appId"
            check(!broken) { "no Google Play services" }
            return token?.let { PushAddress(it) }
        }

        override suspend fun forget() {
            log += "forget"
        }
    }

    private val registrar = PushRegistrar(
        account = account,
        config = config,
        tick = tick,
        register = { address, app, locale -> log += "register ${address.value} $app $locale"; answer },
        unregister = { log += "unregister" },
        appPackage = "nl.example.next",
        locale = { locale },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    private val loggedIn = AccountState.LoggedIn("https://tick.test", "u1")
    private val firebase = PushConfig("tick-1", "123", "AIzaTest", mapOf("nl.example.next" to "1:123:android:abc"))

    @Test fun `a build without push says so and never does anything`() {
        assertEquals(PushState.NOT_IN_BUILD, registrar.state.value)
        account.value = loggedIn
        config.value = firebase
        registrar.retry()
        assertEquals(PushState.NOT_IN_BUILD, registrar.state.value)
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `a server without Firebase is never asked for an address`() {
        registrar.start(tokens)
        assertEquals(PushState.NOT_CONFIGURED, registrar.state.value)
        assertEquals("still reading the login: nothing yet", emptyList<String>(), log)
        account.value = loggedIn
        assertEquals(PushState.NOT_CONFIGURED, registrar.state.value)
        // Nothing was registered, so "unregister" finds nothing; Firebase is never started (forget does nothing then).
        assertEquals(listOf("unregister", "forget"), log)
    }

    @Test fun `a server that does not list this app counts as not set up`() {
        registrar.start(tokens)
        account.value = loggedIn
        log.clear()
        config.value = firebase.copy(apps = mapOf("nl.example" to "1:123:android:def"))
        assertEquals(PushState.NOT_CONFIGURED, registrar.state.value)
        assertEquals(listOf("unregister", "forget"), log)
    }

    @Test fun `with Firebase and a login the address is registered, in the phone's language`() {
        registrar.start(tokens)
        config.value = firebase
        assertEquals("nobody logged in yet", emptyList<String>(), log)
        account.value = loggedIn
        assertEquals(listOf("token tick-1 1:123:android:abc", "register token-1 nl.example.next nl"), log)
        assertEquals(PushState.ON, registrar.state.value)
    }

    @Test fun `it looks again after each sync, so a failure heals and a new language arrives`() {
        registrar.start(tokens)
        account.value = loggedIn
        answer = ApiResult.Failed(503, ServerError.NONE)
        config.value = firebase
        assertEquals(PushState.ERROR, registrar.state.value)

        answer = ApiResult.Ok(200, "{}")
        locale = "en"
        log.clear()
        tick.value = 1
        assertEquals(listOf("token tick-1 1:123:android:abc", "register token-1 nl.example.next en"), log)
        assertEquals(PushState.ON, registrar.state.value)
    }

    @Test fun `no address or a Firebase that throws is an error, not a crash`() {
        registrar.start(tokens)
        account.value = loggedIn
        tokens.token = null
        config.value = firebase
        assertEquals(PushState.ERROR, registrar.state.value)
        tokens.broken = true
        tick.value = 1
        assertEquals(PushState.ERROR, registrar.state.value)
        assertEquals(false, log.any { it.startsWith("register") })
    }

    @Test fun `a new address from Firebase is registered at once`() {
        registrar.start(tokens)
        account.value = loggedIn
        config.value = firebase
        tokens.token = "token-2"
        log.clear()
        registrar.retry()
        assertEquals(listOf("token tick-1 1:123:android:abc", "register token-2 nl.example.next nl"), log)
    }

    @Test fun `when the server stops offering push the address is given up`() {
        registrar.start(tokens)
        account.value = loggedIn
        config.value = firebase
        log.clear()
        config.value = null
        assertEquals(listOf("unregister", "forget"), log)
        assertEquals(PushState.NOT_CONFIGURED, registrar.state.value)
    }

    @Test fun `logging out gives the address up without asking the server again`() {
        registrar.start(tokens)
        account.value = loggedIn
        config.value = firebase
        log.clear()
        // The repository unregisters while the key still works; here only Firebase forgets.
        account.value = AccountState.LoggedOut("https://tick.test")
        assertEquals(listOf("forget"), log)
        assertEquals(PushState.NOT_CONFIGURED, registrar.state.value)
    }

    @Test fun `stopped it no longer follows`() = runBlocking {
        registrar.start(tokens)
        registrar.stop()
        account.value = loggedIn
        config.value = firebase
        assertEquals(emptyList<String>(), log)
        registrar.start(tokens)
        assertEquals(PushState.ON, registrar.state.value)
    }
}
