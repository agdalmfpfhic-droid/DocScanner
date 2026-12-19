@file:OptIn(ExperimentalMaterial3Api::class)

package com.securedoc.scanner.ui.screens

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.core.os.LocaleListCompat
import com.securedoc.scanner.R
import com.securedoc.scanner.data.model.AppLanguage
import com.securedoc.scanner.ui.asString
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.securedoc.scanner.data.model.ExportFormat
import com.securedoc.scanner.data.model.ImageQuality
import com.securedoc.scanner.data.model.ThemeMode
import com.securedoc.scanner.security.BiometricHelper
import com.securedoc.scanner.security.PinManager
import com.securedoc.scanner.ui.SettingsViewModel
import com.securedoc.scanner.ui.appViewModel


@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val vm = appViewModel { SettingsViewModel(it.settings, it.pinManager, it.lockController, it.repository, it.backupManager) }
    val lockEnabled by vm.settings.lockEnabled.collectAsStateWithLifecycle()
    val biometric by vm.settings.biometricEnabled.collectAsStateWithLifecycle()
    val theme by vm.settings.theme.collectAsStateWithLifecycle()
    val format by vm.settings.exportFormat.collectAsStateWithLifecycle()
    val quality by vm.settings.quality.collectAsStateWithLifecycle()
    val hasPin by vm.hasPin.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val working by vm.working.collectAsStateWithLifecycle()
    val lock = com.securedoc.scanner.ui.LocalAppContainer.current.lockController
    // Sauvegarde : mot de passe d'abord, puis choix du fichier. Restauration : fichier, puis mot de passe.
    var backupPassword by remember { mutableStateOf<CharArray?>(null) }
    var askBackupPassword by remember { mutableStateOf(false) }
    var restoreUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val createBackupFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = backupPassword
        backupPassword = null
        if (uri != null && pw != null) vm.backup(uri, pw) else pw?.fill(' ')
    }
    val openBackupFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        restoreUri = uri
    }
    val biometricAvailable = remember { BiometricHelper.isAvailable(context) }

    var showPinDialog by remember { mutableStateOf(false) }
    var showWipeDialog by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it.resolve(context)); vm.consumeMessage() }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_settings)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        ) {
            Section(stringResource(R.string.settings_security))
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_lock_app)) },
                supportingContent = { Text(stringResource(R.string.settings_lock_app_help)) },
                trailingContent = {
                    Switch(
                        checked = lockEnabled && hasPin,
                        onCheckedChange = { on -> if (on) showPinDialog = true else vm.disableLock() },
                    )
                },
            )
            ListItem(
                headlineContent = { Text(stringResource(if (hasPin) R.string.settings_change_pin else R.string.settings_set_pin)) },
                supportingContent = { Text(stringResource(R.string.settings_pin_help)) },
                modifier = Modifier.clickable { showPinDialog = true },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_biometric)) },
                supportingContent = {
                    Text(
                        stringResource(if (biometricAvailable) R.string.settings_biometric_help else R.string.settings_biometric_none)
                    )
                },
                trailingContent = {
                    Switch(checked = biometric && biometricAvailable, enabled = biometricAvailable, onCheckedChange = vm::setBiometric)
                },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_screenshots)) },
                supportingContent = { Text(stringResource(R.string.settings_screenshots_help)) },
            )
            if (lockEnabled && hasPin) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_lock_now)) },
                    modifier = Modifier.clickable { vm.lockNow() },
                )
            }
            if (hasPin) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_remove_pin)) },
                    supportingContent = { Text(stringResource(R.string.settings_remove_pin_help)) },
                    modifier = Modifier.clickable { vm.removePin() },
                )
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_wipe), color = MaterialTheme.colorScheme.error) },
                supportingContent = { Text(stringResource(R.string.settings_wipe_help)) },
                modifier = Modifier.clickable { showWipeDialog = true },
            )

            Section(stringResource(R.string.settings_backup))
            if (working != null) {
                ListItem(
                    headlineContent = { Text(working?.asString() ?: "") },
                    leadingContent = { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) },
                )
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_backup_create)) },
                supportingContent = { Text(stringResource(R.string.settings_backup_create_help)) },
                modifier = Modifier.clickable(enabled = working == null) { askBackupPassword = true },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_backup_restore)) },
                supportingContent = { Text(stringResource(R.string.settings_backup_restore_help)) },
                modifier = Modifier.clickable(enabled = working == null) {
                    lock.expectExternal()
                    openBackupFile.launch(arrayOf("*/*"))
                },
            )

            Section(stringResource(R.string.settings_documents))
            Labeled(stringResource(R.string.settings_default_format)) {
                Segmented(ExportFormat.entries, format, { it.label }, vm::setFormat)
            }
            Labeled(stringResource(R.string.settings_quality)) {
                Segmented(ImageQuality.entries, quality, { stringResource(it.labelRes) }, vm::setQuality)
            }

            Section(stringResource(R.string.settings_appearance))
            Labeled(stringResource(R.string.settings_theme)) {
                Segmented(ThemeMode.entries, theme, { stringResource(it.labelRes) }, vm::setTheme)
            }
            Section(stringResource(R.string.settings_language))
            LanguagePicker()

            Section(stringResource(R.string.settings_privacy))
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_privacy_policy)) },
                supportingContent = { Text(stringResource(R.string.settings_privacy_policy_help)) },
                modifier = Modifier.clickable { showPrivacy = true },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.app_name) + " 1.0.0") },
                supportingContent = { Text(stringResource(R.string.settings_about_help)) },
            )
        }
    }

    if (showPinDialog) {
        SetPinDialog(onDismiss = { showPinDialog = false }) { pin ->
            vm.setPin(pin)
            showPinDialog = false
        }
    }
    if (showWipeDialog) {
        ConfirmDialog(
            title = stringResource(R.string.settings_wipe_title),
            body = stringResource(R.string.settings_wipe_body),
            confirm = stringResource(R.string.settings_wipe_confirm),
            onDismiss = { showWipeDialog = false },
            onConfirm = { vm.wipeAll(); showWipeDialog = false },
        )
    }
    if (askBackupPassword) {
        BackupPasswordDialog(
            creating = true,
            onDismiss = { askBackupPassword = false },
            onConfirm = { pw ->
                askBackupPassword = false
                backupPassword = pw
                lock.expectExternal()
                val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
                createBackupFile.launch("SecureDoc-backup-$date.${com.securedoc.scanner.data.BackupManager.EXTENSION}")
            },
        )
    }
    restoreUri?.let { uri ->
        BackupPasswordDialog(
            creating = false,
            onDismiss = { restoreUri = null },
            onConfirm = { pw -> restoreUri = null; vm.restore(uri, pw) },
        )
    }
    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            title = { Text(stringResource(R.string.settings_privacy)) },
            text = { Text(stringResource(R.string.privacy_policy), modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text(stringResource(R.string.action_close)) } },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun Labeled(label: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        content()
    }
}

@Composable
private fun <T> Segmented(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, o ->
            SegmentedButton(
                selected = o == selected,
                onClick = { onSelect(o) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
            ) { Text(label(o)) }
        }
    }
}

@Composable
private fun SetPinDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val valid = PinManager.isValid(pin)
    val matches = pin == confirm
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pin_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pin = it },
                    label = { Text(stringResource(R.string.pin_new)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirm = it },
                    label = { Text(stringResource(R.string.pin_confirm)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    isError = confirm.isNotEmpty() && !matches,
                    supportingText = { if (confirm.isNotEmpty() && !matches) Text(stringResource(R.string.pin_mismatch)) },
                )
                Card {
                    Text(
                        stringResource(R.string.pin_warning),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(pin) }, enabled = valid && matches) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun BackupPasswordDialog(creating: Boolean, onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val min = com.securedoc.scanner.data.BackupManager.MIN_PASSWORD
    val longEnough = password.length >= min
    val matches = !creating || password == confirm
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (creating) R.string.backup_password_title else R.string.restore_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(if (creating) stringResource(R.string.backup_password_min, min) else stringResource(R.string.password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                )
                if (creating) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text(stringResource(R.string.backup_password_confirm)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                        isError = confirm.isNotEmpty() && !matches,
                        supportingText = { if (confirm.isNotEmpty() && !matches) Text(stringResource(R.string.backup_password_mismatch)) },
                    )
                    Card {
                        Text(
                            stringResource(R.string.backup_password_warning),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(password.toCharArray()) },
                enabled = (if (creating) longEnough else password.isNotEmpty()) && matches,
            ) { Text(stringResource(if (creating) R.string.backup_choose_location else R.string.backup_restore_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Choix de la langue de l'interface (Android 13+ : aussi dans les réglages système de l'appli). */
@Composable
private fun LanguagePicker() {
    val current = remember { AppCompatDelegate.getApplicationLocales().toLanguageTags() }
    val selected = AppLanguage.entries.firstOrNull {
        it.tag.isNotEmpty() && current.startsWith(it.tag.substringBefore('-'))
    } ?: AppLanguage.SYSTEM
    Column(Modifier.selectableGroup()) {
        AppLanguage.entries.forEach { lang ->
            ListItem(
                headlineContent = { Text(stringResource(lang.labelRes)) },
                leadingContent = { RadioButton(selected = lang == selected, onClick = null) },
                modifier = Modifier.selectable(
                    selected = lang == selected,
                    role = Role.RadioButton,
                    onClick = {
                        if (lang != selected) {
                            AppCompatDelegate.setApplicationLocales(
                                if (lang == AppLanguage.SYSTEM) LocaleListCompat.getEmptyLocaleList()
                                else LocaleListCompat.forLanguageTags(lang.tag)
                            )
                        }
                    },
                ),
            )
        }
    }
}
