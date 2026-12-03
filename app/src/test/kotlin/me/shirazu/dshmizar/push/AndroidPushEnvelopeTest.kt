package me.shirazu.dshmizar.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidPushEnvelopeTest {

    @Test
    fun `decodes an approval with stable addressing`() {
        val decoded = AndroidPushDecoder.decode(
            mapOf(
                "schema" to ANDROID_PUSH_SCHEMA,
                "type" to "alert",
                "hostId" to "host-1",
                "deviceId" to "device-1",
                "eventId" to "event-1",
                "sentAt" to "1700000000000",
                "revision" to "12",
                "kind" to "approval",
                "title" to "Approval needed",
                "body" to "Run the tests?",
                "sessionId" to "session-1",
                "requestId" to "request-1",
                "unknownField" to "ignored",
            ),
        )

        val event = (decoded as AndroidPushDecode.Decoded).event as AndroidPushEvent.AlertEvent
        assertEquals(AndroidPushEvent.Alert.Kind.APPROVAL, event.kind)
        assertEquals("host-1", event.hostId)
        assertEquals("device-1", event.deviceId)
        assertEquals("event-1", event.eventId)
        assertEquals(12L, event.revision)
        assertEquals("request-1", event.requestId)
        assertNull(event.reason)
    }

    @Test
    fun `decodes idle as an authoritative activity projection event`() {
        val decoded = AndroidPushDecoder.decode(
            activityData(
                state = "idle",
                revision = "9",
                eventId = "idle-9",
            ),
        )

        val event = (decoded as AndroidPushDecode.Decoded).event as AndroidPushEvent.ActivityEvent
        assertEquals(AndroidPushEvent.ActivityEvent.State.IDLE, event.state)
        assertEquals(9L, event.revision)
    }

    @Test
    fun `ignores unknown schemas types and malformed activity revisions`() {
        assertEquals(
            AndroidPushDecode.Ignored,
            AndroidPushDecoder.decode(activityData().plus("schema" to "android-push-v2")),
        )
        assertEquals(
            AndroidPushDecode.Ignored,
            AndroidPushDecoder.decode(activityData().plus("type" to "unknown")),
        )
        assertEquals(
            AndroidPushDecode.Ignored,
            AndroidPushDecoder.decode(activityData().plus("revision" to "not-a-number")),
        )
    }

    @Test
    fun `approval and question ids are required for their kinds`() {
        val approval = alertData(kind = "approval").minus("requestId")
        val question = alertData(kind = "question").minus("callId")

        assertEquals(AndroidPushDecode.Ignored, AndroidPushDecoder.decode(approval))
        assertEquals(AndroidPushDecode.Ignored, AndroidPushDecoder.decode(question))
    }

    @Test
    fun `pairing resolution is scoped by host device and server identity`() {
        val pairing = me.shirazu.mizar.kit.PairedHost(
            hostId = "host-1",
            hostName = "Desk",
            baseUrl = "https://relay.example/r/room",
            deviceId = "device-1",
            deviceToken = "never-a-notification-extra",
        )
        val resolved = PushPairingResolver.resolve(
            hosts = listOf(pairing),
            hostId = "host-1",
            deviceId = "device-1",
        ) as PushPairingResolution.Resolved

        assertEquals("relay:https://relay.example", resolved.identity.server)
        assertEquals("host-1", resolved.identity.hostId)
        assertEquals("device-1", resolved.identity.deviceId)
        assertTrue(resolved.identity.key.contains(resolved.identity.server))
    }

    @Test
    fun `the same relay endpoint has a different push identity per persisted server scope`() {
        val first = me.shirazu.mizar.kit.PairedHost(
            hostId = "host-1",
            hostName = "Desk",
            baseUrl = "https://relay.example/r/room",
            deviceId = "device-1",
            deviceToken = "first",
            serverScope = "official:user-1",
        )
        val second = first.copy(deviceToken = "second", serverScope = "official:user-2")

        assertTrue(first.pushIdentity().key != second.pushIdentity().key)
        assertTrue(first.pushIdentity().server.startsWith("official:user-1@"))
        assertTrue(second.pushIdentity().server.startsWith("official:user-2@"))
    }

    private fun activityData(
        state: String = "active",
        revision: String = "1",
        eventId: String = "event-activity",
    ) = mapOf(
        "schema" to ANDROID_PUSH_SCHEMA,
        "type" to "activity",
        "hostId" to "host-1",
        "deviceId" to "device-1",
        "eventId" to eventId,
        "sentAt" to "1700000000000",
        "revision" to revision,
        "state" to state,
        "title" to "Running tests",
        "startedAt" to "1699999999000",
        "sessionId" to "session-1",
    )

    private fun alertData(kind: String) = mapOf(
        "schema" to ANDROID_PUSH_SCHEMA,
        "type" to "alert",
        "hostId" to "host-1",
        "deviceId" to "device-1",
        "eventId" to "event-alert",
        "sentAt" to "1700000000000",
        "kind" to kind,
        "title" to "Needs attention",
        "body" to "Please respond",
        "requestId" to "request-1",
        "callId" to "call-1",
    )
}
