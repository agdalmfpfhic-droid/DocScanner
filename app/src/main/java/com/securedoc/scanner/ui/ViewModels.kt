package com.securedoc.scanner.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.securedoc.scanner.R
import com.securedoc.scanner.data.DocumentRepository
import com.securedoc.scanner.data.SettingsRepository
import com.securedoc.scanner.data.model.Category
import com.securedoc.scanner.data.model.Document
import com.securedoc.scanner.data.model.DocumentSummary
import com.securedoc.scanner.data.model.ExportFormat
import com.securedoc.scanner.data.model.ImageQuality
import com.securedoc.scanner.data.model.Page
import com.securedoc.scanner.data.model.PageFilter
import com.securedoc.scanner.data.model.ScanProfile
import com.securedoc.scanner.data.model.ThemeMode
import com.securedoc.scanner.security.LockController
import com.securedoc.scanner.security.PinManager
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar

private fun <T> Flow<T>.stateIn(vm: ViewModel, initial: T): StateFlow<T> =
    stateIn(vm.viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

// ---------------- Accueil ----------------

class HomeViewModel(repo: DocumentRepository) : ViewModel() {
    val recent: StateFlow<List<DocumentSummary>> = repo.summaries(vault = false).map { it.take(8) }.stateIn(this, emptyList())
}

// ---------------- Scan ----------------

data class ScanUiState(
    val profile: ScanProfile = ScanProfile.A4,
    val name: String = "",
    val categoryId: Long? = null,
    val pending: List<Uri> = emptyList(),
    val saving: Boolean = false,
    val error: UiText? = null,
    /** Photos à recadrer (la première est affichée dans l'éditeur). */
    val cropQueue: List<Uri> = emptyList(),
    /** Nombre total de photos de la série en cours de recadrage, pour « 2 sur 5 ». */
    val cropTotal: Int = 0,
)

class ScanViewModel(private val repo: DocumentRepository) : ViewModel() {
    private val _state = MutableStateFlow(ScanUiState())
    val state: StateFlow<ScanUiState> = _state.asStateFlow()
    val categories: StateFlow<List<Category>> = repo.categories.stateIn(this, emptyList())

    fun selectProfile(profile: ScanProfile) = _state.update { it.copy(profile = profile, categoryId = null) }
    fun setName(name: String) = _state.update { it.copy(name = name) }
    fun setCategory(id: Long?) = _state.update { it.copy(categoryId = id) }
    fun addPending(uris: List<Uri>) = _state.update { it.copy(pending = it.pending + uris, error = null) }
    fun removePending(uri: Uri) {
        _state.update { it.copy(pending = it.pending - uri) }
        repo.discardTemporary(listOf(uri))
    }
    fun showError(message: UiText) = _state.update { it.copy(error = message) }

    /** Photos de la galerie : ajoutées, puis proposées une à une au recadrage. */
    fun addFromGallery(uris: List<Uri>) = _state.update {
        it.copy(pending = it.pending + uris, error = null, cropQueue = uris, cropTotal = uris.size)
    }

    fun cropOne(uri: Uri) = _state.update { it.copy(cropQueue = listOf(uri), cropTotal = 1) }

    /** Garde la photo telle quelle et passe à la suivante. */
    fun skipCrop() = _state.update { it.copy(cropQueue = it.cropQueue.drop(1)) }

    fun cancelCrop() = _state.update { it.copy(cropQueue = emptyList()) }

    fun applyCrop(original: Uri, cropped: android.graphics.Bitmap) {
        viewModelScope.launch {
            runCatching { repo.saveCroppedTemp(cropped) }
                .onSuccess { newUri ->
                    _state.update { s ->
                        s.copy(
                            pending = s.pending.map { if (it == original) newUri else it },
                            cropQueue = s.cropQueue.drop(1),
                        )
                    }
                    repo.discardTemporary(listOf(original)) // n'efface que nos fichiers temporaires
                }
                .onFailure { e -> _state.update { it.copy(error = e.toUiText(), cropQueue = it.cropQueue.drop(1)) } }
        }
    }
    fun clearError() = _state.update { it.copy(error = null) }

    /** Annule l'aperçu : les images temporaires sont effacées, rien n'est enregistré. */
    fun cancel() {
        val uris = _state.value.pending
        _state.update { it.copy(pending = emptyList()) }
        repo.discardTemporary(uris)
    }

    /** [defaultName] : nom traduit utilisé si l'utilisateur n'en a pas saisi. */
    fun save(defaultName: String, onSaved: (Long) -> Unit) {
        val s = _state.value
        if (s.pending.isEmpty() || s.saving) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            runCatching { repo.createDocument(s.pending, s.profile, s.name.ifBlank { defaultName }, s.categoryId) }
                .onSuccess { id ->
                    _state.update { it.copy(pending = emptyList(), saving = false) }
                    onSaved(id)
                }
                .onFailure { e -> _state.update { it.copy(saving = false, error = UiText.of(R.string.scan_save_failed, e.toUiText())) } }
        }
    }

    override fun onCleared() {
        repo.discardTemporary(_state.value.pending)
    }
}

// ---------------- Édition ----------------

sealed interface EditEvent {
    data class Message(val text: UiText) : EditEvent
    data class Share(val uri: Uri) : EditEvent
    data object Closed : EditEvent
}

class EditViewModel(private val repo: DocumentRepository, private val documentId: Long) : ViewModel() {
    val document: StateFlow<Document?> = repo.document(documentId).stateIn(this, null)
    val pages: StateFlow<List<Page>> = repo.pages(documentId).stateIn(this, emptyList())
    val categories: StateFlow<List<Category>> = repo.categories.stateIn(this, emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** false = modèle OCR pas encore disponible dans les services Google Play. */
    private val _ocrAvailable = MutableStateFlow(true)
    val ocrAvailable: StateFlow<Boolean> = _ocrAvailable.asStateFlow()

    private var ocrJob: kotlinx.coroutines.Job? = null

    init { recognize() }

    /** Lance la reconnaissance du texte des pages qui n'en ont pas encore (en arrière-plan). */
    private var ocrAgain = false

    fun recognize() {
        if (ocrJob?.isActive == true) { ocrAgain = true; return }
        ocrJob = viewModelScope.launch {
            do {
                ocrAgain = false
                _ocrAvailable.value = runCatching { repo.recognizeMissing(documentId) }.getOrDefault(true)
            } while (ocrAgain && _ocrAvailable.value)
        }
    }

    fun recognizeAgain(page: Page) = op { repo.clearText(page); recognize() }

    suspend fun loadPageForCrop(page: Page) = repo.loadPageForCrop(page)
    fun applyCrop(page: Page, cropped: android.graphics.Bitmap) =
        op(UiText.of(R.string.crop_done), showBusy = true) { repo.replacePageImage(page, cropped); recognize() }
    /** Texte de toutes les pages ; [pageHeader] donne le titre traduit de chaque page. */
    fun documentText(pageHeader: (Int) -> String): String =
        pages.value.mapIndexedNotNull { i, p -> p.ocrText?.takeIf { it.isNotBlank() }?.let { "${pageHeader(i + 1)}\n$it" } }
            .joinToString("\n\n")

    private val _events = Channel<EditEvent>(Channel.BUFFERED)
    val events: Flow<EditEvent> = _events.receiveAsFlow()

    private fun op(success: UiText? = null, showBusy: Boolean = false, block: suspend () -> Unit) {
        viewModelScope.launch {
            if (showBusy) _busy.value = true
            runCatching { block() }
                .onSuccess { success?.let { _events.send(EditEvent.Message(it)) } }
                .onFailure { _events.send(EditEvent.Message(it.toUiText())) }
            if (showBusy) _busy.value = false
        }
    }

    fun rotate(page: Page, delta: Int) = op { repo.rotate(page, delta); recognize() }
    fun setFilter(page: Page, filter: PageFilter) = op { repo.setFilter(page, filter) }
    fun applyFilterToAll(filter: PageFilter) = op(UiText.of(R.string.edit_filter_applied_all, UiText.of(filter.labelRes))) {
        repo.setFilterForAll(documentId, filter)
    }
    fun move(from: Int, to: Int) = op { repo.movePage(documentId, from, to) }
    fun deletePage(page: Page) = op(UiText.of(R.string.edit_page_deleted)) { repo.deletePage(page) }
    fun addPages(uris: List<Uri>) = op(UiText.of(R.string.edit_pages_added, uris.size), showBusy = true) { repo.addPages(documentId, uris); recognize() }
    fun rename(name: String) = op(UiText.of(R.string.edit_renamed)) { repo.rename(documentId, name) }
    fun setCategory(id: Long?) = op { repo.setCategory(documentId, id) }
    fun setVault(inVault: Boolean) = op(UiText.of(if (inVault) R.string.edit_moved_to_vault else R.string.edit_removed_from_vault)) {
        repo.setVault(documentId, inVault)
    }
    fun merge(sourceId: Long) = op(UiText.of(R.string.edit_merged), showBusy = true) { repo.merge(documentId, sourceId); recognize() }
    suspend fun mergeCandidates(): List<Document> = repo.otherDocuments(documentId)

    fun deleteDocument() = op(showBusy = true) {
        repo.deleteDocument(documentId)
        _events.send(EditEvent.Closed)
    }

    fun exportCardSheet(target: Uri) = op(UiText.of(R.string.edit_card_sheet_saved), showBusy = true) { repo.exportCardSheet(documentId, target) }
    fun exportPdf(target: Uri) = op(UiText.of(R.string.edit_pdf_saved), showBusy = true) { repo.exportPdf(documentId, target) }
    fun exportImages(tree: Uri, format: ExportFormat) = op(showBusy = true) {
        val n = repo.exportImages(documentId, tree, format)
        _events.send(EditEvent.Message(UiText.of(R.string.edit_images_saved, n, format.label)))
    }

    fun share() = op(showBusy = true) { _events.send(EditEvent.Share(repo.prepareSharePdf(documentId))) }
    fun clearShareCache() = repo.purgeShareCache()
}

// ---------------- Bibliothèque ----------------

enum class Period(@androidx.annotation.StringRes val labelRes: Int, val days: Int?) {
    ALL(R.string.period_all, null), WEEK(R.string.period_week, 7), MONTH(R.string.period_month, 30), YEAR(R.string.period_year, 365)
}

class LibraryViewModel(repo: DocumentRepository) : ViewModel() {
    val query = MutableStateFlow("")
    val categoryId = MutableStateFlow<Long?>(null)
    val profile = MutableStateFlow<ScanProfile?>(null)
    val period = MutableStateFlow(Period.ALL)
    /** Noms traduits (types et dossiers), fournis par l'écran pour la recherche. */
    val profileLabels = MutableStateFlow<Map<ScanProfile, String>>(emptyMap())
    val categoryLabels = MutableStateFlow<Map<String, String>>(emptyMap())
    val categories: StateFlow<List<Category>> = repo.categories.stateIn(this, emptyList())

    private data class Filters(val q: String, val cat: Long?, val prof: ScanProfile?, val per: Period)

    private val filters = combine(query, categoryId, profile, period) { q, cat, prof, per -> Filters(q, cat, prof, per) }

    val results: StateFlow<List<DocumentSummary>> = combine(
        repo.summaries(vault = false), filters, profileLabels, categoryLabels,
    ) { list, (q, cat, prof, per), pLabels, cLabels ->
        val since = per.days?.let {
            Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -it) }.timeInMillis
        }
        val needle = q.trim()
        list.filter { s ->
            val d = s.document
            (cat == null || d.categoryId == cat) &&
                (prof == null || d.profile == prof) &&
                (since == null || d.createdAt >= since) &&
                (needle.isEmpty() ||
                    d.name.contains(needle, ignoreCase = true) ||
                    pLabels[d.profile]?.contains(needle, ignoreCase = true) == true ||
                    s.categoryName?.contains(needle, ignoreCase = true) == true ||
                    s.categoryName?.let(cLabels::get)?.contains(needle, ignoreCase = true) == true ||
                    formatDate(d.createdAt).contains(needle, ignoreCase = true) ||
                    s.fullText?.contains(needle, ignoreCase = true) == true)
        }
    }.stateIn(this, emptyList())
}

// ---------------- Coffre-fort ----------------

class VaultViewModel(repo: DocumentRepository) : ViewModel() {
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()
    val items: StateFlow<List<DocumentSummary>> = repo.summaries(vault = true).stateIn(this, emptyList())

    fun unlock() { _unlocked.value = true }
    fun lock() { _unlocked.value = false }
}

// ---------------- Paramètres ----------------

class SettingsViewModel(
    val settings: SettingsRepository,
    private val pinManager: PinManager,
    private val lockController: LockController,
    private val repo: DocumentRepository,
    private val backupManager: com.securedoc.scanner.data.BackupManager,
) : ViewModel() {
    /** Texte de l'opération de sauvegarde en cours, ou null. */
    private val _working = MutableStateFlow<UiText?>(null)
    val working: StateFlow<UiText?> = _working.asStateFlow()

    fun backup(target: Uri, password: CharArray) = viewModelScope.launch {
        _working.value = UiText.of(R.string.backup_working)
        runCatching { backupManager.backup(target, password) }
            .onSuccess { _message.value = UiText.of(R.string.backup_done, UiText.plural(R.plurals.documents_count, it)) }
            .onFailure { _message.value = UiText.of(R.string.backup_failed, it.toUiText()) }
        password.fill(' ')
        _working.value = null
    }

    fun restore(source: Uri, password: CharArray) = viewModelScope.launch {
        _working.value = UiText.of(R.string.restore_working)
        runCatching { backupManager.restore(source, password) }
            .onSuccess { r ->
                _message.value = if (r.skipped > 0) {
                    UiText.of(R.string.restore_done_with_skipped, r.imported, r.skipped)
                } else {
                    UiText.of(R.string.restore_done, r.imported)
                }
            }
            .onFailure { _message.value = it.toUiText() }
        password.fill(' ')
        _working.value = null
    }

    private val _hasPin = MutableStateFlow(pinManager.hasPin())
    val hasPin: StateFlow<Boolean> = _hasPin.asStateFlow()

    private val _message = MutableStateFlow<UiText?>(null)
    val message: StateFlow<UiText?> = _message.asStateFlow()

    fun setPin(pin: String) {
        pinManager.setPin(pin)
        _hasPin.value = true
        settings.setLockEnabled(true)
        _message.value = UiText.of(R.string.settings_pin_saved)
    }

    fun disableLock() {
        settings.setLockEnabled(false)
        _message.value = UiText.of(R.string.settings_lock_disabled)
    }

    fun removePin() {
        pinManager.clearPin()
        settings.setLockEnabled(false)
        _hasPin.value = false
        _message.value = UiText.of(R.string.settings_pin_removed)
    }

    fun setTheme(mode: ThemeMode) = settings.setTheme(mode)
    fun setFormat(format: ExportFormat) = settings.setExportFormat(format)
    fun setQuality(quality: ImageQuality) = settings.setQuality(quality)
    fun setBiometric(enabled: Boolean) = settings.setBiometricEnabled(enabled)
    fun lockNow() = lockController.lockNow()

    fun wipeAll() = viewModelScope.launch {
        runCatching { repo.wipeAll() }
            .onSuccess { _message.value = UiText.of(R.string.settings_wiped) }
            .onFailure { _message.value = UiText.of(R.string.settings_wipe_failed, it.toUiText()) }
    }

    fun consumeMessage() { _message.value = null }
}
