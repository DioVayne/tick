package nl.detussenpartij.tick.feature.account

import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.LocalNavigator

/** The steps of logging in. */
internal enum class LoginStep { Address, Password, Key }

/** A state of the login screens to draw without going through them: the step, what is filled in, and what went wrong. */
internal class LoginPreview(val step: LoginStep, val address: String = "", val email: String = "", val error: Message? = null)

/**
 * What was typed as password or key, kept for the life of the app only: it survives a rotation, and is never written
 * to the saved state of the screen (which may reach the disk) or to a log.
 */
internal object LoginDraft {
    @Volatile var secret: String = ""
}

/**
 * Logging in. First the address of the Tick, unless the build is fixed on one ([fixedBase]) or the phone still knows
 * the address used last; then email address and password, or (the way out when that is not possible) a key made in
 * the web app. Forgot password and Create account open the Tick's own pages in the browser.
 *
 * @param preview what a screenshot test opens the screen on; otherwise the step follows from whether an address is known.
 */
@Composable
internal fun LoginScreen(fixedBase: String, preview: LoginPreview? = null) {
    ReportDrawn()
    val colors = TickTheme.colors
    val repo = LocalRepository.current
    val account by repo.account.collectAsStateWithLifecycle()
    val known = fixedBase.ifEmpty { (account as? AccountState.LoggedOut)?.base.orEmpty() }
    var base by rememberSaveable { mutableStateOf(known) }
    var step by rememberSaveable { mutableStateOf(preview?.step ?: if (known.isEmpty()) LoginStep.Address else LoginStep.Password) }
    Box(
        modifier = Modifier.fillMaxSize().background(colors.bg).windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 24.dp).padding(top = 56.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.block),
        ) {
            when (step) {
                LoginStep.Address -> AddressStep(
                    typed = preview?.address ?: LoginText.host(base),
                    startError = preview?.error,
                    onFound = {
                        base = it
                        step = LoginStep.Password
                    },
                )
                LoginStep.Password -> PasswordStep(
                    base = base,
                    startEmail = preview?.email.orEmpty(),
                    startError = preview?.error,
                    onKey = { step = LoginStep.Key },
                    onOtherAddress = if (fixedBase.isEmpty()) ({ step = LoginStep.Address }) else null,
                )
                LoginStep.Key -> KeyStep(base = base, onPassword = { step = LoginStep.Password })
            }
        }
    }
}

@Composable
private fun ColumnScope.AddressStep(typed: String, startError: Message?, onFound: (String) -> Unit) {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    var address by rememberSaveable { mutableStateOf(typed) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(startError) }
    fun check() {
        if (busy || address.isBlank()) return
        busy = true
        error = null
        scope.launch {
            val result = repo.checkAddress(address)
            busy = false
            if (result is AddressCheck.Ok) onFound(result.base) else error = LoginText.address(result)
        }
    }
    Title(stringResource(R.string.nat_connect_title))
    Intro(stringResource(R.string.nat_connect_intro))
    OutlinedTextField(
        value = address,
        onValueChange = { address = it.trim() },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.set_address)) },
        placeholder = { Text(stringResource(R.string.nat_address_hint)) },
        singleLine = true,
        isError = error != null,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { check() }),
    )
    ErrorLine(error)
    Submit(stringResource(if (busy) R.string.nat_checking else R.string.nat_continue), enabled = !busy && address.isNotBlank(), onClick = ::check)
}

@Composable
private fun ColumnScope.PasswordStep(base: String, startEmail: String, startError: Message?, onKey: () -> Unit, onOtherAddress: (() -> Unit)?) {
    val repo = LocalRepository.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val links = LocalUriHandler.current
    var email by rememberSaveable { mutableStateOf(startEmail) }
    var password by remember { mutableStateOf(LoginDraft.secret) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(startError) }
    fun submit() {
        if (busy || password.isEmpty()) return
        busy = true
        error = null
        scope.launch {
            val result = repo.loginWithPassword(base, email.trim(), password)
            if (result is LoginResult.Ok) LoginDraft.secret = ""
            busy = false
            // Opened while logged in ("Log in again" of a web page): back to where it was asked. Logged out there is no way back.
            if (result is LoginResult.Ok) nav.back()
            error = LoginText.login(result, withKey = false)
        }
    }
    // The page of the Tick itself, in the browser: resetting a password and making an account are done there.
    fun web(path: String) {
        try {
            links.openUri(base + path)
        } catch (_: Exception) {
            // No browser on this phone: nothing to open it with.
        }
    }
    Title("Tick")
    Intro(stringResource(R.string.login_welcome))
    Text(LoginText.host(base), style = TickTheme.type.meta, color = TickTheme.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        value = email,
        onValueChange = { email = it },
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress + ContentType.Username },
        label = { Text(stringResource(R.string.login_email)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
    )
    SecretField(
        value = password,
        onValueChange = {
            password = it
            LoginDraft.secret = it
        },
        label = stringResource(R.string.login_password),
        isError = error != null,
        onGo = ::submit,
        modifier = Modifier.semantics { contentType = ContentType.Password },
    )
    ErrorLine(error)
    Submit(stringResource(if (busy) R.string.nat_signing_in else R.string.login_submit), enabled = !busy && password.isNotEmpty(), onClick = ::submit)
    Spacer(Modifier.height(TickTheme.spacing.tight))
    Link(stringResource(R.string.login_forgot)) { web("/forgot") }
    Link(stringResource(R.string.login_no_account) + " " + stringResource(R.string.login_signup)) { web("/signup") }
    Link(stringResource(R.string.nat_use_key), onClick = onKey)
    if (onOtherAddress != null) Link(stringResource(R.string.nat_other_address), onClick = onOtherAddress)
}

@Composable
private fun ColumnScope.KeyStep(base: String, onPassword: () -> Unit) {
    val repo = LocalRepository.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Message?>(null) }
    fun submit() {
        if (busy || key.isBlank()) return
        busy = true
        error = null
        scope.launch {
            val result = repo.loginWithKey(base, key.trim())
            busy = false
            if (result is LoginResult.Ok) nav.back() // as with the password
            error = LoginText.login(result, withKey = true)
        }
    }
    Title("Tick")
    Intro(stringResource(R.string.nat_key_intro))
    Text(LoginText.host(base), style = TickTheme.type.meta, color = TickTheme.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    SecretField(value = key, onValueChange = { key = it.trim() }, label = stringResource(R.string.set_key), isError = error != null, onGo = ::submit)
    ErrorLine(error)
    Submit(stringResource(if (busy) R.string.nat_signing_in else R.string.login_submit), enabled = !busy && key.isNotBlank(), onClick = ::submit)
    Spacer(Modifier.height(TickTheme.spacing.tight))
    Link(stringResource(R.string.nat_use_password), onClick = onPassword)
}

@Composable
private fun Title(text: String) {
    Text(text, style = TickTheme.type.title, color = TickTheme.colors.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().semantics { heading() })
}

@Composable
private fun Intro(text: String) {
    Text(text, style = TickTheme.type.body, color = TickTheme.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

/** A password or a key: hidden as dots, with an eye that shows it. Never offered to the keyboard's dictionary. */
@Composable
private fun SecretField(value: String, onValueChange: (String) -> Unit, label: String, isError: Boolean, onGo: () -> Unit, modifier: Modifier = Modifier) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val toggle = stringResource(if (visible) R.string.nat_hide_password else R.string.nat_show_password)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { visible = !visible }.semantics { contentDescription = toggle },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (visible) TickIcons.EyeOff else TickIcons.Eye, contentDescription = null, tint = TickTheme.colors.muted, modifier = Modifier.size(22.dp))
            }
        },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
    )
}

/** Why it did not work, read out when it appears. Takes no room while there is nothing to say. */
@Composable
private fun ErrorLine(error: Message?) {
    if (error == null) return
    Text(
        text = stringResource(error.text, *error.args.toTypedArray()),
        style = TickTheme.type.label,
        color = TickTheme.colors.danger,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Submit(label: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = TickTheme.shapes.control, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(label, style = TickTheme.type.body, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Link(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.label, color = TickTheme.colors.link, textAlign = TextAlign.Center)
    }
}
