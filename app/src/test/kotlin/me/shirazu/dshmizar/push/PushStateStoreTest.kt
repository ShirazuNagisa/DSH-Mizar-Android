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
    fun `newer activity revisions win even when they arrive late`() {
        val store = store()

        val newest = store.accept(
            identity,
            activity(eventId = "active-20", revision = 20, state = "active"),
        ) as PushAcceptResult.Accepted
        val stale = store.accept(
            identity,
            activity(eventId = "idle-19", revision = 19, state = "idle"),
        ) as PushAcceptResult.Accepted
        val later = store.accept(
            identity,
            activity(eventId = "idle-21", revision = 21, state = "idle"),
        ) as PushAcceptResult.Accepted

        assertTrue(newest.projection?.isActive == true)
        assertFalse(stale.projectionChanged)
        assertTrue(stale.projection?.isActive == true)
        assertTrue(later.projectionChanged)
        assertFalse(later.projection?.isActive == true)
    }

    @Test
    fun `same revision uses sentAt and eventId as deterministic tie breakers`() {
        val store = store()
        store.accept(identity, activity(eventId = "event-a", revision = 4, sentAt = 100))
        val newerAt = store.accept(
            identity,
            activity(eventId = "event-b", revision = 4, sentAt = 101),
        ) as PushAcceptResult.Accepted
        val staleAt = store.accept(
            identity,
            activity(eventId = "event-c", revision = 4, sentAt = 99),
        ) as PushAcceptResult.Accepted

        assertTrue(newerAt.projectionChanged)
        assertEquals("event-b", newerAt.projection?.eventId)
        assertFalse(staleAt.projectionChanged)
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
                val outcome = if (index % 2 == 0) "allowed-once" else "rejected"
                if (store.claimAction(identity, "event-race", outcome)) claims.incrementAndGet()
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
