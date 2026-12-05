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
import dev.nfctoolkit.data.TemplateTransfer
import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.RecordDraft
import dev.nfctoolkit.ndef.RecordParser
import dev.nfctoolkit.ndef.toMessage
import dev.nfctoolkit.nfc.NfcController
import dev.nfctoolkit.nfc.NfcException
import dev.nfctoolkit.nfc.NfcTag
import dev.nfctoolkit.nfc.RawCommands
import dev.nfctoolkit.nfc.RawExchange
import dev.nfctoolkit.nfc.RawTransport
import dev.nfctoolkit.nfc.SessionRequest
import dev.nfctoolkit.nfc.TagOperations
import dev.nfctoolkit.nfc.TagSnapshot
import dev.nfctoolkit.nfc.parseTagPassword
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** A message the phone is serving as an emulated tag, and how many times readers have read it. */
data class Emulating(val label: String, val byteSize: Int, val reads: Int = 0)

/** Everything a platform needs to hand to [App]. [appVersion] is the installed version name, shown on the About & help screen. */
class PlatformServices(val nfc: NfcController, val store: KeyValueStore, val appVersion: String = "")

enum class Tab(val label: String) { Read("Read"), Write("Write"), Tools("Tools"), Advanced("Advanced"), History("History") }

sealed interface Screen {
    data class EditRecord(val index: Int?, val draft: RecordDraft) : Screen
    data class TagDetail(val snapshot: TagSnapshot, val timestamp: Long?) : Screen
    data class Memory(val snapshot: TagSnapshot) : Screen
    data object Templates : Screen
    data object RawCommands : Screen
    data object About : Screen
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

    /** Tags written so far by the running "write to many tags" loop; null when no loop is running. */
    var repeatCount by mutableStateOf<Int?>(null)
        private set

    /** Log of the advanced command console, newest run last. */
    val rawLog = mutableStateListOf<RawExchange>()

    /** Null when the phone can't emulate a tag. */
    val emulation = nfc.emulation

    /** The tag being emulated; null when not emulating. */
    var emulating by mutableStateOf<Emulating?>(null)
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
        stopEmulation()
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

    /**
     * Writes [message] to one tag after another until the user cancels. Errors on one tag (moved
     * away, read-only…) are reported and the loop moves on to the next tag.
     */
    fun writeRepeatedly(message: NdefMessage) {
        if (busy) return
        stopEmulation()
        busy = true
        repeatCount = 0
        job = scope.launch {
            try {
                var lastError: String? = null
                while (true) {
                    val done = repeatCount ?: 0
                    val base = if (done == 0) "Hold your phone near the first tag (${message.byteSize} bytes)"
                    else "$done written · hold your phone near the next tag"
                    // On Android the scan sheet covers the snackbar, so a failed tag is reported in the prompt.
                    val prompt = lastError?.let { "Last tag failed: $it\n$base" } ?: base
                    scanPrompt = prompt
                    try {
                        nfc.session(SessionRequest(prompt, "Tag ${done + 1} written")) { TagOperations.write(it, message) }
                        repeatCount = done + 1
                        lastError = null
                    } catch (e: NfcException.Cancelled) {
                        break
                    } catch (e: NfcException.Unavailable) {
                        toast(e.message!!)
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        lastError = e.message ?: "Something went wrong"
                    }
                    // The system sheet (iOS) needs a moment to close before the next session can start.
                    if (nfc.providesScanUi) delay(1800)
                }
            } finally {
                val written = repeatCount ?: 0
                scanPrompt = null
                busy = false
                repeatCount = null
                toast(if (written == 1) "1 tag written" else "$written tags written")
            }
        }
    }

    fun copyRepeatedly() = copyBuffer?.let { writeRepeatedly(it) }

    fun writeDraftRepeatedly() {
        if (draft.isEmpty()) { toast("Compose a message on the Write tab first"); return }
        draft.firstNotNullOfOrNull { it.validate() }?.let { toast(it); return }
        val message = runCatching { draft.toList().toMessage() }.getOrElse { toast(it.message ?: "Invalid record"); return }
        writeRepeatedly(message)
    }

    /** Reads a tag and loads its records into the Write tab for editing. */
    fun importFromTag() = session(
        prompt = "Hold your phone near the tag to import its records",
        success = "Records imported",
        toastOnSuccess = false,
        onResult = { snap: TagSnapshot ->
            record(snap)
            val msg = snap.message
            if (msg == null || msg.isEffectivelyEmpty) {
                toast("That tag has no NDEF records to import")
            } else {
                editMessage(msg)
                toast("Records imported")
            }
        },
    ) { TagOperations.read(it, includeMemory = false) }

    fun runRawCommands(script: String, transport: RawTransport) {
        val commands = runCatching { RawCommands.parse(script) }.getOrElse { toast(it.message!!); return }
        session(
            prompt = "Hold your phone near the tag to send ${commands.size} command${if (commands.size == 1) "" else "s"}",
            success = "Commands sent",
            toastOnSuccess = false,
            onResult = { log: List<RawExchange> -> rawLog.addAll(log) },
        ) { RawCommands.run(it, commands, transport) }
    }

    fun clearRawLog() = rawLog.clear()

    // ---- emulation -----------------------------------------------------------------------------

    /** Makes the phone act as a tag holding [message] until [stopEmulation]. */
    fun emulate(message: NdefMessage, label: String) {
        val emulation = emulation ?: return
        if (busy) return
        runCatching {
            emulation.start(message) { scope.launch { emulating = emulating?.let { it.copy(reads = it.reads + 1) } } }
        }.onFailure { toast(it.message ?: "Couldn't start emulation"); return }
        emulating = Emulating(label, message.byteSize)
    }

    fun emulateDraft() {
        if (draft.isEmpty()) { toast("Compose a message on the Write tab first"); return }
        draft.firstNotNullOfOrNull { it.validate() }?.let { toast(it); return }
        val message = runCatching { draft.toList().toMessage() }.getOrElse { toast(it.message ?: "Invalid record"); return }
        emulate(message, if (draft.size == 1) "The draft · 1 record" else "The draft · ${draft.size} records")
    }

    fun emulateCopy() = copyBuffer?.let { emulate(it, "The copied tag") }

    fun stopEmulation() {
        if (emulating == null) return
        emulation?.stop()
        emulating = null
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

    fun exportTemplates(): String? = if (templates.isEmpty()) null else TemplateTransfer.export(templates.toList())

    /** Adds the templates in [text]; a template with the same name as an existing one replaces it. Returns false on bad input. */
    fun importTemplates(text: String): Boolean {
        val imported = runCatching { TemplateTransfer.import(text) }.getOrElse { toast(it.message ?: "Invalid templates"); return false }
        if (imported.isEmpty()) { toast("No templates found"); return false }
        imported.asReversed().forEach { t ->
            templates.removeAll { it.name == t.name }
            templates.add(0, t)
        }
        repo.saveTemplates(templates)
        toast(if (imported.size == 1) "Imported “${imported[0].name}”" else "Imported ${imported.size} templates")
        return true
    }

    /** Appends a ready-made record to the Write draft and opens the Write tab. */
    fun addRecord(record: RecordDraft) {
        draft += record
        persistDraft()
        tab = Tab.Write
        toast("Added to the draft")
    }

    fun deleteHistory(entry: HistoryEntry) { history.remove(entry); repo.saveHistory(history) }

    fun clearHistory() { history.clear(); repo.saveHistory(history) }
}
