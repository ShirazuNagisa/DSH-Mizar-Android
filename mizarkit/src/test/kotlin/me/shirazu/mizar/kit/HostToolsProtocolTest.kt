package me.shirazu.mizar.kit

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HostToolsProtocolTest {

    private fun connection(socket: FakeSocket): MizarConnection = MizarConnection(
        MizarConnection.Configuration(
            authority = "localhost:1234",
            token = "device-token",
            requestTimeoutMillis = 5_000,
        ),
    ) { socket }

    private val answeredRequests = java.util.IdentityHashMap<FakeSocket, Int>()

    private suspend fun nextRequest(socket: FakeSocket): String {
        val expected = (answeredRequests[socket] ?: 0) + 1
        withTimeout(3_000) { while (socket.requestIds().size < expected) delay(5) }
        answeredRequests[socket] = expected
        return socket.requestIds()[expected - 1]
    }

    private suspend fun <T> answered(
        socket: FakeSocket,
        result: String,
        call: suspend () -> T,
    ): T = coroutineScope {
        val pending = async { call() }
        val id = nextRequest(socket)
        socket.deliver(okFrame(id, WIRE_JSON.parseToJsonElement(result)))
        pending.await()
    }

    private suspend fun <T> refused(
        socket: FakeSocket,
        code: String,
        call: suspend () -> T,
    ): T = coroutineScope {
        val pending = async { call() }
        val id = nextRequest(socket)
        socket.deliver(errorFrame(code, id = id))
        pending.await()
    }

    private fun lastPayload(socket: FakeSocket): JsonObject? =
        (WIRE_JSON.parseToJsonElement(socket.sent.last()) as JsonObject)["payload"] as? JsonObject

    @Test
    fun `goal plan decodes partial fields and maps unknown states safely`() = runBlocking {
        val socket = FakeSocket()
        val connection = connection(socket)
        try {
            connection.connect()
            val frame = answered(
                socket,
                """
                {
                  "sessionId":"dsh:abc",
                  "goal":{"id":"g1","objective":"Ship it","phase":"future-phase"},
                  "plan":{"steps":[
                    {"content":"Read","status":"completed"},
                    {"content":"Write","status":"future-status"}
                  ]}
                }
                """.trimIndent(),
            ) { connection.goalPlan("dsh:abc") }!!

            assertEquals("dsh:abc", lastPayload(socket)?.get("sessionId")?.jsonPrimitive?.content)
            assertEquals("Ship it", frame.goal?.objective)
            assertEquals(SessionGoalPhase.ACTIVE, frame.goal?.normalizedPhase)
            assertEquals(SessionPlanStepStatus.COMPLETED, frame.plan?.steps?.get(0)?.normalizedStatus)
            assertEquals(SessionPlanStepStatus.PENDING, frame.plan?.steps?.get(1)?.normalizedStatus)
            assertEquals(1, frame.plan?.completedCount)
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `workspace git preserves no-repository as null`() = runBlocking {
        val socket = FakeSocket()
        val connection = connection(socket)
        try {
            connection.connect()
            val result = answered(
                socket,
                """{"sessionId":"s1","git":{"files":3,"additions":42,"deletions":7}}""",
            ) { connection.workspaceGit("s1") }!!
            assertEquals("s1", lastPayload(socket)?.get("sessionId")?.jsonPrimitive?.content)
            assertEquals(WorkspaceGitStatus(3, 42, 7), result.git)

            val none = answered(
                socket,
                """{"sessionId":"s1","git":null}""",
            ) { connection.workspaceGit("s1") }!!
            assertNull(none.git)
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `skill catalog sends fingerprints and decodes an additive delta`() = runBlocking {
        val socket = FakeSocket()
        val connection = connection(socket)
        try {
            connection.connect()
            val delta = answered(
                socket,
                """
                {
                  "skills":[{"id":"review","name":"review","description":"Review code",
                    "fingerprint":"abc","engine":"codex"}],
                  "removed":["old"],
                  "complete":true,
                  "scannedAt":1767225600000,
                  "engines":[{"id":"codex","count":1}]
                }
                """.trimIndent(),
            ) {
                connection.skillCatalog(
                    known = listOf(AgentSkillFingerprint("held", "123")),
                    maxSkills = 500,
                )
            }!!

            val payload = lastPayload(socket)!!
            val known = payload["known"]!!.jsonArray.single().jsonObject
            assertEquals("held", known["id"]?.jsonPrimitive?.content)
            assertEquals("123", known["fingerprint"]?.jsonPrimitive?.content)
            assertEquals(500, payload["maxSkills"]?.jsonPrimitive?.content?.toInt())
            assertEquals("review", delta.skills.single().id)
            assertTrue(delta.complete)
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `enhance prompt carries the explicit model and returns text`() = runBlocking {
        val socket = FakeSocket()
        val connection = connection(socket)
        try {
            connection.connect()
            val text = answered(
                socket,
                """{"text":"Could you fix this?"}""",
            ) {
                connection.enhancePrompt(
                    sessionId = "s1",
                    provider = "deepseek",
                    model = "chat",
                    system = "Rewrite",
                    draft = "hey fix this",
                    maxTokens = 512,
                )
            }

            val payload = lastPayload(socket)!!
            assertEquals("deepseek", payload["provider"]?.jsonPrimitive?.content)
            assertEquals("chat", payload["model"]?.jsonPrimitive?.content)
            assertEquals("512", payload["maxTokens"]?.jsonPrimitive?.content)
            assertEquals("Could you fix this?", text)
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `host tools are hidden on an older host that says not implemented`() = runBlocking {
        val socket = FakeSocket()
        val connection = connection(socket)
        try {
            connection.connect()
            assertNull(refused(socket, "NOT_IMPLEMENTED") { connection.goalPlan("s1") })
            assertNull(refused(socket, "NOT_IMPLEMENTED") { connection.workspaceGit("s1") })
            assertNull(refused(socket, "NOT_IMPLEMENTED") { connection.skillCatalog(emptyList()) })
            assertNull(
                refused(socket, "NOT_IMPLEMENTED") {
                    connection.enhancePrompt("s1", "p", "m", "s", "d")
                },
            )
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `an incomplete skill scan never removes cached skills`() {
        val held = AgentSkillCatalog(
            hostId = "h1",
            scannedAt = 1,
            complete = true,
            skills = listOf(
                AgentSkill("a", fingerprint = "a1"),
                AgentSkill("b", fingerprint = "b1"),
            ),
        )
        val result = AgentSkillMerge.merge(
            held,
            AgentSkillDelta(
                skills = listOf(AgentSkill("a", fingerprint = "a2")),
                removed = listOf("b"),
                complete = false,
                scannedAt = 2,
            ),
        )

        assertFalse(result.catalog.complete)
        assertEquals(listOf("a", "b"), result.catalog.skills.map { it.id })
        assertEquals("a2", result.catalog.skills.first().fingerprint)
        assertTrue(result.changed)
    }
}
