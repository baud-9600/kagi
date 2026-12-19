package de.asdfghasdfgh.kagi.ui

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD
import de.asdfghasdfgh.kagi.Locker
import de.asdfghasdfgh.kagi.Prefs
import de.asdfghasdfgh.kagi.R
import de.asdfghasdfgh.kagi.vault.BitwardenClient
import de.asdfghasdfgh.kagi.vault.Fingerprint
import de.asdfghasdfgh.kagi.vault.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The way in: the server, the email and the master password, or a fingerprint that keeps the
 * master password behind the phone's key store. The account last used is filled in; the password
 * never is.
 */
@Composable
fun UnlockScreen(
    prefs: Prefs,
    onLoggedIn: () -> Unit,
    onAbout: (() -> Unit)?,
    onGenerate: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val savedServer = prefs.server
    val savedEmail = prefs.email
    val savedAccount = if (!savedServer.isNullOrBlank() && !savedEmail.isNullOrBlank()) {
        Session.accountKey(savedServer, savedEmail)
    } else {
        null
    }
    var server by remember(savedServer) { mutableStateOf(savedServer.orEmpty()) }
    var email by remember(savedEmail) { mutableStateOf(savedEmail.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var verify by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var fingerprint by remember(savedAccount) {
        mutableStateOf(savedAccount != null && Fingerprint.enrolledFor(context, savedAccount) && Fingerprint.available(context) is Fingerprint.Available.Yes)
    }
    val passwordFocus = remember { FocusRequester() }
    val serverFocus = remember { FocusRequester() }
    val codeFocus = remember { FocusRequester() }
    val fingerprintTitle = stringResource(R.string.fingerprint_open_title)
    val fingerprintNegative = stringResource(R.string.fingerprint_use_password)

    fun clearCode() {
        verify = false
        code = ""
        info = null
    }

    fun rememberAccount() {
        val open = Session.open
        prefs.server = open?.server ?: BitwardenClient.normalizeServer(server)
        prefs.email = open?.email ?: email.trim()
        fingerprint = savedAccount != null && Fingerprint.enrolledFor(context, prefs.accountKey.orEmpty())
    }

    fun opened(r: Session.Opened, byFingerprint: Boolean) {
        when (r) {
            Session.Opened.Done -> {
                password = ""
                clearCode()
                problem = null
                onLoggedIn()
            }
            Session.Opened.WrongPassword -> if (byFingerprint) {
                // The password was changed elsewhere: what was kept no longer opens the account.
                Fingerprint.forget(context)
                fingerprint = false
                problem = context.getString(R.string.fingerprint_password_changed)
            } else {
                problem = context.getString(R.string.unlock_wrong)
            }
            Session.Opened.TwoFactor -> problem = context.getString(R.string.login_twofactor)
            Session.Opened.NewDevice -> if (byFingerprint) {
                clearCode()
                problem = context.getString(R.string.login_new_device_fingerprint)
            } else {
                verify = true
                code = ""
                info = null
                problem = null
            }
            Session.Opened.InvalidCode -> problem = context.getString(R.string.login_code_wrong)
            is Session.Opened.Unreachable -> problem = context.getString(R.string.login_unreachable, r.reason)
            is Session.Opened.Failed -> problem = context.getString(R.string.login_failed, r.reason)
        }
    }

    fun signIn() {
        if (busy || email.isBlank() || password.isEmpty() || server.isBlank()) return
        busy = true
        problem = null
        info = null
        keyboard?.hide()
        scope.launch {
            val r = withContext(Dispatchers.IO) { Session.login(context, server, email, password) }
            busy = false
            if (r == Session.Opened.Done) rememberAccount()
            opened(r, byFingerprint = false)
        }
    }

    fun verifyCode() {
        if (busy || code.isBlank()) return
        busy = true
        problem = null
        info = null
        keyboard?.hide()
        scope.launch {
            val r = withContext(Dispatchers.IO) { Session.login(context, server, email, password, code) }
            busy = false
            if (r == Session.Opened.Done) rememberAccount()
            opened(r, byFingerprint = false)
        }
    }

    fun resendCode() {
        if (busy) return
        busy = true
        problem = null
        info = null
        scope.launch {
            when (val r = withContext(Dispatchers.IO) { Session.resendCode(context, server, email, password) }) {
                Session.Sent.Done -> info = context.getString(R.string.login_code_sent)
                is Session.Sent.Failed -> problem = context.getString(R.string.login_resend_failed, r.reason)
            }
            busy = false
        }
    }

    /** The phone's fingerprint sheet; what it unlocks is the master password, kept encrypted. */
    fun unlockByFingerprint() {
        if (busy || savedAccount == null) return
        val cipher = try {
            Fingerprint.cipherToOpen(context, savedAccount)
        } catch (e: KeyPermanentlyInvalidatedException) {
            // A fingerprint was added or removed on the phone: the key is gone, by design.
            Fingerprint.forget(context)
            fingerprint = false
            problem = context.getString(R.string.fingerprint_changed)
            runCatching { passwordFocus.requestFocus() }
            return
        } catch (e: Exception) {
            Fingerprint.forget(context)
            fingerprint = false
            problem = context.getString(R.string.fingerprint_failed, e.message ?: e.javaClass.simpleName)
            runCatching { passwordFocus.requestFocus() }
            return
        }
        if (cipher == null) {
            fingerprint = false
            runCatching { passwordFocus.requestFocus() }
            return
        }
        busy = true
        problem = null
        keyboard?.hide()
        Fingerprint.prompt(context, fingerprintTitle, savedEmail, fingerprintNegative, cipher) { read ->
            when (read) {
                is Fingerprint.Read.Done -> {
                    scope.launch {
                        val secret = runCatching { Fingerprint.open(context, read.cipher) }.getOrNull()
                        if (secret == null) {
                            busy = false
                            Fingerprint.forget(context)
                            fingerprint = false
                            problem = context.getString(R.string.fingerprint_changed)
                            runCatching { passwordFocus.requestFocus() }
                            return@launch
                        }
                        val r = withContext(Dispatchers.IO) {
                            Session.login(context, secret.server, secret.email, secret.password)
                        }
                        busy = false
                        if (r == Session.Opened.Done) {
                            prefs.server = secret.server
                            prefs.email = secret.email
                        }
                        opened(r, byFingerprint = true)
                    }
                }
                Fingerprint.Read.Cancelled -> {
                    busy = false
                    runCatching { passwordFocus.requestFocus() }
                }
                is Fingerprint.Read.Failed -> {
                    busy = false
                    problem = context.getString(R.string.fingerprint_failed, read.message)
                    runCatching { passwordFocus.requestFocus() }
                }
            }
        }
    }

    LaunchedEffect(savedAccount) {
        // With an account already known, the password is the only thing to type. On the very
        // first run, no field takes the keyboard: the whole form can be read first.
        if (fingerprint) unlockByFingerprint() else if (savedAccount != null) runCatching { passwordFocus.requestFocus() }
    }
    LaunchedEffect(verify) {
        if (verify) runCatching { codeFocus.requestFocus() }
    }

    Frame(
        title = stringResource(R.string.app_name),
        actions = { if (onAbout != null) BarButton(Icons.Info, stringResource(R.string.cd_about), onAbout) },
    ) {
        PagedColumn(Modifier.fillMaxWidth()) {
            item {
                Say(
                    stringResource(if (savedAccount != null) R.string.login_account else R.string.login_what),
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
                )
            }
            item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    TextMMD(text = stringResource(R.string.login_server), style = MaterialTheme.typography.labelSmall)
                    TextFieldMMD(
                        value = server,
                        onValueChange = { server = it; problem = null; if (verify) clearCode() },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().focusRequester(serverFocus),
                    )
                }
            }
            item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    TextMMD(text = stringResource(R.string.login_email), style = MaterialTheme.typography.labelSmall)
                    TextFieldMMD(
                        value = email,
                        onValueChange = { email = it; problem = null; if (verify) clearCode() },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    TextMMD(text = stringResource(R.string.unlock_password), style = MaterialTheme.typography.labelSmall)
                    TextFieldMMD(
                        value = password,
                        onValueChange = { password = it; problem = null; if (verify) clearCode() },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onDone = { if (verify) verifyCode() else signIn() }),
                        trailingIcon = {
                            BarButton(
                                if (shown) Icons.VisibilityOff else Icons.Visibility,
                                stringResource(if (shown) R.string.cd_hide else R.string.cd_show),
                            ) { shown = !shown }
                        },
                        modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus),
                    )
                }
            }
            if (verify) {
                item {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                        Say(stringResource(R.string.login_new_device))
                        Spacer(Modifier.height(8.dp))
                        TextMMD(text = stringResource(R.string.login_code), style = MaterialTheme.typography.labelSmall)
                        TextFieldMMD(
                            value = code,
                            onValueChange = { code = it; problem = null },
                            singleLine = true,
                            enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                            keyboardActions = KeyboardActions(onDone = { verifyCode() }),
                            modifier = Modifier.fillMaxWidth().focusRequester(codeFocus),
                        )
                    }
                }
            }
            item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp)) {
                    when {
                        busy -> Say(stringResource(R.string.unlock_opening))
                        problem != null -> Say(problem!!, bold = true)
                        info != null -> Say(info!!)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (verify) {
                        FootButton(stringResource(R.string.login_verify), enabled = !busy && code.isNotBlank()) { verifyCode() }
                    } else {
                        FootButton(stringResource(if (savedAccount != null) R.string.unlock else R.string.login_go), enabled = !busy) { signIn() }
                    }
                }
            }
            if (verify) {
                item {
                    PlainRow(stringResource(R.string.login_resend), onPress = { resendCode() })
                }
                item {
                    PlainRow(stringResource(R.string.login_code_cancel), onPress = {
                        clearCode()
                        problem = null
                    })
                }
            }
            if (fingerprint) {
                item {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                        FootButton(stringResource(R.string.unlock_fingerprint), enabled = !busy) { unlockByFingerprint() }
                    }
                }
            }
            if (savedAccount != null) {
                item {
                    PlainRow(stringResource(R.string.login_forget), onPress = {
                        Session.lock()
                        Fingerprint.forget(context)
                        prefs.server = null
                        prefs.email = null
                        server = ""
                        email = ""
                        password = ""
                        clearCode()
                        fingerprint = false
                        problem = null
                    })
                }
            }
            if (onGenerate != null) item { PlainRow(stringResource(R.string.gen_open), onPress = onGenerate) }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

/** A password box with its own show/hide, ending in [onDone] when the keyboard's key says so. */
@Composable
internal fun PasswordField(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    ime: ImeAction,
    modifier: Modifier = Modifier,
    next: FocusRequester? = null,
    onDone: () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    TextFieldMMD(
        value = value,
        onValueChange = onValue,
        singleLine = true,
        placeholder = { TextMMD(text = placeholder, style = MaterialTheme.typography.labelSmall) },
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ime, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onDone() }, onNext = { next?.requestFocus() }),
        trailingIcon = {
            BarButton(if (shown) Icons.VisibilityOff else Icons.Visibility, stringResource(if (shown) R.string.cd_hide else R.string.cd_show)) { shown = !shown }
        },
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Fingerprint unlock turned on for [account], with the vault open: the server, email and master
 * password go behind a fresh key-store key, after one reading at the phone's fingerprint sheet.
 * [onDone] hears whether it is on now. Anything short of a full success leaves it off.
 */
internal fun enrolFingerprint(context: Context, account: String, title: String, subtitle: String?, onDone: (Boolean) -> Unit) {
    val secret = Session.secret()
    if (secret == null) {
        Notice.say(context.getString(R.string.fingerprint_cannot, "the account is locked"))
        onDone(false)
        return
    }
    val cipher = try {
        Fingerprint.cipherToEnrol(account)
    } catch (e: Exception) {
        Fingerprint.forget(context)
        Notice.say(context.getString(R.string.fingerprint_cannot, e.message ?: e.javaClass.simpleName))
        onDone(false)
        return
    }
    // The sheet is the phone's, not this app's; it must not count as leaving.
    Locker.errand()
    Fingerprint.prompt(context, title, subtitle, context.getString(R.string.fingerprint_not_now), cipher) { read ->
        when (read) {
            is Fingerprint.Read.Done -> {
                val failed = runCatching { Fingerprint.enrol(context, account, read.cipher, secret) }.exceptionOrNull()
                if (failed == null) {
                    Notice.say(context.getString(R.string.fingerprint_on))
                    onDone(true)
                } else {
                    Fingerprint.forget(context)
                    Notice.say(context.getString(R.string.fingerprint_cannot, failed.message ?: failed.javaClass.simpleName))
                    onDone(false)
                }
            }
            Fingerprint.Read.Cancelled -> {
                Fingerprint.forget(context)
                onDone(false)
            }
            is Fingerprint.Read.Failed -> {
                Fingerprint.forget(context)
                Notice.say(context.getString(R.string.fingerprint_cannot, read.message))
                onDone(false)
            }
        }
    }
}
