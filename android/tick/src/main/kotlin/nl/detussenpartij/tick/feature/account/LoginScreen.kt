package nl.detussenpartij.tick.feature.account

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.UnsentText
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.LoginOffers
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.FieldHint
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.Unsent
import nl.detussenpartij.tick.core.nav.rememberClose
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.taskedit.rememberLoginErrand
import nl.detussenpartij.tick.core.web.PublicEnd
import nl.detussenpartij.tick.core.web.PublicWebPage
import nl.detussenpartij.tick.core.web.WebAddress
import nl.detussenpartij.tick.core.web.WebHost
import nl.detussenpartij.tick.core.web.WebTexts

/** The steps of logging in. */
internal enum class LoginStep { Address, Password, Key }

/**
 * A state of the login screens to draw without going through them: the step, what is filled in, what went wrong,
 * what the Tick offers someone without a login ([offers]) and the line above the button ([note]).
 */
internal class LoginPreview(
    val step: LoginStep,
    val address: String = "",
    val email: String = "",
    val error: Message? = null,
    val offers: LoginOffers = LoginOffers.UNKNOWN,
    val note: Message? = null,
)

/** The app's texts for the page host without a session (`PublicWebPage` of `:core` has none of its own). */
private val PublicPageTexts = WebTexts(
    back = R.string.nat_back,
    close = R.string.nat_web_close,
    loading = R.string.nat_web_loading,
    offline = R.string.nat_web_offline,
    failed = R.string.nat_web_failed,
    retry = R.string.render_retry,
    relogin = R.string.nat_web_relogin,
    reloginNote = R.string.nat_web_relogin_note,
    reloginButton = R.string.nat_web_relogin_button,
    fileAgain = R.string.nat_web_file_again,
)

/**
 * What was typed as password or key, kept for the life of the app only: it survives a rotation, and is never written
 * to the saved state of the screen (which may reach the disk) or to a log. Empty again after every login, when a login
 * is called off, and when the form goes from the screen for another reason than a rotation.
 */
internal object LoginDraft {
    var secret: String by mutableStateOf("")
}

/**
 * Logging in. First the address of the Tick, unless the build is fixed on one ([fixedBase]) or the phone knows one:
 * the address used last, or the one the build starts on ([startBase], the Google Play app; `PrefsAccountStore`). Then
 * email address and password, or (the way out when that is not possible) a key made in the web app. Unless the build
 * is fixed, "Other address" leads to the step with the address, and that step back to [startBase]. Back goes from there
 * and from the key to the password, on the address it had; from the password, or while no address is known, it leaves.
 *
 * What the Tick offers someone without a login it says itself (`GET /api/hello`, [LoginOffers]): making an account
 * and a forgotten password open the Tick's own page inside the app, without a session ([PublicWebPage]); the demo
 * opens in the phone's browser, because a demo account may not be linked to an app (`demoGate` in src/demo.ts). A
 * Tick that does not say (an older one) keeps the two links, to the browser, as before.
 *
 * An account made on that page logs the app in at once: the page host hands over the session the page got, and that
 * is traded for the app's own key (`TickRepository.loginWithWebSession`), the same way as a password.
 *
 * @param preview what a screenshot test opens the screen on; otherwise the step follows from whether an address is known.
 */
@Composable
internal fun LoginScreen(fixedBase: String, preview: LoginPreview? = null, startBase: String = "") {
    ReportDrawn()
    val colors = TickTheme.colors
    val repo = LocalRepository.current
    val context = LocalContext.current
    val edits = LocalEditScope.current
    val account by repo.account.collectAsStateWithLifecycle()
    val known = fixedBase.ifEmpty { (account as? AccountState.LoggedOut)?.base.orEmpty() }
    var base by rememberSaveable { mutableStateOf(known) }
    var step by rememberSaveable { mutableStateOf(preview?.step ?: if (known.isEmpty()) LoginStep.Address else LoginStep.Password) }
    // What a Tick offers, with the address that said so: an answer never counts for another address.
    var told by remember { mutableStateOf(preview?.let { base to it.offers }) }
    // What this Tick offers; null until it answered (the address was known already, so nobody asked yet).
    val offers = told?.takeIf { it.first == base }?.second
    // The page of the Tick that is open over the login, by its path.
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val noted = remember { mutableStateOf(preview?.note) }
    var note by noted
    val wrong = remember { mutableStateOf(preview?.error) }
    var error by wrong
    // Somebody else logs in while something of the last person was not sent: asked, with what is in `repo.loginQuestion`.
    val question = rememberSaveable { mutableStateOf(false) }
    var asking by question
    // Opened while logged in ("Log in again" of a web page): back to where it was asked. Logged out there is no way back.
    val close = rememberClose()
    // Logging in, whatever way: it finishes, and the screen that is there then says how it went.
    val errand = rememberLoginErrand("login") { LoginHere(noted, wrong, question, close) }
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    // The server ended the login: what was not sent is still here, for the same person.
    val gone = account is AccountState.LoggedOut
    var besides by remember { mutableStateOf(emptyList<Unsent>()) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(gone, lifecycle) {
        // Again when the app comes back: a photo the camera was still making, a task typed in Quick add.
        if (gone) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { besides = repo.unsentBesides() } else besides = emptyList()
    }
    val kept = if (gone) UnsentText.what(context, sync.unsent, besides) else ""
    // Logged out here while the server could not be told.
    val keyLeft = (account as? AccountState.LoggedOut)?.keyLeft == true

    /** The one way in for every kind of login. [failed]: what is said when it did not work, and whether as a [note] or as an error. */
    fun logIn(asNote: Boolean, failed: (LoginResult) -> Message?, work: suspend () -> LoginResult) {
        error = null
        note = null
        errand.run(work) { result, here, shown ->
            when {
                result is LoginResult.Ok -> {
                    LoginDraft.secret = ""
                    here.close()
                }
                result is LoginResult.WouldLose && shown -> here.asking.value = true
                // Nobody is there for the question any more: this login ends, and everything stays as it was.
                result is LoginResult.WouldLose -> {
                    edits.launch { repo.loginCancel() }
                    Tell.show(context.applicationContext, R.string.nat_lose_kept)
                }
                shown -> (if (asNote) here.note else here.error).value = failed(result)
                else -> failed(result)?.let { Tell.show(context.applicationContext, context.getString(it.text, *it.args.toTypedArray())) }
            }
        }
    }
    fun go(to: LoginStep) {
        error = null
        step = to
    }
    BackHandler(enabled = step != LoginStep.Password && base.isNotEmpty()) { go(LoginStep.Password) }
    LaunchedEffect(base) {
        val asked = base
        if (asked.isNotEmpty() && told?.first != asked) told = asked to repo.loginOffers(asked)
    }

    fun ended(end: PublicEnd) {
        val was = page
        page = null
        when (end) {
            // Back from asking a new password: say what comes next. Whether it was asked the app does not know.
            PublicEnd.Closed -> note = if (was == WebAddress.FORGOT_PATH) Message(R.string.nat_forgot_note) else null
            is PublicEnd.Session -> {
                val mail = offers?.forgot == true
                // It did not work: the account is there, the app's key is not. The form under this line does the rest.
                logIn(asNote = true, failed = { Message(R.string.nat_signup_login) }) {
                    repo.loginWithWebSession(base, end.cookie).also {
                        if (it is LoginResult.Ok) Tell.show(context.applicationContext, if (mail) R.string.nat_signup_verify else R.string.nat_signup_ready, ok = true)
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // A card in the middle of the page, as public/login.css has it.
        BoxWithConstraints(Modifier.fillMaxSize().background(colors.side).windowInsetsPadding(WindowInsets.safeDrawing)) {
            val high = maxHeight
            Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = high).padding(16.dp), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(CARD).background(colors.bg).border(1.dp, colors.line, CARD).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.block),
            ) {
                if (kept.isNotEmpty()) NoteLine(Message(R.string.nat_kept_note, listOf(kept)))
                if (keyLeft) NoteLine(Message(R.string.nat_key_left))
                when (step) {
                    LoginStep.Address -> AddressStep(
                        typed = preview?.address ?: LoginText.host(base),
                        startError = preview?.error,
                        startBase = startBase,
                        onFound = {
                            base = it.base
                            told = it.base to it.offers
                            note = null
                            go(LoginStep.Password)
                        },
                    )
                    LoginStep.Password -> PasswordStep(
                        base = base,
                        startEmail = preview?.email.orEmpty(),
                        error = error,
                        offers = offers,
                        note = note,
                        signingIn = errand.busy,
                        onPage = {
                            note = null
                            page = it
                        },
                        onSubmit = { email, password -> logIn(asNote = false, failed = { LoginText.login(it, withKey = false) }) { repo.loginWithPassword(base, email, password) } },
                        onKey = { go(LoginStep.Key) },
                        onOtherAddress = if (fixedBase.isEmpty()) ({ go(LoginStep.Address) }) else null,
                    )
                    LoginStep.Key -> KeyStep(
                        base = base,
                        error = error,
                        signingIn = errand.busy,
                        onSubmit = { key -> logIn(asNote = false, failed = { LoginText.login(it, withKey = true) }) { repo.loginWithKey(base, key) } },
                        onPassword = { go(LoginStep.Password) },
                    )
                }
            }
            }
        }
        page?.let { path ->
            PublicWebPage(
                base = base,
                path = path,
                title = stringResource(if (path == WebAddress.FORGOT_PATH) R.string.login_forgot else R.string.login_signup),
                texts = PublicPageTexts,
                onEnd = ::ended,
            )
        }
        // Not when Android stopped the app under the question: that login is gone, and nothing on the phone has changed.
        val lose = if (asking) repo.loginQuestion else null
        if (lose != null) LoseDialog(
            text = UnsentText.lose(context, lose),
            onBack = {
                asking = false
                LoginDraft.secret = ""
                // The question may be gone from the screen before this is done.
                edits.launch { repo.loginCancel() }
            },
            onGo = {
                asking = false
                logIn(asNote = true, failed = { LoginText.login(it, withKey = false) }) { repo.loginAnyway(lose.unsent, lose.others) }
            },
        )
    }
}

/** What of the login screen the answer of a login is for: its states, and its way to close. */
private class LoginHere(
    val note: MutableState<Message?>,
    val error: MutableState<Message?>,
    val asking: MutableState<Boolean>,
    val close: () -> Boolean,
)

/** Before the login of somebody else: what of the last person is lost, with the way back as the quiet choice. */
@Composable
internal fun LoseDialog(text: String, onBack: () -> Unit, onGo: () -> Unit) {
    TickDialog(onDismiss = onBack, title = stringResource(R.string.nat_lose_title), text = text) {
        DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost, onClick = onBack)
        DialogButton(stringResource(R.string.nat_lose_ok), kind = ButtonKind.Danger, onClick = onGo)
    }
}

@Composable
private fun ColumnScope.AddressStep(typed: String, startError: Message?, startBase: String, onFound: (AddressCheck.Ok) -> Unit) {
    val repo = LocalRepository.current
    var address by rememberSaveable { mutableStateOf(typed) }
    var error by remember { mutableStateOf(startError) }
    // Goes on when the phone is turned. Without this step on the screen there is nothing to say: nothing was changed.
    val errand = rememberErrand<(AddressCheck) -> Unit>("login-address") { { if (it is AddressCheck.Ok) onFound(it) else error = LoginText.address(it) } }
    val busy = errand.busy
    val label = stringResource(R.string.set_address)
    fun check(input: String = address) {
        if (errand.busy) return
        if (input.isBlank()) {
            error = Message(R.string.err_required, listOf(label))
            return
        }
        error = null
        errand.run({ repo.checkAddress(input) }) { result, here, _ -> here(result) }
    }
    Title(stringResource(R.string.nat_connect_title))
    Intro(stringResource(R.string.nat_connect_intro))
    LoginField(
        value = address,
        onValueChange = { address = it.trim() },
        label = label,
        hint = stringResource(R.string.nat_address_hint),
        isError = error != null,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { check() }),
    )
    Submit(stringResource(if (busy) R.string.nat_checking else R.string.nat_continue), enabled = !busy) { check() }
    ErrorLine(error)
    // The way back to the Tick this build starts on.
    if (startBase.isNotEmpty()) Link(LoginText.host(startBase)) {
        if (!busy) {
            address = LoginText.host(startBase)
            check(startBase)
        }
    }
}

/**
 * @param offers what the Tick offers someone without a login; null while that is not known yet (nothing is offered).
 * @param note a line above the button (what to do after asking a new password).
 * @param error why the last login did not work.
 * @param signingIn the app is logging in: with this form, or with the account that was just made.
 * @param onPage open a page of the Tick over the login, by its path.
 */
@Composable
private fun ColumnScope.PasswordStep(
    base: String,
    startEmail: String,
    error: Message?,
    offers: LoginOffers?,
    note: Message?,
    signingIn: Boolean,
    onPage: (String) -> Unit,
    onSubmit: (email: String, password: String) -> Unit,
    onKey: () -> Unit,
    onOtherAddress: (() -> Unit)?,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val links = LocalUriHandler.current
    var email by rememberSaveable { mutableStateOf(startEmail) }
    val password = LoginDraft.secret
    val activity = LocalActivity.current
    DisposableEffect(activity) { onDispose { if (activity?.isChangingConfigurations != true) LoginDraft.secret = "" } }
    val label = stringResource(R.string.login_password)
    // As the web page: a password is asked for (`required`), an empty address goes to the server, which knows whether it may.
    var missing by remember { mutableStateOf<Message?>(null) }
    val wrong = missing ?: error
    fun submit() {
        if (signingIn) return
        missing = if (password.isEmpty()) Message(R.string.err_required, listOf(label)) else null
        if (missing == null) onSubmit(email.trim(), password)
    }
    // The page of the Tick itself, in the browser: what an older Tick does not say it offers, as before.
    fun web(path: String) {
        try {
            links.openUri(base + path)
        } catch (_: Exception) {
            // No browser on this phone: nothing to open it with.
        }
    }
    // A Tick where anybody can make an account welcomes you (`loginPage` in src/login.ts).
    val open = offers?.signup == true
    if (open) Logo()
    Title("Tick")
    if (open) Intro(stringResource(R.string.login_welcome))
    // Only where another address can be chosen.
    if (onOtherAddress != null) Host(base)
    LoginField(
        value = email,
        onValueChange = { email = it },
        label = stringResource(R.string.login_email),
        modifier = Modifier.semantics { contentType = ContentType.EmailAddress + ContentType.Username },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
    )
    SecretField(
        value = password,
        onValueChange = {
            LoginDraft.secret = it
            missing = null
        },
        label = label,
        isError = wrong != null,
        onGo = ::submit,
        modifier = Modifier.semantics { contentType = ContentType.Password },
    )
    if (wrong == null) NoteLine(note)
    Submit(stringResource(if (signingIn) R.string.nat_signing_in else R.string.login_submit), enabled = !signingIn, onClick = ::submit)
    ErrorLine(wrong)
    // The administrator of a Tick from before the accounts: the empty field above is right for them.
    if (offers?.emptyEmail == true) HintLine(stringResource(R.string.login_empty_email_hint))
    val forgot = stringResource(R.string.login_forgot)
    val signup = stringResource(R.string.login_no_account) + " " + stringResource(R.string.login_signup)
    when {
        // Not known yet: nothing is offered that may not be there.
        offers == null -> Unit
        // An older Tick does not say: the two links to its pages in the browser, as before.
        !offers.known -> {
            Link(forgot) { web(WebAddress.FORGOT_PATH) }
            Link(signup) { web(WebAddress.SIGNUP_PATH) }
        }
        else -> {
            if (offers.forgot) Link(forgot) { onPage(WebAddress.FORGOT_PATH) }
            if (offers.signup) Link(signup) { onPage(WebAddress.SIGNUP_PATH) }
            else HintLine(stringResource(R.string.login_closed_signup))
            // A demo account cannot be linked to an app, so the demo is the web app, in the browser; the line says so.
            if (offers.demo) Link(stringResource(R.string.nat_login_demo), note = stringResource(R.string.nat_opens_in_browser)) { WebHost.openInBrowser(context, base + WebAddress.DEMO_PATH) }
        }
    }
    Link(stringResource(R.string.nat_use_key), onClick = onKey)
    if (onOtherAddress != null) Link(stringResource(R.string.nat_other_address), onClick = onOtherAddress)
}

@Composable
private fun ColumnScope.KeyStep(base: String, error: Message?, signingIn: Boolean, onSubmit: (key: String) -> Unit, onPassword: () -> Unit) {
    var key by remember { mutableStateOf("") }
    val label = stringResource(R.string.set_key)
    var missing by remember { mutableStateOf<Message?>(null) }
    val wrong = missing ?: error
    fun submit() {
        if (signingIn) return
        missing = if (key.isBlank()) Message(R.string.err_required, listOf(label)) else null
        if (missing == null) onSubmit(key.trim())
    }
    Title("Tick")
    Intro(stringResource(R.string.nat_key_intro))
    Host(base)
    SecretField(value = key, onValueChange = { key = it.trim(); missing = null }, label = label, isError = wrong != null, onGo = ::submit)
    Submit(stringResource(if (signingIn) R.string.nat_signing_in else R.string.login_submit), enabled = !signingIn, onClick = ::submit)
    ErrorLine(wrong)
    Link(stringResource(R.string.nat_use_password), onClick = onPassword)
}

@Composable
private fun Title(text: String) {
    Text(text, style = TickTheme.type.title, color = TickTheme.colors.text, modifier = Modifier.fillMaxWidth().semantics { heading() })
}

@Composable
private fun Intro(text: String) {
    Text(text, style = TickTheme.type.row, color = TickTheme.colors.text, modifier = Modifier.fillMaxWidth())
}

/** The address of the Tick you log in to. */
@Composable
private fun Host(base: String) {
    Text(LoginText.host(base), style = TickTheme.type.meta, color = TickTheme.colors.muted, modifier = Modifier.fillMaxWidth())
}

/** The pin of the icon (`img.logo`). */
@Composable
private fun Logo() {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // The icon keeps a wide edge free for the shape a phone cuts it in.
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) { Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(143.dp)) }
    }
}

private val CARD = RoundedCornerShape(12.dp)

/** A field of the login with its name above it, on a quiet surface; [end] stands in the field at the right. */
@Composable
private fun LoginField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    modifier: Modifier = Modifier,
    hint: String = "",
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    end: (@Composable () -> Unit)? = null,
) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    var inside by remember { mutableStateOf(false) }
    val around = if (isError) colors.danger else if (inside) colors.accent else null
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // The field itself has this name, for a screen reader.
        Text(label, style = type.label, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.clearAndSetSemantics { })
        Row(
            Modifier.fillMaxWidth().onFocusChanged { inside = it.hasFocus }.clip(TickTheme.shapes.control).background(colors.fill)
                .then(if (around == null) Modifier else Modifier.border(2.dp, around, TickTheme.shapes.control)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).heightIn(min = 44.dp).padding(horizontal = 11.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (hint.isNotEmpty()) FieldHint(hint, typed = value.isNotEmpty(), style = type.body)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
                    textStyle = type.body.copy(color = colors.text),
                    cursorBrush = SolidColor(colors.accent),
                    singleLine = true,
                    visualTransformation = visualTransformation,
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                )
            }
            end?.invoke()
        }
    }
}

/** A password or a key: hidden as dots, with an eye that shows it. Never offered to the keyboard's dictionary. */
@Composable
private fun SecretField(value: String, onValueChange: (String) -> Unit, label: String, isError: Boolean, onGo: () -> Unit, modifier: Modifier = Modifier) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val toggle = stringResource(if (visible) R.string.nat_hide_password else R.string.nat_show_password)
    LoginField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        isError = isError,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        end = {
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { visible = !visible }.semantics { contentDescription = toggle },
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

/** What to do next, in the place where it is done; read out when it appears. */
@Composable
private fun NoteLine(note: Message?) {
    if (note == null) return
    Text(
        text = stringResource(note.text, *note.args.toTypedArray()),
        style = TickTheme.type.label,
        color = TickTheme.colors.text,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** A quiet line under the button (`p.hint` in public/login.css). */
@Composable
private fun HintLine(text: String) {
    Text(text, style = TickTheme.type.label, color = TickTheme.colors.text.copy(alpha = 0.7f), modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Submit(label: String, enabled: Boolean, onClick: () -> Unit) {
    // Always in the accent colour: what is missing is said after the tap.
    Box(
        Modifier.fillMaxWidth().clip(TickTheme.shapes.control).background(TickTheme.colors.accent).clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 11.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TickTheme.type.body, color = TickTheme.colors.accentText, textAlign = TextAlign.Center)
    }
}

/** A way out under the form; [note] is a quiet line under it that says where it leads ("Opens in your browser"). */
@Composable
private fun Link(label: String, note: String? = null, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).heightIn(min = 34.dp).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, style = TickTheme.type.label, color = TickTheme.colors.link, textAlign = TextAlign.Center)
        if (note != null) Text(note, style = TickTheme.type.meta, color = TickTheme.colors.muted, textAlign = TextAlign.Center)
    }
}
