package me.shirazu.dshmizar.store

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import me.shirazu.mizar.kit.SessionMessagesResult
import me.shirazu.mizar.kit.SessionStatsResult
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The last transcript and figures this phone read for one session.
 *
 * The index already remembers which sessions exist; without this, opening one on a
 * train showed an empty screen under its title. Plain JSON files in the app's own
 * storage: the content is the operator's conversation, not a credential, and putting
 * it behind a Keystore that may be unavailable is exactly how an offline reader
 * stops reading.
 *
 * Records are merged by their `seq`, bounded to the newest [MAX_RECORDS], and written
 * atomically; a cache that is missing or unreadable is simply no cache.
 */
@Serializable
data class CachedConversation(
    val messages: SessionMessagesResult,
    val stats: SessionStatsResult? = null,
    val updatedAtMillis: Long = System.currentTimeMillis(),
)

class ConversationCache internal constructor(
    private val directory: File,
    private val moveAtomically: (File, File) -> Unit = ::atomicallyMove,
    private val log: (String) -> Unit,
) {

    constructor(context: Context) : this(
        directory = File(context.filesDir, "conversation-cache"),
        moveAtomically = ::atomicallyMove,
        log = { message -> Log.i(TAG, message) },
    )
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun load(hostId: String, sessionId: String): CachedConversation? = withContext(Dispatchers.IO) {
        runCatching { fileFor(hostId, sessionId).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { text ->
                runCatching { json.decodeFromString<CachedConversation>(text) }
                    .onFailure { log("cache decode failed: ${it.message}") }
                    .getOrNull()
                    .also { log("cache load ${it?.messages?.records?.size ?: 0} records for $sessionId") }
            } ?: run { log("cache miss for $sessionId"); null }
    }

    /** Fold one page of records into the cache, keeping the newest [MAX_RECORDS]. */
    suspend fun record(hostId: String, sessionId: String, page: SessionMessagesResult) = withContext(Dispatchers.IO) {
        runCatching {
            val previous = load(hostId, sessionId)
            val merged = merge(previous?.messages?.records.orEmpty(), page.records)
            val snapshot = CachedConversation(
                messages = page.copy(records = merged, hasMore = page.hasMore),
                stats = previous?.stats,
            )
            write(hostId, sessionId, snapshot)
            log("cache wrote ${merged.size} records for $sessionId")
        }.onFailure { log("cache write failed for $sessionId: $it") }
    }

    suspend fun recordStats(hostId: String, sessionId: String, stats: SessionStatsResult) = withContext(Dispatchers.IO) {
        runCatching {
            val previous = load(hostId, sessionId) ?: return@runCatching
            write(hostId, sessionId, previous.copy(stats = stats, updatedAtMillis = System.currentTimeMillis()))
        }
    }

    /**
     * Replace one session only after a complete host page has arrived.
     *
     * This is the rebuild atomic unit: a failure before this method leaves the
     * previous file untouched, so an interrupted rebuild never empties a session
     * the operator can still read offline.
     */
    suspend fun replace(hostId: String, sessionId: String, page: SessionMessagesResult) = withContext(Dispatchers.IO) {
        write(
            hostId,
            sessionId,
            CachedConversation(
                messages = page,
                stats = null,
                updatedAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    /** Forget every cached transcript for one host. */
    suspend fun removeHost(hostId: String) = withContext(Dispatchers.IO) {
        File(directory, safe(hostId)).deleteRecursively()
    }

    /** Move a verified legacy host namespace without copying or dropping records. */
    suspend fun moveHost(from: String, to: String) = withContext(Dispatchers.IO) {
        if (from == to) return@withContext
        val source = File(directory, safe(from))
        if (!source.exists()) return@withContext
        val target = File(directory, safe(to))
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        if (!source.renameTo(target)) {
            source.copyRecursively(target, overwrite = true)
            source.deleteRecursively()
        }
    }

    /** Delete only files for sessions the confirmed host list no longer contains. */
    suspend fun retainSessions(hostId: String, sessionIds: Set<String>) = withContext(Dispatchers.IO) {
        val hostDirectory = File(directory, safe(hostId))
        val keep = sessionIds.mapTo(HashSet()) { safe(it) + ".json" }
        hostDirectory.listFiles()?.forEach { file ->
            if (file.name !in keep) file.delete()
        }
    }

    /**
     * Forget every cached transcript.
     *
     * The settings screen's 「完全刷新本地会话数据」. The index of which sessions exist
     * is kept: this is about conversation content, not about the list.
     */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        runCatching { directory.deleteRecursively() }
            .onFailure { log("cache clear failed: $it") }
        Unit
    }

    /** Merge two record lists by `seq`, newest kept, oldest dropped at the bound. */
    private fun merge(old: List<JsonElement>, fresh: List<JsonElement>): List<JsonElement> {
        val bySeq = LinkedHashMap<String, JsonElement>()
        for (record in old + fresh) {
            val key = record.toString()
            val seq = runCatching {
                (record as? kotlinx.serialization.json.JsonObject)
                    ?.get("event")
                    ?.let { (it as? kotlinx.serialization.json.JsonObject)?.get("seq") }
                    ?.toString()
            }.getOrNull()
            bySeq[(seq ?: key) + "|" + key] = record
        }
        return bySeq.values.toList().takeLast(MAX_RECORDS)
    }

    private fun write(hostId: String, sessionId: String, snapshot: CachedConversation) {
        val target = fileFor(hostId, sessionId)
        val parent = target.parentFile
            ?: throw IOException("the conversation cache has no parent directory")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("the conversation cache directory could not be created")
        }
        val temporary = File.createTempFile("${target.name}.", ".tmp", parent)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(json.encodeToString(snapshot).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            moveAtomically(temporary, target)
        } finally {
            if (temporary.exists() && !temporary.delete()) {
                log("cache temporary file cleanup failed for $sessionId")
            }
        }
    }

    private fun fileFor(hostId: String, sessionId: String): File =
        File(File(directory, safe(hostId)), safe(sessionId) + ".json")

    private fun safe(value: String): String = value.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private companion object {
        const val TAG = "mizar-notify"
        const val MAX_RECORDS = 400
    }
}

private fun atomicallyMove(source: File, target: File) {
    Files.move(
        source.toPath(),
        target.toPath(),
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING,
    )
}
