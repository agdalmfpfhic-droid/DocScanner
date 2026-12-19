@file:OptIn(ExperimentalMaterial3Api::class)

package com.securedoc.scanner.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Crop
import androidx.compose.runtime.key
import com.securedoc.scanner.ui.components.CropEditor
import androidx.compose.ui.res.stringResource
import com.securedoc.scanner.R
import com.securedoc.scanner.ui.uiDate
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.securedoc.scanner.data.model.Document
import com.securedoc.scanner.data.model.ExportFormat
import com.securedoc.scanner.data.model.PageFilter
import com.securedoc.scanner.scan.rememberDocumentScanner
import com.securedoc.scanner.ui.EditEvent
import com.securedoc.scanner.ui.EditViewModel
import com.securedoc.scanner.ui.LocalAppContainer
import com.securedoc.scanner.ui.appViewModel
import com.securedoc.scanner.ui.components.PageImage
import com.securedoc.scanner.ui.formatDate

private enum class EditDialog { NONE, RENAME, DETAILS, MERGE, DELETE_DOC, DELETE_PAGE, SHARE, TEXT }

@Composable
fun EditScreen(documentId: Long, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val container = LocalAppContainer.current
    val lock = container.lockController
    val vm = appViewModel(key = "edit-$documentId") { EditViewModel(it.repository, documentId) }
    val document by vm.document.collectAsStateWithLifecycle()
    val pages by vm.pages.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val ocrAvailable by vm.ocrAvailable.collectAsStateWithLifecycle()
    val defaultFormat by container.settings.exportFormat.collectAsStateWithLifecycle()

    var selected by rememberSaveable { mutableIntStateOf(0) }
    if (pages.isNotEmpty() && selected > pages.lastIndex) selected = pages.lastIndex
    val page = pages.getOrNull(selected)

    var dialog by remember { mutableStateOf(EditDialog.NONE) }
    var cropPage by remember { mutableStateOf<com.securedoc.scanner.data.model.Page?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var exportMenuOpen by remember { mutableStateOf(false) }
    var addMenuOpen by remember { mutableStateOf(false) }
    var pendingImageFormat by remember { mutableStateOf(ExportFormat.JPEG) }
    val snackbar = remember { SnackbarHostState() }

    // --- Lanceurs : Storage Access Framework, partage, ajout de pages ---
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let(vm::exportPdf)
    }
    val createCardSheet = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let(vm::exportCardSheet)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { vm.exportImages(it, pendingImageFormat) }
    }
    val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.clearShareCache()
    }
    val scanMore = rememberDocumentScanner(onResult = vm::addPages, onError = {})
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) vm.addPages(uris)
    }

    fun export(format: ExportFormat) {
        val name = document?.name ?: "document"
        lock.expectExternal()
        if (format == ExportFormat.PDF) createPdf.launch("$name.pdf")
        else { pendingImageFormat = format; pickFolder.launch(null) }
    }

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is EditEvent.Message -> snackbar.showSnackbar(event.text.resolve(context))
                is EditEvent.Closed -> onBack()
                is EditEvent.Share -> {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    lock.expectExternal()
                    shareLauncher.launch(Intent.createChooser(send, context.getString(R.string.edit_share_chooser)))
                }
            }
        }
    }

    val doc = document

    // Recadrage d'une page déjà enregistrée
    val toCrop = cropPage
    if (toCrop != null && doc != null) {
        key(toCrop.id) {
            CropEditor(
                profile = doc.profile,
                load = { vm.loadPageForCrop(toCrop) },
                onConfirm = { vm.applyCrop(toCrop, it); cropPage = null },
                onCancel = { cropPage = null },
            )
        }
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        doc?.name ?: "",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { dialog = EditDialog.RENAME },
                    )
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) } },
                actions = {
                    IconButton(onClick = { dialog = EditDialog.TEXT }, enabled = pages.isNotEmpty()) {
                        Icon(Icons.Filled.TextFields, stringResource(R.string.edit_text_recognized))
                    }
                    IconButton(onClick = { dialog = EditDialog.SHARE }, enabled = pages.isNotEmpty()) {
                        Icon(Icons.Filled.Share, stringResource(R.string.action_share))
                    }
                    Box {
                        IconButton(onClick = { exportMenuOpen = true }, enabled = pages.isNotEmpty()) {
                            Icon(Icons.Filled.FileDownload, stringResource(R.string.action_export))
                        }
                        DropdownMenu(expanded = exportMenuOpen, onDismissRequest = { exportMenuOpen = false }) {
                            val ordered = listOf(defaultFormat) + ExportFormat.entries.filter { it != defaultFormat }
                            ordered.forEach { f ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(if (f == defaultFormat) R.string.edit_export_as_default else R.string.edit_export_as, f.label)) },
                                    onClick = { exportMenuOpen = false; export(f) },
                                )
                            }
                            if (pages.size >= 2) {
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(stringResource(R.string.edit_card_sheet))
                                            Text(
                                                stringResource(R.string.edit_card_sheet_help),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    onClick = {
                                        exportMenuOpen = false
                                        lock.expectExternal()
                                        createCardSheet.launch(context.getString(R.string.edit_card_sheet_file, document?.name ?: "document"))
                                    },
                                )
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.action_more)) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.action_rename)) }, onClick = { menuOpen = false; dialog = EditDialog.RENAME })
                            DropdownMenuItem(text = { Text(stringResource(R.string.edit_folder_vault)) }, onClick = { menuOpen = false; dialog = EditDialog.DETAILS })
                            DropdownMenuItem(text = { Text(stringResource(R.string.edit_merge_with_other)) }, onClick = { menuOpen = false; dialog = EditDialog.MERGE })
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_delete_forever), color = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; dialog = EditDialog.DELETE_DOC },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            // Grand aperçu de la page sélectionnée
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (page != null) PageImage(page, maxSide = 1600, modifier = Modifier.fillMaxSize().padding(8.dp))
                else Text(stringResource(R.string.edit_no_pages), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (page != null) {
                // Outils de la page : défilent horizontalement sur les petits écrans
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .horizontalScroll(androidx.compose.foundation.rememberScrollState())
                        .widthIn(min = maxWidth)
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { cropPage = page }) { Icon(Icons.Filled.Crop, stringResource(R.string.crop_title)) }
                    IconButton(onClick = { vm.rotate(page, -90) }) { Icon(Icons.AutoMirrored.Filled.RotateLeft, stringResource(R.string.edit_rotate_left)) }
                    IconButton(onClick = { vm.rotate(page, 90) }) { Icon(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.edit_rotate_right)) }
                    IconButton(
                        onClick = { vm.move(selected, selected - 1); selected -= 1 },
                        enabled = selected > 0,
                    ) { Icon(Icons.Filled.ChevronLeft, stringResource(R.string.edit_move_before)) }
                    Text("${selected + 1} / ${pages.size}", style = MaterialTheme.typography.labelLarge)
                    IconButton(
                        onClick = { vm.move(selected, selected + 1); selected += 1 },
                        enabled = selected < pages.lastIndex,
                    ) { Icon(Icons.Filled.ChevronRight, stringResource(R.string.edit_move_after)) }
                    IconButton(onClick = { dialog = EditDialog.DELETE_PAGE }) {
                        Icon(Icons.Filled.DeleteForever, stringResource(R.string.edit_delete_page), tint = MaterialTheme.colorScheme.error)
                    }
                }
                }

                // Filtres
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(PageFilter.entries) { f ->
                        FilterChip(selected = page.filter == f, onClick = { vm.setFilter(page, f) }, label = { Text(stringResource(f.labelRes)) })
                    }
                    item {
                        TextButton(onClick = { vm.applyFilterToAll(page.filter) }) { Text(stringResource(R.string.edit_apply_all)) }
                    }
                }
            }

            // Bande des pages
            Surface(tonalElevation = 2.dp) {
                LazyRow(
                    modifier = Modifier.navigationBarsPadding(),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(pages, key = { _, p -> p.id }) { index, p ->
                        val isSelected = index == selected
                        Box(
                            Modifier
                                .size(width = 60.dp, height = 80.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .border(
                                    BorderStroke(
                                        if (isSelected) 2.dp else 1.dp,
                                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                    RoundedCornerShape(6.dp),
                                )
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { selected = index },
                        ) {
                            PageImage(p, maxSide = 240, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(topStart = 4.dp))
                                    .padding(horizontal = 4.dp),
                            )
                        }
                    }
                    item {
                        Box {
                            Box(
                                Modifier
                                    .size(width = 60.dp, height = 80.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                                    .clickable { addMenuOpen = true },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Add, stringResource(R.string.edit_add_pages)) }
                            DropdownMenu(expanded = addMenuOpen, onDismissRequest = { addMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.edit_scan_pages)) },
                                    onClick = { addMenuOpen = false; doc?.let { scanMore(it.profile) } },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.edit_from_gallery)) },
                                    onClick = {
                                        addMenuOpen = false
                                        lock.expectExternal()
                                        pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // --- Dialogues ---
    when (dialog) {
        EditDialog.RENAME -> RenameDialog(doc?.name.orEmpty(), onDismiss = { dialog = EditDialog.NONE }) {
            vm.rename(it); dialog = EditDialog.NONE
        }
        EditDialog.DETAILS -> if (doc != null) AlertDialog(
            onDismissRequest = { dialog = EditDialog.NONE },
            confirmButton = { TextButton(onClick = { dialog = EditDialog.NONE }) { Text(stringResource(R.string.action_close)) } },
            title = { Text(stringResource(R.string.edit_folder_vault)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CategoryDropdown(categories, doc.categoryId, null, vm::setCategory)
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.edit_store_in_vault)) },
                        supportingContent = { Text(stringResource(R.string.edit_store_in_vault_help)) },
                        trailingContent = { Switch(checked = doc.inVault, onCheckedChange = vm::setVault) },
                    )
                    Text(
                        stringResource(R.string.edit_type_created, stringResource(doc.profile.labelRes), uiDate(doc.createdAt)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
        )
        EditDialog.MERGE -> MergeDialog(
            load = vm::mergeCandidates,
            onDismiss = { dialog = EditDialog.NONE },
            onPick = { vm.merge(it.id); dialog = EditDialog.NONE },
        )
        EditDialog.DELETE_DOC -> ConfirmDialog(
            title = stringResource(R.string.edit_delete_doc_title),
            body = stringResource(R.string.edit_delete_doc_body),
            confirm = stringResource(R.string.action_delete),
            onDismiss = { dialog = EditDialog.NONE },
            onConfirm = { vm.deleteDocument(); dialog = EditDialog.NONE },
        )
        EditDialog.DELETE_PAGE -> ConfirmDialog(
            title = stringResource(R.string.edit_delete_page_title, selected + 1),
            body = stringResource(R.string.edit_delete_page_body),
            confirm = stringResource(R.string.action_delete),
            onDismiss = { dialog = EditDialog.NONE },
            onConfirm = { page?.let(vm::deletePage); dialog = EditDialog.NONE },
        )
        EditDialog.SHARE -> ConfirmDialog(
            title = stringResource(R.string.edit_share_title),
            body = stringResource(R.string.edit_share_body),
            confirm = stringResource(R.string.action_continue),
            onDismiss = { dialog = EditDialog.NONE },
            onConfirm = { vm.share(); dialog = EditDialog.NONE },
        )
        EditDialog.TEXT -> TextDialog(
            pageNumber = selected + 1,
            text = page?.ocrText,
            ocrAvailable = ocrAvailable,
            loadAll = { vm.documentText { n -> context.getString(R.string.text_page_header, n) } },
            onRetry = { page?.let(vm::recognizeAgain); if (!ocrAvailable) vm.recognize() },
            onDismiss = { dialog = EditDialog.NONE },
        )
        EditDialog.NONE -> Unit
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_rename)) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun MergeDialog(load: suspend () -> List<Document>, onDismiss: () -> Unit, onPick: (Document) -> Unit) {
    val candidates by produceState<List<Document>?>(null) { value = load() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_merge_title)) },
        text = {
            val list = candidates
            when {
                list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                list.isEmpty() -> Text(stringResource(R.string.edit_merge_none))
                else -> LazyColumn {
                    items(list, key = { it.id }) { d ->
                        ListItem(
                            headlineContent = { Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(stringResource(R.string.edit_merge_item_help, stringResource(d.profile.labelRes))) },
                            modifier = Modifier.clickable { onPick(d) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun TextDialog(
    pageNumber: Int,
    text: String?,
    ocrAvailable: Boolean,
    loadAll: () -> String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var copied by remember { mutableStateOf<String?>(null) }

    fun copy(label: String, value: String) {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, value))
        copied = context.getString(R.string.copied_label, label)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.text_dialog_title, pageNumber)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    text == null && !ocrAvailable -> Text(stringResource(R.string.text_module_preparing))
                    text == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.text_reading))
                    }
                    text.isBlank() -> Text(stringResource(R.string.text_none_on_page))
                    else -> androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            text,
                            modifier = Modifier
                                .heightIn(max = 380.dp)
                                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                        )
                    }
                }
                copied?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) }
                Text(
                    stringResource(R.string.text_latin_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Row {
                if (!text.isNullOrBlank()) TextButton(onClick = { copy(context.getString(R.string.text_label_page), text) }) { Text(stringResource(R.string.action_copy)) }
                TextButton(onClick = {
                    val all = loadAll()
                    if (all.isBlank()) copied = context.getString(R.string.text_nothing_to_copy)
                    else copy(context.getString(R.string.text_label_document), all)
                }) { Text(stringResource(R.string.action_copy_all)) }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.text_read_again)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
            }
        },
    )
}
