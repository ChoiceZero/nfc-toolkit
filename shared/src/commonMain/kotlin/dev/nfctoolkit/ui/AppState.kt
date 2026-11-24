package dev.nfctoolkit.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.nfctoolkit.data.HistoryEntry
import dev.nfctoolkit.data.KeyValueStore
import dev.nfctoolkit.data.Repository
import dev.nfctoolkit.data.Template
import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.RecordDraft
import dev.nfctoolkit.ndef.RecordParser
import dev.nfctoolkit.ndef.toMessage
import dev.nfctoolkit.nfc.NfcController
import dev.nfctoolkit.nfc.NfcException
import dev.nfctoolkit.nfc.NfcTag
import dev.nfctoolkit.nfc.SessionRequest
import dev.nfctoolkit.nfc.TagOperations
import dev.nfctoolkit.nfc.TagSnapshot
import dev.nfctoolkit.nfc.parseTagPassword
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** Everything a platform needs to hand to [App]. */
class PlatformServices(val nfc: NfcController, val store: KeyValueStore)

enum class Tab(val label: String) { Read("Read"), Write("Write"), Tools("Tools"), History("History") }

sealed interface Screen {
    data class EditRecord(val index: Int?, val draft: RecordDraft) : Screen
    data class TagDetail(val snapshot: TagSnapshot, val timestamp: Long?) : Screen
    data class Memory(val snapshot: TagSnapshot) : Screen
    data object Templates : Screen
}

class AppState(
    private val nfc: NfcController,
    store: KeyValueStore,
    private val scope: CoroutineScope,
) {
    private val repo = Repository(store)

    val snackbar = SnackbarHostState()
    val availability = nfc.availability
    val providesScanUi = nfc.providesScanUi
    val canOpenSettings = nfc.canOpenSettings

    var tab by mutableStateOf(Tab.Read)
    val stack = mutableStateListOf<Screen>()

    /** Non-null while waiting for a tag; drives the in-app scan sheet on Android. */
    var scanPrompt by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var job: Job? = null

    var lastRead by mutableStateOf<TagSnapshot?>(null)
        private set
    val history = mutableStateListOf<HistoryEntry>().apply { addAll(repo.loadHistory()) }
    val templates = mutableStateListOf<Template>().apply { addAll(repo.loadTemplates()) }
    val draft = mutableStateListOf<RecordDraft>().apply { addAll(repo.loadDraft()) }

    /** Message captured by the "copy tag" tool, waiting to be written to a second tag. */
    var copyBuffer by mutableStateOf<NdefMessage?>(null)
        private set

    fun openSettings() = nfc.openSettings()

    // ---- navigation ----------------------------------------------------------------------------

    fun push(screen: Screen) { stack += screen }
    fun pop(): Boolean = if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); true } else false

    // ---- messages ------------------------------------------------------------------------------

    fun toast(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    // ---- sessions ------------------------------------------------------------------------------

    private fun password(input: String?): Result<ByteArray?> {
        if (input.isNullOrBlank()) return Result.success(null)
        return parseTagPassword(input)?.let { Result.success(it) }
            ?: Result.failure(IllegalArgumentException("Password must be 4 characters or 8 hex digits"))
    }

    private fun <T> session(
        prompt: String,
        success: String,
        toastOnSuccess: Boolean = true,
        onResult: (T) -> Unit = {},
        block: suspend (NfcTag) -> T,
    ) {
        if (busy) return
        busy = true
        job = scope.launch {
            scanPrompt = prompt
            try {
                val result = nfc.session(SessionRequest(prompt, success), block)
                scanPrompt = null
                onResult(result)
                if (toastOnSuccess && !nfc.providesScanUi) toast(success)
            } catch (e: NfcException.Cancelled) {
                // user dismissed the sheet
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.message ?: "Something went wrong")
            } finally {
                scanPrompt = null
                busy = false
            }
        }
    }

    fun cancelScan() {
        job?.cancel()
        scanPrompt = null
        busy = false
    }

    private fun record(snapshot: TagSnapshot) {
        val now = Clock.System.now().toEpochMilliseconds()
        history.add(0, HistoryEntry(now, now, snapshot))
        while (history.size > Repository.MAX_HISTORY) history.removeAt(history.lastIndex)
        repo.saveHistory(history)
    }

    fun scan(passwordInput: String? = null) {
        val pwd = password(passwordInput).getOrElse { toast(it.message!!); return }
        session(
            prompt = "Hold your phone near the tag to read it",
            success = "Tag read",
            toastOnSuccess = false,
            onResult = { snap: TagSnapshot ->
                lastRead = snap
                record(snap)
                tab = Tab.Read
            },
        ) { tag -> TagOperations.read(tag, pwd) }
    }

    fun writeDraft(passwordInput: String?, makeReadOnly: Boolean) {
        draft.firstNotNullOfOrNull { it.validate() }?.let { toast(it); return }
        if (draft.isEmpty()) { toast("Add at least one record"); return }
        val message = runCatching { draft.toList().toMessage() }.getOrElse { toast(it.message ?: "Invalid record"); return }
        writeMessage(message, passwordInput, makeReadOnly)
    }

    fun writeMessage(message: NdefMessage, passwordInput: String? = null, makeReadOnly: Boolean = false) {
        val pwd = password(passwordInput).getOrElse { toast(it.message!!); return }
        session(
            prompt = "Hold your phone near the tag to write ${message.byteSize} bytes",
            success = if (makeReadOnly) "Written and locked" else "Tag written",
        ) { tag -> TagOperations.write(tag, message, pwd, makeReadOnly) }
    }

    fun erase(passwordInput: String?) {
        val pwd = password(passwordInput).getOrElse { toast(it.message!!); return }
        session("Hold your phone near the tag to erase it", "Tag erased") { TagOperations.erase(it, pwd) }
    }

    fun format() = session("Hold your phone near the blank tag to format it", "Tag formatted") { TagOperations.format(it) }

    fun makeReadOnly() = session("Hold your phone near the tag to lock it permanently", "Tag is now read-only") { TagOperations.makeReadOnly(it) }

    fun setPassword(newInput: String, protectReads: Boolean, currentInput: String?) {
        val new = password(newInput).getOrElse { toast(it.message!!); return } ?: run { toast("Enter a password"); return }
        val current = password(currentInput).getOrElse { toast(it.message!!); return }
        session("Hold your phone near the tag to set its password", "Password set") {
            TagOperations.setPassword(it, new, protectReads, current)
        }
    }

    fun removePassword(input: String) {
        val pwd = password(input).getOrElse { toast(it.message!!); return } ?: run { toast("Enter the current password"); return }
        session("Hold your phone near the tag to remove its password", "Password removed") { TagOperations.removePassword(it, pwd) }
    }

    fun inspectMemory(passwordInput: String?) {
        val pwd = password(passwordInput).getOrElse { toast(it.message!!); return }
        session(
            prompt = "Hold your phone near the tag to read its memory",
            success = "Memory read",
            toastOnSuccess = false,
            onResult = { snap: TagSnapshot ->
                record(snap)
                if (snap.memory == null) toast("Raw memory is only readable on NTAG / Ultralight tags")
                else push(Screen.Memory(snap))
            },
        ) { TagOperations.read(it, pwd, includeMemory = true) }
    }

    fun copySource() = session(
        prompt = "Hold your phone near the tag you want to copy",
        success = "Tag copied — now write it to another tag",
        onResult = { snap: TagSnapshot ->
            record(snap)
            val msg = snap.message
            if (msg == null || msg.isEffectivelyEmpty) toast("That tag has no NDEF content to copy") else copyBuffer = msg
        },
    ) { TagOperations.read(it, includeMemory = false) }

    fun copyWrite() = copyBuffer?.let { writeMessage(it) }

    fun clearCopy() { copyBuffer = null }

    // ---- draft & templates -------------------------------------------------------------------

    private fun persistDraft() = repo.saveDraft(draft)

    fun upsertRecord(index: Int?, record: RecordDraft) {
        if (index == null || index !in draft.indices) draft += record else draft[index] = record
        persistDraft()
    }

    fun removeRecord(index: Int) { draft.removeAt(index); persistDraft() }

    fun moveRecord(from: Int, to: Int) {
        if (from !in draft.indices || to !in draft.indices) return
        val r = draft.removeAt(from)
        draft.add(to, r)
        persistDraft()
    }

    fun clearDraft() { draft.clear(); persistDraft() }

    /** Loads a scanned message into the editor. */
    fun editMessage(message: NdefMessage) {
        draft.clear()
        draft.addAll(RecordParser.parse(message).filter { it.raw.tnf != 0 }.map { it.draft })
        persistDraft()
        stack.clear()
        tab = Tab.Write
    }

    fun saveTemplate(name: String) {
        val clean = name.trim().ifEmpty { "Template ${templates.size + 1}" }
        templates.removeAll { it.name == clean }
        templates.add(0, Template(clean, draft.toList()))
        repo.saveTemplates(templates)
        toast("Saved “$clean”")
    }

    fun loadTemplate(t: Template) {
        draft.clear(); draft.addAll(t.records); persistDraft()
        toast("Loaded “${t.name}”")
    }

    fun deleteTemplate(t: Template) { templates.remove(t); repo.saveTemplates(templates) }

    fun deleteHistory(entry: HistoryEntry) { history.remove(entry); repo.saveHistory(history) }

    fun clearHistory() { history.clear(); repo.saveHistory(history) }
}
