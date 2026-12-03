package me.shirazu.mizar.kit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Seven days, from when this phone stored the record rather than when it wrote it. */
const val STASH_RECORD_LIFETIME_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

/** One replay recovered from an offline stash letter. */
@Serializable
data class StashedReplay(
    val hostId: String,
    val sessionId: String,
    val turn: Int,
    val credentialEpoch: String,
    val epochBits: Long,
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val state: Int = 0,
    val interval: Long = 0,
    val textSeq: Long = 0,
    val truncated: Boolean = false,
    val entries: List<StreamEntry> = emptyList(),
    val bundleId: String,
    val createdAt: Long,
    val storedAt: Long,
) {
    val replay: SessionStreamResult
        get() = SessionStreamResult(
            sessionId = sessionId,
            turn = turn,
            state = state,
            interval = interval,
            textSeq = textSeq,
            truncated = truncated,
            entries = entries,
        )

    /**
     * Narration before the answer, using the same reducer as the live stream.
     */
    val processBlocks: List<StreamBlock>
        get() {
            val stream = TurnStream().apply { replace(replay) }
            return stream.blocks.filter { block ->
                block.kind == StreamBlock.Kind.BODY &&
                    !block.isFinal &&
                    block.text.isNotBlank()
            }
        }
}

/** A row inferred from stash, keyed by host and session. */
@Serializable
data class StashIndexEntry(
    val sessionId: String,
    val updatedAt: Double,
    val title: String,
    val storedAt: Long,
)

/** One durable ACK obligation. */
@Serializable
data class StashPendingAck(
    val bundleId: String,
    val pulledAt: Long,
)

/**
 * Everything one atomic stash commit contains.
 *
 * `credentialEpoch` is a writer identity, not decoration: a token rotation
 * makes every older replay and inferred row invisible before it can be merged
 * into the newly paired conversation.
 */
@Serializable
data class StashCacheState(
    val schema: Int = 1,
    val hostId: String,
    val credentialEpoch: String,
    val replays: List<StashedReplay> = emptyList(),
    val sessionIndex: List<StashIndexEntry> = emptyList(),
    val pendingAcks: List<StashPendingAck> = emptyList(),
)

/** The decrypted and unreadable parts of one bounded pull. */
data class StashIngestBatch(
    val bundles: List<StashBundle>,
    val pulledIds: List<String>,
    val knownHostSessionIds: Set<String> = emptySet(),
    val now: Long = System.currentTimeMillis(),
)

/** A non-persistent view of stash over a conversation the host or cache owns. */
data class StashConversationProjection(
    val page: SessionMessagesResult,
    val processByTurn: Map<Int, List<ConversationItem>>,
)

object StashCache {
    const val TITLE_CHARACTER_LIMIT: Int = 80
    private const val MAX_REPLAYS = 2_000
    private const val MAX_INDEX_ROWS = 500
    private const val PENDING_ACK_LIFETIME_MILLIS = 8L * 24 * 60 * 60 * 1000

    /**
     * Merge a pull into one new state value. Persist this value before ACK.
     *
     * Duplicate relay ids are idempotent for the ACK queue. A newer copy of the
     * same `(session, turn)` replaces the older replay. Unknown or unreadable
     * envelopes contribute only their ACK id, exactly as the wire contract says.
     */
    fun merge(
        current: StashCacheState?,
        hostId: String,
        credentialEpoch: String,
        batch: StashIngestBatch,
    ): StashCacheState {
        val cutoff = batch.now - STASH_RECORD_LIFETIME_MILLIS
        val currentForEpoch = current
            ?.takeIf { it.hostId == hostId && it.credentialEpoch == credentialEpoch }
            ?: StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)

        val replayByTurn = currentForEpoch.replays
            .filter { it.storedAt > cutoff }
            .associateBy { it.sessionId to it.turn }
            .toMutableMap()
        val indexById = currentForEpoch.sessionIndex
            .filter { it.storedAt > cutoff }
            .associateBy { it.sessionId }
            .toMutableMap()
        val pending = currentForEpoch.pendingAcks
            .filter { it.pulledAt > batch.now - PENDING_ACK_LIFETIME_MILLIS }
            .associateBy { it.bundleId }
            .toMutableMap()

        for (bundle in batch.bundles) {
            for (turn in bundle.turns) {
                if (turn.sessionId.isBlank() || turn.turn < 0) continue
                val record = StashedReplay(
                    hostId = hostId,
                    sessionId = turn.sessionId,
                    turn = turn.turn,
                    credentialEpoch = credentialEpoch,
                    epochBits = bundle.epoch,
                    startedAt = turn.startedAt,
                    endedAt = turn.endedAt,
                    state = turn.state,
                    interval = turn.interval,
                    textSeq = turn.textSeq,
                    truncated = turn.truncated,
                    entries = turn.entries,
                    bundleId = bundle.bundleId,
                    createdAt = bundle.createdAt,
                    storedAt = batch.now,
                )
                val key = turn.sessionId to turn.turn
                val previous = replayByTurn[key]
                if (previous == null ||
                    record.createdAt > previous.createdAt ||
                    (record.createdAt == previous.createdAt && record.storedAt >= previous.storedAt)
                ) {
                    replayByTurn[key] = record
                }

                if (turn.endedAt > 0 &&
                    turn.sessionId !in batch.knownHostSessionIds &&
                    !turn.bodyText.isNullOrBlank()
                ) {
                    val title = titleFrom(turn.bodyText.orEmpty())
                    val previousIndex = indexById[turn.sessionId]
                    if (previousIndex == null || previousIndex.updatedAt <= turn.endedAt.toDouble()) {
                        indexById[turn.sessionId] = StashIndexEntry(
                            sessionId = turn.sessionId,
                            updatedAt = turn.endedAt.toDouble(),
                            title = title,
                            storedAt = batch.now,
                        )
                    }
                }
            }
        }

        for (id in batch.pulledIds) {
            if (id.isNotBlank()) pending[id] = StashPendingAck(id, batch.now)
        }

        return StashCacheState(
            hostId = hostId,
            credentialEpoch = credentialEpoch,
            replays = replayByTurn.values
                .sortedWith(compareBy<StashedReplay>({ it.sessionId }, { it.turn }))
                .takeLast(MAX_REPLAYS),
            sessionIndex = indexById.values
                .sortedBy { it.updatedAt }
                .takeLast(MAX_INDEX_ROWS),
            pendingAcks = pending.values.sortedBy { it.pulledAt },
        )
    }

    /** Drop inferred rows once the host lists them. */
    fun pruneIndex(state: StashCacheState, knownHostSessionIds: Set<String>): StashCacheState =
        state.copy(sessionIndex = state.sessionIndex.filterNot { it.sessionId in knownHostSessionIds })

    /** All inferred rows still inside the relay's seven-day window. */
    fun indexRows(state: StashCacheState, now: Long = System.currentTimeMillis()): List<StashIndexEntry> =
        state.sessionIndex.filter { it.storedAt > now - STASH_RECORD_LIFETIME_MILLIS }

    /** The list the sidebar may draw: host rows plus inferred ids the host did not list. */
    fun mergedSessions(
        hostRows: List<SessionRow>,
        state: StashCacheState,
        now: Long = System.currentTimeMillis(),
    ): List<SessionRow> {
        val known = hostRows.mapTo(HashSet()) { it.sessionId }
        val inferred = indexRows(state, now)
            .filterNot { it.sessionId in known }
            .map { entry ->
                SessionRow(
                    sessionId = entry.sessionId,
                    updatedAt = entry.updatedAt,
                    running = false,
                    blank = false,
                    agentAvailable = true,
                    cwd = null,
                    origin = "stash",
                )
            }
        return (hostRows + inferred).sortedByDescending { it.updatedAt }
    }

    /** Inferred rows without a need to reconstruct the host's rows first. */
    fun overlays(state: StashCacheState, now: Long = System.currentTimeMillis()): List<StashIndexEntry> =
        indexRows(state, now)

    /**
     * A host-like page containing only turns that current history does not have.
     *
     * This is not written into the normal conversation cache. It is projected
     * when a screen opens, so a cache rebuild or a later authoritative host page
     * can replace it without ever reviving a stale copy.
     */
    fun restoredPage(
        state: StashCacheState,
        sessionId: String,
        existingTurns: Set<Int>,
        now: Long = System.currentTimeMillis(),
    ): SessionMessagesResult {
        val records = state.replays
            .asSequence()
            .filter { it.sessionId == sessionId && it.storedAt > now - STASH_RECORD_LIFETIME_MILLIS }
            .filter { it.turn !in existingTurns }
            .filter { it.endedAt > 0 }
            .sortedBy { it.turn }
            .mapNotNull { record ->
                val body = record.entries
                    .lastOrNull { it.isFinal }
                    ?.let { final ->
                        record.entries
                            .filter { it.interval == final.interval }
                            .joinToString(separator = "") { it.text }
                    }
                    ?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                tripleOfStashRecords(record, body)
            }
            .flatMap { it }
            .toList()
        return SessionMessagesResult(
            sessionId = sessionId,
            records = records,
        )
    }

    /** Process blocks for turns history already has. */
    fun processItems(
        state: StashCacheState,
        sessionId: String,
        existingTurns: Set<Int>,
        now: Long = System.currentTimeMillis(),
    ): List<ConversationItem> = state.replays
        .asSequence()
        .filter {
            it.sessionId == sessionId &&
                it.turn in existingTurns &&
                it.storedAt > now - STASH_RECORD_LIFETIME_MILLIS
        }
        .flatMap { record ->
            record.processBlocks.mapIndexed { index, block ->
                ConversationItem.Activity(
                    id = "stash-process-${record.turn}-${block.id}-$index",
                    label = block.text,
                    atMillis = record.startedAt.takeIf { it > 0 } ?: record.endedAt.takeIf { it > 0 },
                )
            }.asSequence()
        }
        .toList()

    fun projection(
        state: StashCacheState,
        sessionId: String,
        existingTurns: Set<Int>,
        now: Long = System.currentTimeMillis(),
    ): StashConversationProjection = StashConversationProjection(
        page = restoredPage(state, sessionId, existingTurns, now),
        processByTurn = existingTurns.associateWith { turn ->
            processItems(state, sessionId, setOf(turn), now)
        },
    )

    /** A stable title from the answer's first non-empty line. */
    fun titleFrom(body: String): String {
        val trimmed = body.trim()
        val first = trimmed.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() } ?: trimmed
        return if (first.length <= TITLE_CHARACTER_LIMIT) first else first.take(TITLE_CHARACTER_LIMIT)
    }

    private fun tripleOfStashRecords(record: StashedReplay, body: String): List<kotlinx.serialization.json.JsonElement> {
        // Negative positions keep these partitions away from the host's real log
        // positions. The merge is by turn as well, so a later authoritative copy
        // removes the inferred one.
        val base = -2_000_000_000 + record.turn.coerceAtMost(200_000_000) * 3
        val start = buildJsonObject {
            put("type", JsonPrimitive("event"))
            put(
                "event",
                buildJsonObject {
                    put("type", JsonPrimitive("turn/start"))
                    put("seq", JsonPrimitive(base))
                    put("time", JsonPrimitive(record.startedAt))
                    put("data", buildJsonObject { put("turn", JsonPrimitive(record.turn)) })
                },
            )
        }
        val message = buildJsonObject {
            put("type", JsonPrimitive("event"))
            put(
                "event",
                buildJsonObject {
                    put("type", JsonPrimitive("assistant/message"))
                    put("seq", JsonPrimitive(base + 1))
                    put("time", JsonPrimitive(record.endedAt))
                    put(
                        "data",
                        buildJsonObject {
                            put("turn", JsonPrimitive(record.turn))
                            put(
                                "message",
                                buildJsonObject {
                                    put("role", JsonPrimitive("assistant"))
                                    put(
                                        "content",
                                        JsonArray(
                                            listOf(
                                                buildJsonObject {
                                                    put("type", JsonPrimitive("text"))
                                                    put("text", JsonPrimitive(body))
                                                },
                                            ),
                                        ),
                                    )
                                    put("source", buildJsonObject { put("kind", JsonPrimitive("model")) })
                                },
                            )
                        },
                    )
                },
            )
        }
        val end = buildJsonObject {
            put("type", JsonPrimitive("event"))
            put(
                "event",
                buildJsonObject {
                    put("type", JsonPrimitive("turn/end"))
                    put("seq", JsonPrimitive(base + 2))
                    put("time", JsonPrimitive(record.endedAt))
                    put(
                        "data",
                        buildJsonObject {
                            put("turn", JsonPrimitive(record.turn))
                            put(
                                "reason",
                                buildJsonObject { put("kind", JsonPrimitive("completed")) },
                            )
                        },
                    )
                },
            )
        }
        return listOf(start, message, end)
    }
}

/**
 * One host's stash state in one file.
 *
 * A commit writes and syncs a temporary file, then atomically replaces the old
 * state. Callers may ACK only after [ingest] returns. If the process dies after
 * that ACK and before [acknowledge], repeating the ACK is harmless.
 */
interface StashPersistence {
    suspend fun load(hostId: String, credentialEpoch: String): StashCacheState
    suspend fun ingest(hostId: String, credentialEpoch: String, batch: StashIngestBatch): StashCacheState
    suspend fun pruneIndex(
        hostId: String,
        credentialEpoch: String,
        knownHostSessionIds: Set<String>,
    ): StashCacheState
    suspend fun pendingAckIds(hostId: String, credentialEpoch: String): List<String>
    suspend fun acknowledge(
        hostId: String,
        credentialEpoch: String,
        bundleIds: Collection<String>,
    ): StashCacheState
    suspend fun remove(hostId: String)
}

class StashFileStore(private val directory: File) : StashPersistence {
    private val mutex = Mutex()

    override suspend fun load(hostId: String, credentialEpoch: String): StashCacheState = mutex.withLock {
        read(hostId, credentialEpoch)
    }

    override suspend fun ingest(
        hostId: String,
        credentialEpoch: String,
        batch: StashIngestBatch,
    ): StashCacheState = mutex.withLock {
        val next = StashCache.merge(
            current = read(hostId, credentialEpoch),
            hostId = hostId,
            credentialEpoch = credentialEpoch,
            batch = batch,
        )
        write(next)
        next
    }

    override suspend fun pruneIndex(
        hostId: String,
        credentialEpoch: String,
        knownHostSessionIds: Set<String>,
    ): StashCacheState = mutex.withLock {
        val current = read(hostId, credentialEpoch)
        val next = StashCache.pruneIndex(current, knownHostSessionIds)
        if (next != current) write(next)
        next
    }

    override suspend fun pendingAckIds(hostId: String, credentialEpoch: String): List<String> = mutex.withLock {
        read(hostId, credentialEpoch).pendingAcks.map { it.bundleId }
    }

    override suspend fun acknowledge(
        hostId: String,
        credentialEpoch: String,
        bundleIds: Collection<String>,
    ): StashCacheState = mutex.withLock {
        val ids = bundleIds.toSet()
        val current = read(hostId, credentialEpoch)
        val next = current.copy(pendingAcks = current.pendingAcks.filterNot { it.bundleId in ids })
        if (next != current) write(next)
        next
    }

    override suspend fun remove(hostId: String) = withContext(Dispatchers.IO) {
        mutex.withLock { fileFor(hostId).delete() }
        Unit
    }

    /** Move a verified legacy host namespace before its first scoped stash read. */
    suspend fun move(hostId: String, storageKey: String) = withContext(Dispatchers.IO) {
        if (hostId == storageKey) return@withContext
        mutex.withLock {
            directory.mkdirs()
            val source = fileFor(hostId)
            if (!source.isFile) return@withLock
            val moved = runCatching {
                WIRE_JSON.decodeFromString(StashCacheState.serializer(), source.readText())
                    .copy(hostId = storageKey)
            }.getOrNull() ?: return@withLock
            write(moved)
            source.delete()
        }
    }

    private suspend fun read(hostId: String, credentialEpoch: String): StashCacheState = withContext(Dispatchers.IO) {
        val file = fileFor(hostId)
        if (!file.isFile) return@withContext StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)
        val stored = runCatching {
            WIRE_JSON.decodeFromString(StashCacheState.serializer(), file.readText())
        }.getOrNull() ?: return@withContext StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)
        if (stored.hostId != hostId || stored.credentialEpoch != credentialEpoch || stored.schema != 1) {
            StashCacheState(hostId = hostId, credentialEpoch = credentialEpoch)
        } else {
            stored.copy(
                replays = stored.replays.filter { it.credentialEpoch == credentialEpoch },
            )
        }
    }

    private suspend fun write(state: StashCacheState) = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val target = fileFor(state.hostId)
        val temporary = File.createTempFile("${target.name}.", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(WIRE_JSON.encodeToString(StashCacheState.serializer(), state).toByteArray())
                output.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

    private fun fileFor(hostId: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(hostId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(directory, "$digest.json")
    }
}
