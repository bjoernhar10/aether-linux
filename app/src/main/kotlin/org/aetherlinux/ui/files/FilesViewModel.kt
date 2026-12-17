package org.aetherlinux.ui.files

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.rootfs.GuestFileSystem
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.session.SessionManager
import org.aetherlinux.ui.UiPreferences

/** Zugriff auf Dateien außerhalb der App über das Storage Access Framework. */
interface DocumentAccess {
    fun openInput(uri: Uri): InputStream
    fun openOutput(uri: Uri): OutputStream
    fun displayName(uri: Uri): String?
    fun size(uri: Uri): Long?
}

class ContentResolverDocuments(private val resolver: ContentResolver) : DocumentAccess {
    override fun openInput(uri: Uri): InputStream = resolver.openInputStream(uri) ?: throw IOException("Datei nicht lesbar")
    override fun openOutput(uri: Uri): OutputStream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Ziel nicht beschreibbar")
    override fun displayName(uri: Uri): String? = query(uri, OpenableColumns.DISPLAY_NAME) { getString(it) }
    override fun size(uri: Uri): Long? = query(uri, OpenableColumns.SIZE) { if (isNull(it)) null else getLong(it) }

    private fun <T> query(uri: Uri, column: String, read: android.database.Cursor.(Int) -> T?): T? =
        runCatching {
            resolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
                val i = c.getColumnIndex(column)
                if (i >= 0 && c.moveToFirst()) c.read(i) else null
            }
        }.getOrNull()
}

/** Laufende Übertragung (Import/Export). */
data class Transfer(
    val title: String,
    val bytes: Long = 0,
    val totalBytes: Long? = null,
    val finished: Boolean = false,
    val error: String? = null,
)

data class FilePreview(val entry: GuestFileSystem.Entry, val text: GuestFileSystem.TextPreview? = null, val error: String? = null, val loading: Boolean = false)

data class FilesUiState(
    val instances: List<Instance> = emptyList(),
    val instanceId: String? = null,
    val instanceName: String = "",
    /** Instanz installiert und nicht gesperrt. */
    val ready: Boolean = false,
    /** Sicherung/Wiederherstellung läuft: nur Lesen. */
    val locked: Boolean = false,
    val path: String = "/",
    val breadcrumbs: List<Pair<String, String>> = listOf("/" to "/"),
    val entries: List<GuestFileSystem.Entry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val showHidden: Boolean = false,
    val selected: FilePreview? = null,
    val transfer: Transfer? = null,
    val message: String? = null,
) {
    val canGoUp: Boolean get() = path != "/"
    val writable: Boolean get() = ready && !locked
}

/**
 * Dateiverwaltung einer Instanz. Liest und schreibt direkt im RootFS über
 * [GuestFileSystem] (Gastpfade, Symlinks wie im Gast); während einer
 * Sicherung oder Wiederherstellung ist die Instanz gesperrt.
 */
class FilesViewModel(
    private val repository: InstanceRepository,
    private val linux: LinuxManager,
    private val sessions: SessionManager,
    private val preferences: UiPreferences,
    private val documents: DocumentAccess,
) : ViewModel() {
    private val _state = MutableStateFlow(FilesUiState())
    val state: StateFlow<FilesUiState> = _state.asStateFlow()
    private var fs: GuestFileSystem? = null
    private val history = ArrayDeque<String>()
    private var loadJob: Job? = null
    private var transferJob: Job? = null

    init {
        viewModelScope.launch {
            combine(repository.instances, preferences.activeInstanceId) { list, preferred ->
                val chosen = list.firstOrNull { it.id == preferred && it.state == InstanceState.READY }
                    ?: list.firstOrNull { it.state == InstanceState.READY }
                    ?: list.firstOrNull()
                list to chosen
            }.distinctUntilChanged().collect { (list, chosen) ->
                val changed = chosen?.id != _state.value.instanceId
                _state.update {
                    it.copy(
                        instances = list,
                        instanceId = chosen?.id,
                        instanceName = chosen?.name.orEmpty(),
                        ready = chosen?.state == InstanceState.READY,
                    )
                }
                if (changed) openInstance(chosen)
            }
        }
    }

    private fun openInstance(instance: Instance?) {
        history.clear()
        fs = instance?.takeIf { it.state == InstanceState.READY }?.let { GuestFileSystem(linux.layout(it.id).root) }
        val home = instance?.defaultUser?.let { "/home/$it" } ?: "/root"
        _state.update { it.copy(path = home, entries = emptyList(), selected = null, error = null) }
        if (fs != null) load(home, fallbackToRoot = true)
    }

    fun selectInstance(id: String) = preferences.setActiveInstance(id)

    fun navigate(path: String) {
        val current = _state.value.path
        if (path != current) history.addLast(current)
        load(path)
    }

    fun open(entry: GuestFileSystem.Entry) {
        if (entry.isDirectoryLike) navigate(entry.path) else select(entry)
    }

    fun up() {
        val fs = fs ?: return
        fs.parent(_state.value.path)?.let(::navigate)
    }

    /** Zurück im Verlauf; `false`, wenn es nichts gibt (Navigation darf dann zurück). */
    fun back(): Boolean {
        if (_state.value.selected != null) {
            _state.update { it.copy(selected = null) }
            return true
        }
        val previous = history.removeLastOrNull() ?: return false
        load(previous)
        return true
    }

    fun refresh() = load(_state.value.path)

    fun toggleHidden() {
        _state.update { it.copy(showHidden = !it.showHidden) }
        refresh()
    }

    fun clearSelection() = _state.update { it.copy(selected = null) }
    fun dismissMessage() = _state.update { it.copy(message = null) }
    fun dismissTransfer() = _state.update { if (it.transfer?.finished == true) it.copy(transfer = null) else it }

    fun select(entry: GuestFileSystem.Entry) {
        val fs = fs ?: return
        _state.update { it.copy(selected = FilePreview(entry, loading = entry.type != GuestFileSystem.Type.DIRECTORY)) }
        val previewable = entry.type == GuestFileSystem.Type.FILE || entry.targetType == GuestFileSystem.Type.FILE
        if (!previewable) {
            _state.update { s -> s.copy(selected = s.selected?.takeIf { it.entry == entry }?.copy(loading = false)) }
            return
        }
        viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) { runCatching { fs.readText(entry.path, PREVIEW_BYTES) } }
            _state.update { s ->
                if (s.selected?.entry?.path != entry.path) return@update s
                s.copy(selected = FilePreview(entry, preview.getOrNull(), preview.exceptionOrNull()?.let(::describe)))
            }
        }
    }

    fun createDirectory(name: String) = mutate("Ordner anlegen") { fs, dir -> fs.createDirectory(dir, name.trim()) }

    fun rename(entry: GuestFileSystem.Entry, name: String) = mutate("Umbenennen") { fs, _ -> fs.rename(entry.path, name.trim()) }

    fun delete(entry: GuestFileSystem.Entry) = mutate("Löschen") { fs, _ ->
        fs.delete(entry.path)
        _state.update { s -> if (s.selected?.entry?.path == entry.path) s.copy(selected = null) else s }
    }

    fun chmod(entry: GuestFileSystem.Entry, mode: Int) = mutate("Rechte ändern") { fs, _ -> fs.chmod(entry.path, mode) }

    /** Importiert Dateien vom Gerät in das aktuelle Verzeichnis; nichts wird überschrieben. */
    fun import(uris: List<Uri>) {
        val fs = fs ?: return
        if (!checkWritable()) return
        val dir = _state.value.path
        transferJob = viewModelScope.launch {
            var imported = 0
            for (uri in uris) {
                val name = documents.displayName(uri)?.replace('/', '_')?.takeIf { it.isNotBlank() } ?: "import"
                val total = documents.size(uri)
                _state.update { it.copy(transfer = Transfer("Importiere $name", 0, total)) }
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val target = fs.uniqueName(dir, name)
                        documents.openInput(uri).use { input ->
                            fs.importFile(dir, target, input) { n -> _state.update { s -> s.copy(transfer = s.transfer?.copy(bytes = n)) } }
                        }
                    }
                }
                val error = result.exceptionOrNull()
                if (error is CancellationException) throw error
                if (error != null) {
                    _state.update { it.copy(transfer = Transfer("Import von $name", finished = true, error = describe(error))) }
                    refresh()
                    return@launch
                }
                imported++
            }
            _state.update { it.copy(transfer = Transfer("$imported Datei(en) importiert", finished = true)) }
            refresh()
        }
    }

    /** Exportiert eine Datei an einen per SAF gewählten Ort. */
    fun export(entry: GuestFileSystem.Entry, uri: Uri) {
        val fs = fs ?: return
        transferJob = viewModelScope.launch {
            _state.update { it.copy(transfer = Transfer("Exportiere ${entry.name}", 0, entry.sizeBytes.takeIf { s -> s > 0 })) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    fs.openRead(entry.path).use { input ->
                        documents.openOutput(uri).use { out ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                total += n
                                _state.update { s -> s.copy(transfer = s.transfer?.copy(bytes = total)) }
                            }
                        }
                    }
                }
            }
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            _state.update {
                it.copy(transfer = Transfer(if (result.isSuccess) "${entry.name} exportiert" else "Export von ${entry.name}", finished = true, error = result.exceptionOrNull()?.let(::describe)))
            }
        }
    }

    fun cancelTransfer() {
        transferJob?.cancel()
        _state.update { it.copy(transfer = Transfer("Abgebrochen", finished = true)) }
    }

    /** Öffnet ein Terminal im aktuellen Verzeichnis; liefert die Sitzungsnummer. */
    fun openTerminalHere(asRoot: Boolean): Int? {
        val id = _state.value.instanceId ?: return null
        val instance = repository.instances.value.firstOrNull { it.id == id } ?: return null
        val user = if (asRoot) GuestUser.ROOT else linux.defaultUser(instance)
        return runCatching { sessions.open(id, user, user.name, workingDirectory = _state.value.path).id }
            .onFailure { e -> _state.update { it.copy(message = "Terminal: ${describe(e)}") } }
            .getOrNull()
    }

    private fun checkWritable(): Boolean {
        val id = _state.value.instanceId
        val locked = id != null && linux.isLocked(id)
        _state.update { it.copy(locked = locked) }
        if (locked) _state.update { it.copy(message = "Die Instanz ist während einer Sicherung oder Wiederherstellung gesperrt.") }
        return !locked && _state.value.ready
    }

    private fun mutate(title: String, block: suspend (GuestFileSystem, String) -> Unit) {
        val fs = fs ?: return
        if (!checkWritable()) return
        val dir = _state.value.path
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    Result.success(block(fs, dir))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            result.exceptionOrNull()?.let { e -> _state.update { it.copy(message = "$title: ${describe(e)}") } }
            refresh()
        }
    }

    private fun load(path: String, fallbackToRoot: Boolean = false) {
        val fs = fs ?: return
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            val showHidden = _state.value.showHidden
            val result = withContext(Dispatchers.IO) {
                try {
                    val canonical = fs.canonicalDirectory(path)
                    Result.success(canonical to fs.list(canonical, showHidden))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            val id = _state.value.instanceId
            result.onSuccess { (dir, entries) ->
                _state.update {
                    it.copy(
                        path = dir,
                        breadcrumbs = fs.breadcrumbs(dir),
                        entries = entries,
                        loading = false,
                        locked = id != null && linux.isLocked(id),
                        selected = it.selected?.takeIf { sel -> entries.any { e -> e.path == sel.entry.path } },
                    )
                }
            }.onFailure { e ->
                if (fallbackToRoot && path != "/") {
                    load("/")
                } else {
                    _state.update { it.copy(loading = false, error = describe(e)) }
                }
            }
        }
    }

    private fun describe(e: Throwable): String = when (e) {
        is java.nio.file.NoSuchFileException -> "nicht gefunden: ${e.file}"
        is java.nio.file.AccessDeniedException -> "keine Berechtigung: ${e.file}"
        else -> e.message ?: e.toString()
    }

    private companion object {
        const val PREVIEW_BYTES = 128 * 1024
    }
}
