package me.shirazu.dshmizar.push

import kotlinx.serialization.Serializable
import me.shirazu.mizar.kit.WIRE_JSON
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The Android push receiver and notification actions can run in different process
 * lifetimes. A file lock plus an atomic replace keeps dedupe and the latest activity
 * projection consistent across those lifetimes.
 */
class PushStateStore internal constructor(private val file: File) {
    fun accept(identity: PushPairIdentity, event: AndroidPushEvent): PushAcceptResult {
        return locked {
            val disk = read()
            val eventKey = eventKey(identity, event.eventId)
            if (eventKey in disk.events) return@locked PushAcceptResult.Duplicate

            val events = (disk.events + eventKey).takeLast(MAX_REMEMBERED_KEYS)
            when (event) {
                is AndroidPushEvent.AlertEvent -> {
                    write(disk.copy(events = events))
                    PushAcceptResult.Accepted(projection = null, projectionChanged = false)
                }

                is AndroidPushEvent.ActivityEvent -> {
                    val current = disk.activities[identity.key]
                    val changed = current == null ||
                        isNewer(
                            revision = event.revision,
                            sentAtMillis = event.sentAtMillis,
                            eventId = event.eventId,
                            than = current,
                        )
                    val activities = if (changed) {
                        disk.activities + (
                            identity.key to StoredActivity(
                                hostId = identity.hostId,
                                deviceId = identity.deviceId,
                                eventId = event.eventId,
                                sentAtMillis = event.sentAtMillis,
                                revision = event.revision,
                                state = event.state.name,
                                title = event.title,
                                startedAtMillis = event.startedAtMillis,
                                sessionId = event.sessionId,
                            )
                        )
                    } else {
                        disk.activities
                    }
                    write(disk.copy(events = events, activities = activities))
                    PushAcceptResult.Accepted(
                        projection = activities[identity.key],
                        projectionChanged = changed,
                    )
                }
            }
        }
    }

    /**
     * Claim an offline notification action before opening a socket.
     *
     * This is deliberately independent of the PendingIntent's one-shot flag: a
     * process can be recreated between the system delivering it and the network
     * answer, and two outcomes for one request must still be impossible.
     */
    fun claimAction(identity: PushPairIdentity, eventId: String, outcome: String): Boolean {
        // The outcome is intentionally not part of the key. Approve and reject are
        // two possible one-shot answers to one event, and a race may choose either,
        // never both.
        return claimOnce(eventKey(identity, "action:$eventId"))
    }

    /** Count a notification tap once, so a repeated launch cannot navigate twice. */
    fun claimNavigation(identity: PushPairIdentity, eventId: String): Boolean {
        return claimOnce(eventKey(identity, "route:$eventId"))
    }

    private fun claimOnce(key: String): Boolean = locked {
        val disk = read()
        if (key in disk.actions) return@locked false
        write(disk.copy(actions = (disk.actions + key).takeLast(MAX_REMEMBERED_KEYS)))
        true
    }

    private fun <T> locked(block: () -> T): T {
        val path = file.canonicalPath
        val processLock = LOCKS.computeIfAbsent(path) { ReentrantLock() }
        return processLock.withLock {
            file.parentFile?.mkdirs()
            RandomAccessFile(file, "rw").use { access ->
                access.channel.use { channel ->
                    channel.lock().use { block() }
                }
            }
        }
    }

    private fun read(): PushStateDisk {
        if (!file.isFile) return PushStateDisk()
        return runCatching {
            WIRE_JSON.decodeFromString(PushStateDisk.serializer(), file.readText())
        }.getOrDefault(PushStateDisk())
    }

    private fun write(disk: PushStateDisk) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeText(WIRE_JSON.encodeToString(PushStateDisk.serializer(), disk))
        if (!temporary.renameTo(file)) {
            file.writeText(temporary.readText())
            temporary.delete()
        }
    }

    private fun eventKey(identity: PushPairIdentity, eventId: String): String =
        "${identity.key}\u0000$eventId"

    private fun isNewer(
        revision: Long,
        sentAtMillis: Long,
        eventId: String,
        than: StoredActivity,
    ): Boolean {
        if (revision != than.revision) return revision > than.revision
        if (sentAtMillis != than.sentAtMillis) return sentAtMillis > than.sentAtMillis
        return eventId > than.eventId
    }

    private companion object {
        const val MAX_REMEMBERED_KEYS = 1_024
        val LOCKS = ConcurrentHashMap<String, ReentrantLock>()
    }
}

sealed interface PushAcceptResult {
    data class Accepted(
        val projection: StoredActivity?,
        val projectionChanged: Boolean,
    ) : PushAcceptResult

    data object Duplicate : PushAcceptResult
}

@Serializable
data class StoredActivity(
    val hostId: String,
    val deviceId: String,
    val eventId: String,
    val sentAtMillis: Long,
    val revision: Long,
    val state: String,
    val title: String? = null,
    val startedAtMillis: Long? = null,
    val sessionId: String? = null,
) {
    val isActive: Boolean get() = state == AndroidPushEvent.ActivityEvent.State.ACTIVE.name
}

@Serializable
private data class PushStateDisk(
    val events: List<String> = emptyList(),
    val actions: List<String> = emptyList(),
    val activities: Map<String, StoredActivity> = emptyMap(),
)
