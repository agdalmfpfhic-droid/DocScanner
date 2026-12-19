@file:OptIn(ExperimentalMaterial3Api::class)

package com.securedoc.scanner.ui.screens

import androidx.compose.ui.res.stringResource
import com.securedoc.scanner.R
import com.securedoc.scanner.ui.UiText
import com.securedoc.scanner.ui.asString
import com.securedoc.scanner.ui.toUiText
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.securedoc.scanner.scan.QrImageReader
import com.securedoc.scanner.scan.QrKind
import com.securedoc.scanner.scan.QrResult
import com.securedoc.scanner.scan.rememberQrCameraScanner
import com.securedoc.scanner.ui.LocalAppContainer
import com.securedoc.scanner.ui.appViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Codes lus pendant la session. Rien n'est enregistré sur le disque. */
class QrViewModel : ViewModel() {
    private val _results = MutableStateFlow<List<QrResult>>(emptyList())
    val results: StateFlow<List<QrResult>> = _results.asStateFlow()

    private val _reading = MutableStateFlow(false)
    val reading: StateFlow<Boolean> = _reading.asStateFlow()

    private val _message = MutableStateFlow<UiText?>(null)
    val message: StateFlow<UiText?> = _message.asStateFlow()

    fun add(result: QrResult) = _results.update { listOf(result) + it.filter { r -> r.raw != result.raw } }
    fun show(message: UiText) { _message.value = message }
    fun consumeMessage() { _message.value = null }

    fun readPhoto(context: Context, uri: Uri) {
        if (_reading.value) return
        _reading.value = true
        viewModelScope.launch {
            runCatching { QrImageReader.read(context.applicationContext, uri) }
                .onSuccess { found ->
                    if (found.isEmpty()) {
                        _message.value = UiText.of(R.string.qr_none_found)
                    } else {
                        found.reversed().forEach(::add)
                        if (found.size > 1) _message.value = UiText.of(R.string.qr_many_found, found.size)
                    }
                }
                .onFailure { _message.value = it.toUiText() }
            _reading.value = false
        }
    }
}

@Composable
fun QrScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lock = LocalAppContainer.current.lockController
    val vm = appViewModel { QrViewModel() }
    val results by vm.results.collectAsStateWithLifecycle()
    val reading by vm.reading.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var linkToOpen by remember { mutableStateOf<String?>(null) }

    val scanWithCamera = rememberQrCameraScanner(onResult = vm::add, onError = vm::show)
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.readPhoto(context, it) }
    }

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it.resolve(context)); vm.consumeMessage() }
    }

    fun copy(label: String, text: String, sensitive: Boolean = false) {
        val clip = ClipData.newPlainText(label, text)
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        scope.launch { snackbar.showSnackbar(context.getString(R.string.copied_label, label)) }
    }

    fun launchExternal(intent: Intent) {
        lock.expectExternal()
        runCatching { context.startActivity(intent) }
            .onFailure { scope.launch { snackbar.showSnackbar(context.getString(R.string.qr_no_app)) } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.qr_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = scanWithCamera, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Icon(Icons.Filled.QrCodeScanner, null)
                        Spacer(Modifier.size(10.dp))
                        Text(stringResource(R.string.qr_scan_camera), style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(
                        onClick = {
                            lock.expectExternal()
                            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        enabled = !reading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (reading) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.qr_reading_photo))
                        } else {
                            Icon(Icons.Filled.Image, null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.qr_from_photo))
                        }
                    }
                    Text(
                        stringResource(R.string.qr_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (results.isNotEmpty()) {
                item { Text(stringResource(R.string.qr_results), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
            }
            items(results, key = { it.raw + it.time }) { r ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(r.kind.labelRes) + " · " + r.format.asString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (r.kind == QrKind.WIFI) {
                            Text(stringResource(R.string.qr_wifi_network, r.wifiSsid ?: "?"), style = MaterialTheme.typography.bodyLarge)
                            r.wifiPassword?.takeIf { it.isNotEmpty() }?.let {
                                SelectionContainer {
                                    Text(stringResource(R.string.qr_wifi_password, it), fontFamily = FontFamily.Monospace)
                                }
                            }
                        } else {
                            SelectionContainer {
                                Text(r.url ?: r.raw, style = MaterialTheme.typography.bodyLarge, maxLines = 12)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { copy(context.getString(R.string.qr_kind_text), r.raw) }) {
                                Icon(Icons.Filled.ContentCopy, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp)); Text(stringResource(R.string.action_copy))
                            }
                            when {
                                r.kind == QrKind.WIFI && !r.wifiPassword.isNullOrEmpty() ->
                                    TextButton(onClick = { copy(context.getString(R.string.password), r.wifiPassword, sensitive = true) }) {
                                        Text(stringResource(R.string.qr_copy_password))
                                    }
                                r.kind == QrKind.URL || r.url != null ->
                                    TextButton(onClick = { linkToOpen = r.url ?: r.raw }) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp)); Text(stringResource(R.string.action_open))
                                    }
                                r.kind == QrKind.PHONE ->
                                    TextButton(onClick = {
                                        launchExternal(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + r.raw.removePrefix("tel:").removePrefix("TEL:"))))
                                    }) {
                                        Icon(Icons.Filled.Call, null, Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp)); Text(stringResource(R.string.action_call))
                                    }
                            }
                        }
                    }
                }
            }
        }
    }

    // Un QR code peut mener vers un faux site : on montre l'adresse complète avant d'ouvrir.
    linkToOpen?.let { link ->
        AlertDialog(
            onDismissRequest = { linkToOpen = null },
            title = { Text(stringResource(R.string.qr_open_link_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer { Text(link, fontFamily = FontFamily.Monospace) }
                    Text(
                        stringResource(R.string.qr_open_link_warning),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val uri = Uri.parse(if (link.contains("://")) link else "https://$link")
                    linkToOpen = null
                    launchExternal(Intent(Intent.ACTION_VIEW, uri))
                }) { Text(stringResource(R.string.qr_open_in_browser)) }
            },
            dismissButton = { TextButton(onClick = { linkToOpen = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
