package dev.nfctoolkit.data

import dev.nfctoolkit.ndef.RecordDraft
import dev.nfctoolkit.nfc.TagSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Tiny persistent string store: SharedPreferences on Android, NSUserDefaults on iOS. */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

class InMemoryStore : KeyValueStore {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String) = map[key]
    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}

@Serializable
data class HistoryEntry(val id: Long, val timestamp: Long, val snapshot: TagSnapshot)

@Serializable
data class Template(val name: String, val records: List<RecordDraft>)

class Repository(private val store: KeyValueStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private fun <T> load(key: String, serializer: kotlinx.serialization.KSerializer<T>, default: T): T =
        store.getString(key)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: default

    private fun <T> save(key: String, serializer: kotlinx.serialization.KSerializer<T>, value: T) =
        store.putString(key, json.encodeToString(serializer, value))

    fun loadHistory(): List<HistoryEntry> = load(KEY_HISTORY, ListSerializer(HistoryEntry.serializer()), emptyList())
    fun saveHistory(items: List<HistoryEntry>) = save(KEY_HISTORY, ListSerializer(HistoryEntry.serializer()), items.take(MAX_HISTORY))

    fun loadTemplates(): List<Template> = load(KEY_TEMPLATES, ListSerializer(Template.serializer()), emptyList())
    fun saveTemplates(items: List<Template>) = save(KEY_TEMPLATES, ListSerializer(Template.serializer()), items)

    fun loadDraft(): List<RecordDraft> = load(KEY_DRAFT, ListSerializer(RecordDraft.serializer()), emptyList())
    fun saveDraft(items: List<RecordDraft>) = save(KEY_DRAFT, ListSerializer(RecordDraft.serializer()), items)

    companion object {
        const val MAX_HISTORY = 200
        private const val KEY_HISTORY = "history.v1"
        private const val KEY_TEMPLATES = "templates.v1"
        private const val KEY_DRAFT = "draft.v1"
    }
}

/** File format used to move templates ("tag profiles") between devices as JSON text. */
@Serializable
data class TemplateExport(
    val format: String = TemplateTransfer.FORMAT,
    val version: Int = 1,
    val templates: List<Template>,
)

object TemplateTransfer {
    const val FORMAT = "nfc-toolkit-templates"
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun export(templates: List<Template>): String = json.encodeToString(TemplateExport.serializer(), TemplateExport(templates = templates))

    /** Accepts an [export] document or a bare JSON list of templates. Throws [IllegalArgumentException] on anything else. */
    fun import(text: String): List<Template> {
        val s = text.trim()
        require(s.isNotEmpty()) { "Paste the exported templates first" }
        val result = runCatching {
            if (s.startsWith("[")) json.decodeFromString(ListSerializer(Template.serializer()), s)
            else json.decodeFromString(TemplateExport.serializer(), s).also {
                require(it.format == FORMAT) { "Not an NFC Toolkit templates export" }
            }.templates
        }
        return result.getOrElse { e ->
            throw IllegalArgumentException(if (e is IllegalArgumentException && e.message?.startsWith("Not an") == true) e.message else "That text isn't a valid templates export", e)
        }
    }
}
