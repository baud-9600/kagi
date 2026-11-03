package com.wanderwildwood.aikotoba.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import android.view.autofill.AutofillManager
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.mudita.mmd.components.switcher.SwitchMMD
import com.wanderwildwood.aikotoba.Locker
import com.wanderwildwood.aikotoba.Prefs
import com.wanderwildwood.aikotoba.R
import com.wanderwildwood.aikotoba.vault.Fingerprint
import com.wanderwildwood.aikotoba.vault.Session

@Composable
fun SettingsScreen(
    open: Session.Open,
    prefs: Prefs,
    onBack: () -> Unit,
    onBringIn: () -> Unit,
    onGenerate: () -> Unit,
    onSignOut: () -> Unit,
    onSync: () -> Unit,
    onAbout: () -> Unit,
) {
    val context = LocalContext.current
    var lockMinutes by remember { mutableIntStateOf(prefs.lockMinutes) }
    var rememberApp by remember { mutableStateOf(prefs.rememberForApp) }
    var vibrate by remember { mutableStateOf(prefs.vibrateOnChange) }
    var fillOn by remember { mutableStateOf(false) }
    var fingerprintOn by remember { mutableStateOf(Fingerprint.enrolledFor(context, open.accountKey)) }
    var fingerprints by remember { mutableStateOf<Fingerprint.Available>(Fingerprint.Available.NoHardware) }
    val duraSpeedPresent = remember {
        runCatching { context.packageManager.getApplicationInfo("com.mediatek.duraspeed", 0); true }.getOrDefault(false)
    }
    val lifecycle = LocalLifecycleOwner.current
    // Read again on every return, since the autofill choice and the phone's fingerprints are
    // both set in the system's settings.
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            fillOn = context.getSystemService(AutofillManager::class.java)?.hasEnabledAutofillServices() == true
            fingerprints = Fingerprint.available(context)
        }
    }
    val enrolTitle = stringResource(R.string.fingerprint_enrol_title)
    val enrolSubtitle = stringResource(R.string.fingerprint_enrol_subtitle)

    Frame(
        title = stringResource(R.string.settings_title),
        onBack = onBack,
        actions = { BarButton(Icons.Info, stringResource(R.string.cd_about), onAbout) },
    ) {
        PagedColumn(Modifier.fillMaxSize()) {
            item { SettingsHeading(stringResource(R.string.settings_account)) }
            item {
                SettingsRow(
                    title = open.server,
                    note = open.email,
                    noteLines = 2,
                    onPress = null,
                )
            }
            item {
                SettingsRow(
                    title = stringResource(R.string.settings_sync),
                    note = stringResource(R.string.settings_sync_note),
                    noteLines = 3,
                    onPress = onSync,
                )
            }
            item {
                val can = fingerprints is Fingerprint.Available.Yes
                SettingsRow(
                    title = stringResource(R.string.settings_fingerprint),
                    note = when (val f = fingerprints) {
                        Fingerprint.Available.Yes -> stringResource(R.string.settings_fingerprint_note)
                        Fingerprint.Available.NoHardware -> stringResource(R.string.settings_fingerprint_no_hardware)
                        Fingerprint.Available.NoneEnrolled -> stringResource(R.string.settings_fingerprint_none)
                        is Fingerprint.Available.Other -> stringResource(R.string.settings_fingerprint_other, f.code)
                    },
                    noteLines = 5,
                    trailing = { SwitchMMD(checked = fingerprintOn, onCheckedChange = null) },
                    onPress = {
                        if (fingerprintOn) {
                            Fingerprint.forget(context)
                            fingerprintOn = false
                            Notice.say(context.getString(R.string.fingerprint_off))
                        } else if (can) {
                            enrolFingerprint(context, open.accountKey, enrolTitle, enrolSubtitle) { fingerprintOn = it }
                        }
                    },
                )
            }

            item { SettingsHeading(stringResource(R.string.settings_locking)) }
            item {
                SettingsRow(
                    title = stringResource(R.string.settings_lock_after),
                    note = if (lockMinutes == 0) stringResource(R.string.settings_lock_leaving)
                    else pluralStringResource(R.plurals.settings_lock_minutes, lockMinutes, lockMinutes.toString()),
                    onPress = {
                        val all = Prefs.LOCK_CHOICES
                        lockMinutes = all[(all.indexOf(lockMinutes) + 1) % all.size]
                        prefs.lockMinutes = lockMinutes
                    },
                )
            }
            item { Say(stringResource(R.string.settings_lock_note)) }

            item { SettingsHeading(stringResource(R.string.settings_codes)) }
            item {
                SettingsRow(
                    title = stringResource(R.string.settings_vibrate),
                    note = stringResource(R.string.settings_vibrate_note),
                    noteLines = 3,
                    trailing = { SwitchMMD(checked = vibrate, onCheckedChange = null) },
                    onPress = { vibrate = !vibrate; prefs.vibrateOnChange = vibrate },
                )
            }

            item { SettingsHeading(stringResource(R.string.settings_other_apps)) }
            item {
                SettingsRow(
                    title = stringResource(R.string.settings_fill),
                    note = stringResource(if (fillOn) R.string.settings_fill_on else R.string.settings_fill_off),
                    noteLines = 3,
                    onPress = {
                        Locker.errand()
                        launch(context) {
                            context.startActivity(
                                Intent(AndroidSettings.ACTION_REQUEST_SET_AUTOFILL_SERVICE)
                                    .setData(Uri.parse("package:" + context.packageName)),
                            )
                        }
                    },
                )
            }
            item {
                SettingsRow(
                    title = stringResource(R.string.settings_remember),
                    note = stringResource(R.string.settings_remember_note),
                    noteLines = 3,
                    trailing = { SwitchMMD(checked = rememberApp, onCheckedChange = null) },
                    onPress = { rememberApp = !rememberApp; prefs.rememberForApp = rememberApp },
                )
            }
            // DuraSpeed itself, not the maker's name: a Kompakt on KompaktOS says Mudita and has none.
            if (duraSpeedPresent) {
                item {
                    SettingsRow(
                        title = stringResource(R.string.settings_duraspeed),
                        note = stringResource(R.string.settings_duraspeed_note),
                        noteLines = 4,
                        onPress = {
                            launch(context) {
                                context.startActivity(
                                    Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:com.mediatek.duraspeed")),
                                )
                            }
                        },
                    )
                }
            }
            item { SettingsRow(stringResource(R.string.gen_open), onPress = onGenerate) }
            item { SettingsRow(stringResource(R.string.settings_bring_in), stringResource(R.string.settings_bring_in_note), noteLines = 3, onPress = onBringIn) }

            item { Spacer(Modifier.height(16.dp)) }
            item {
                SettingsRow(stringResource(R.string.settings_sign_out), stringResource(R.string.settings_sign_out_note), noteLines = 3, onPress = onSignOut)
            }
        }
    }
}
