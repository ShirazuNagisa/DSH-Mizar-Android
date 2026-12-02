package me.shirazu.dshmizar.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PushStateStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val stateFile by lazy { temporaryFolder.newFile("push-state.json") }

    private val identity = PushPairIdentity(
        server = "relay:https://relay.example",
        hostId = "host-1",
        deviceId = "device-1",
    )

    @Test
    fun `duplicate events are accepted once`() {
        val store = store()
        val event = alert(eventId = "event-1")

        assertTrue(store.accept(identity, event) is PushAcceptResult.Accepted)
        assertEquals(PushAcceptResult.Duplicate, store.accept(identity, event))
    }

    @Test
    fun `host restart revision reset cannot hide a newer activity timestamp`() {
        val store = store()

        val beforeRestart = store.accept(
            identity,
            activity(eventId = "active-high-rev", revision = 20, state = "active", sentAt = 200),
        ) as PushAcceptResult.Accepted
        val afterRestart = store.accept(
            identity,
            activity(eventId = "idle-low-rev", revision = 0, state = "idle", sentAt = 201),
        ) as PushAcceptResult.Accepted

        assertTrue(beforeRestart.projection?.isActive == true)
        assertTrue(afterRestart.projectionChanged)
        assertFalse(afterRestart.projection?.isActive == true)
    }

    @Test
    fun `relay semantic ordering is sentAt then revision at the same millisecond`() {
        val store = store()
        store.accept(identity, activity(eventId = "event-a", revision = 4, sentAt = 100))
        val sameMillisNewerRevision = store.accept(
            identity,
            activity(eventId = "event-b", revision = 5, sentAt = 100),
        ) as PushAcceptResult.Accepted
        val sameAuthorityConflict = store.accept(
            identity,
            activity(eventId = "event-c", revision = 5, sentAt = 100),
        ) as PushAcceptResult.Accepted

        assertTrue(sameMillisNewerRevision.projectionChanged)
        assertEquals("event-b", sameMillisNewerRevision.projection?.eventId)
        assertFalse("the first event at equal authority stays in place", sameAuthorityConflict.projectionChanged)
        assertEquals("event-b", sameAuthorityConflict.projection?.eventId)
    }

    @Test
    fun `concurrent approve and reject can claim exactly one outcome`() {
        val store = store()
        val workers = 24
        val ready = CountDownLatch(workers)
        val start = CountDownLatch(1)
        val claims = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(workers)

        repeat(workers) { index ->
            pool.submit {
                ready.countDown()
                start.await()
                if (store.claimAction(identity, "event-race")) claims.incrementAndGet()
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))

        assertEquals("exactly one outcome may win", 1, claims.get())
    }

    @Test
    fun `navigation is idempotent across fresh store instances`() {
        assertTrue(store().claimNavigation(identity, "event-route"))
        assertFalse(store().claimNavigation(identity, "event-route"))
    }

    @Test
    fun `two instances racing a restart dedupe one event`() {
        val first = store()
        val second = store()
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val accepted = AtomicInteger(0)

        listOf(first, second).forEach { store ->
            pool.submit {
                ready.countDown()
                start.await()
                if (store.accept(identity, alert("event-two-instances")) is PushAcceptResult.Accepted) {
                    accepted.incrementAndGet()
                }
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))

        assertEquals(1, accepted.get())
    }

    @Test
    fun `a released action can be retried`() {
        val store = store()
        assertTrue(store.claimAction(identity, "event-action"))
        store.releaseAction(identity, "event-action")
        assertTrue(store().claimAction(identity, "event-action"))
    }

    private fun store() = PushStateStore(stateFile)

    private fun alert(eventId: String) = AndroidPushEvent.AlertEvent(
        hostId = identity.hostId,
        deviceId = identity.deviceId,
        eventId = eventId,
        sentAtMillis = 100,
        revision = null,
        kind = AndroidPushEvent.Alert.Kind.TURN_COMPLETE,
        title = "Done",
        body = "The turn finished",
        sessionId = "session-1",
        requestId = null,
        callId = null,
        reason = AndroidPushEvent.Alert.TurnReason.COMPLETED,
    )

    private fun activity(
        eventId: String,
        revision: Long,
        state: String = "active",
        sentAt: Long = 1_000,
    ) = AndroidPushEvent.ActivityEvent(
        hostId = identity.hostId,
        deviceId = identity.deviceId,
        eventId = eventId,
        sentAtMillis = sentAt,
        revision = revision,
        state = if (state == "active") {
            AndroidPushEvent.ActivityEvent.State.ACTIVE
        } else {
            AndroidPushEvent.ActivityEvent.State.IDLE
        },
        title = "Running",
        startedAtMillis = 900,
        sessionId = "session-1",
    )
}
