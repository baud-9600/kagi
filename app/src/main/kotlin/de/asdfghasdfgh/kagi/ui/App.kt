package de.asdfghasdfgh.kagi.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import de.asdfghasdfgh.kagi.Prefs
import de.asdfghasdfgh.kagi.R
import de.asdfghasdfgh.kagi.importer.Found
import de.asdfghasdfgh.kagi.importer.Import
import de.asdfghasdfgh.kagi.importer.Qr
import de.asdfghasdfgh.kagi.importer.Recognised
import de.asdfghasdfgh.kagi.otp.OtpField
import de.asdfghasdfgh.kagi.otp.OtpSpec
import de.asdfghasdfgh.kagi.vault.Draft
import de.asdfghasdfgh.kagi.vault.Fingerprint
import de.asdfghasdfgh.kagi.vault.Session
import de.asdfghasdfgh.kagi.vault.Vault
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the person is, inside an open vault. */
sealed class Route {
    object Home : Route()
    data class Entry(val uuid: UUID) : Route()
    /** A new entry ([uuid] null) or a change to one; [draft] is what has been typed so far. */
    class Edit(val uuid: UUID?, val draft: MutableState<Draft>) : Route()
    /** Adding a code: to the entry being edited ([into]), or as new entries. */
    class AddCode(val into: Edit?) : Route()
    class Review(val found: Found) : Route()
    class Kauth(val blob: String, val into: Edit?) : Route()
    /** The password generator: for the entry being edited ([into]), or on its own. */
    class Generator(val into: Edit?) : Route()
    object Settings : Route()
}

/**
 * The whole app: the account, then what is in it.
 *
 * Locking (by hand, by the clock, by the screen going dark) drops the open vault and with it
 * every screen inside it; unlocking starts again at the list.
 */
@Composable
fun App(incoming: Intent?, onIncomingTaken: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()
    val open by Session.state.collectAsState()

    // Codes shared to the app while it was locked, waiting for the unlock.
    var waiting by remember { mutableStateOf<Found?>(null) }
    var waitingBlob by remember { mutableStateOf<String?>(null) }
    val stack = remember { mutableStateListOf<Route>(Route.Home) }
    var about by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }

    LaunchedEffect(open == null) {
        generating = false
        if (open == null) {
            stack.clear()
            stack.add(Route.Home)
        }
    }

    LaunchedEffect(incoming) {
        val intent = incoming ?: return@LaunchedEffect
        onIncomingTaken()
        when (val what = Incoming.read(context, intent)) {
            is Incoming.What.Codes -> when (val r = what.recognised) {
                is Recognised.Codes -> if (open != null) stack.add(Route.Review(r.found)) else waiting = r.found
                is Recognised.KauthBackup -> if (open != null) stack.add(Route.Kauth(r.blob, null)) else waitingBlob = r.blob
                Recognised.AegisEncrypted -> Notice.say(context.getString(R.string.import_aegis_encrypted))
                Recognised.Nothing -> Notice.say(context.getString(R.string.import_nothing))
            }
            Incoming.What.Nothing -> Unit
        }
    }

    LaunchedEffect(open != null) {
        if (open != null) {
            waiting?.let { stack.add(Route.Review(it)); waiting = null }
            waitingBlob?.let { stack.add(Route.Kauth(it, null)); waitingBlob = null }
        }
    }

    val actions = remember { Actions(context, scope) }
    val onAbout = { about = true }
    val vault = open

    when {
        generating && vault == null -> GeneratorScreen(prefs = prefs, onBack = { generating = false }, onUse = null)
        vault == null -> UnlockScreen(
            prefs = prefs,
            onLoggedIn = {},
            onAbout = onAbout,
            onGenerate = { generating = true },
        )
        else -> {
            val route = stack.last()
            BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }
            val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
            when (route) {
                Route.Home -> HomeScreen(
                    open = vault,
                    prefs = prefs,
                    onEntry = { stack.add(Route.Entry(it)) },
                    onNewEntry = { stack.add(Route.Edit(null, mutableStateOf(Draft("", "", "", "", "", "")))) },
                    onNewCode = { stack.add(Route.AddCode(null)) },
                    onSettings = { stack.add(Route.Settings) },
                )
                is Route.Entry -> {
                    val item = vault.vault.items.firstOrNull { it.uuid == route.uuid }
                    if (item == null) {
                        LaunchedEffect(route) { back() }
                    } else {
                        EntryScreen(
                            item = item,
                            password = { vault.vault.password(item.uuid) },
                            onBack = back,
                            onEdit = {
                                val draft = Draft(
                                    item.title,
                                    item.username,
                                    vault.vault.password(item.uuid),
                                    item.url,
                                    item.notes,
                                    item.otp?.let(OtpField::link).orEmpty(),
                                )
                                stack.add(Route.Edit(item.uuid, mutableStateOf(draft)))
                            },
                            onNextCode = { spec -> actions.save { v -> v.setOtp(item.uuid, OtpField.link(OtpField.next(spec))) } },
                            onDelete = {
                                actions.save(context.getString(R.string.deleted)) { v -> v.delete(item.uuid) }
                                back()
                            },
                        )
                    }
                }
                is Route.Edit -> EditScreen(
                    route = route,
                    onClose = back,
                    onSave = { draft ->
                        if (route.uuid == null) {
                            actions.save(context.getString(R.string.saved)) { v -> v.add(draft) }
                        } else {
                            actions.save(context.getString(R.string.saved)) { v -> v.update(route.uuid, draft) }
                        }
                        back()
                    },
                    onAddCode = { stack.add(Route.AddCode(route)) },
                    onGenerate = { stack.add(Route.Generator(route)) },
                )
                is Route.Generator -> GeneratorScreen(
                    prefs = prefs,
                    onBack = back,
                    onUse = route.into?.let { into ->
                        { value: String ->
                            into.draft.value = into.draft.value.copy(password = value)
                            back()
                        }
                    },
                )
                is Route.AddCode -> AddCodeScreen(
                    attaching = route.into != null,
                    defaultIssuer = route.into?.draft?.value?.title.orEmpty(),
                    defaultAccount = route.into?.draft?.value?.username.orEmpty(),
                    onBack = back,
                    onFound = { recognised ->
                        when (recognised) {
                            is Recognised.Codes -> {
                                val into = route.into
                                if (into != null) {
                                    val first = recognised.found.codes.firstOrNull()
                                    if (first == null) {
                                        Notice.say(context.getString(R.string.import_nothing))
                                    } else {
                                        into.draft.value = into.draft.value.copy(otp = OtpField.link(first))
                                        if (recognised.found.codes.size > 1) {
                                            Notice.say(context.getString(R.string.add_code_first_of, recognised.found.codes.size.toString()))
                                        }
                                        if (recognised.found.fromGoogle) Notice.say(context.getString(R.string.import_google_short))
                                        back()
                                    }
                                } else {
                                    stack.removeAt(stack.lastIndex)
                                    stack.add(Route.Review(recognised.found))
                                }
                            }
                            is Recognised.KauthBackup -> {
                                stack.removeAt(stack.lastIndex)
                                stack.add(Route.Kauth(recognised.blob, route.into))
                            }
                            Recognised.AegisEncrypted -> Notice.say(context.getString(R.string.import_aegis_encrypted))
                            Recognised.Nothing -> Notice.say(context.getString(R.string.import_nothing))
                        }
                    },
                )
                is Route.Kauth -> KauthScreen(
                    blob = route.blob,
                    onBack = back,
                    onOpened = { found ->
                        stack.removeAt(stack.lastIndex)
                        stack.add(Route.Review(found))
                    },
                )
                is Route.Review -> ReviewScreen(
                    found = route.found,
                    existing = vault.vault.items.mapNotNull { it.otp },
                    onBack = back,
                    onAdd = { chosen ->
                        actions.importCodes(chosen) {
                            prefs.showCodes = true
                            stack.clear()
                            stack.add(Route.Home)
                        }
                    },
                )
                Route.Settings -> SettingsScreen(
                    open = vault,
                    prefs = prefs,
                    onBack = back,
                    onBringIn = { stack.add(Route.AddCode(null)) },
                    onGenerate = { stack.add(Route.Generator(null)) },
                    onSignOut = {
                        Session.lock()
                        Fingerprint.forget(context)
                        prefs.server = null
                        prefs.email = null
                        stack.clear()
                        stack.add(Route.Home)
                    },
                    onSync = { actions.sync() },
                    onAbout = onAbout,
                )
            }
        }
    }
    if (about) AboutDialog(onDismiss = { about = false })
}

/** The work behind the screens that talks to the server: off the main thread, said out loud when it fails. */
class Actions(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    var busy by mutableStateOf(false)
        private set

    fun save(done: String? = null, change: (Vault) -> Vault) {
        Notice.say(context.getString(R.string.saving))
        scope.launch {
            val r = withContext(Dispatchers.IO) { Session.save(change) }
            when (r) {
                Session.Saved.Done -> Notice.text = done
                is Session.Saved.Failed -> Notice.say(context.getString(R.string.not_saved_failed, r.reason))
            }
        }
    }

    /** Bring the vault down from the server again, keeping the account open. */
    fun sync() {
        Notice.say(context.getString(R.string.syncing))
        scope.launch {
            when (val r = withContext(Dispatchers.IO) { Session.sync() }) {
                Session.Opened.Done -> Notice.say(context.getString(R.string.synced))
                is Session.Opened.Unreachable -> Notice.say(context.getString(R.string.sync_failed, r.reason))
                is Session.Opened.Failed -> Notice.say(context.getString(R.string.sync_failed, r.reason))
                Session.Opened.TwoFactor -> Notice.say(context.getString(R.string.login_twofactor))
                Session.Opened.NewDevice -> Notice.say(context.getString(R.string.login_new_device))
                Session.Opened.InvalidCode -> Notice.say(context.getString(R.string.login_code_wrong))
                Session.Opened.WrongPassword -> Notice.say(context.getString(R.string.reload_failed))
            }
        }
    }

    /** Every chosen code becomes one new login, one after another. */
    fun importCodes(codes: List<OtpSpec>, then: () -> Unit) {
        Notice.say(context.getString(R.string.saving))
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                Session.save { vault ->
                    codes.fold(vault) { v, spec ->
                        v.add(Draft(Import.title(spec), spec.account.name, "", "", "", OtpField.link(spec)))
                    }
                }
            }
            when (r) {
                Session.Saved.Done -> {
                    Notice.say(context.resources.getQuantityString(R.plurals.import_added, codes.size, codes.size.toString()))
                    then()
                }
                is Session.Saved.Failed -> Notice.say(context.getString(R.string.not_saved_failed, r.reason))
            }
        }
    }
}

/** Reading a QR code from a picture, off the main thread. */
suspend fun readPicture(context: Context, uri: Uri): Recognised = withContext(Dispatchers.IO) {
    val texts = runCatching { Qr.read(context, uri) }.getOrDefault(emptyList())
    if (texts.isEmpty()) Recognised.Nothing else Import.recognise(texts.joinToString("\n"))
}
