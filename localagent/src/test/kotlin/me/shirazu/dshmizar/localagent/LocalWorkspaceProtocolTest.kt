package me.shirazu.dshmizar.localagent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalWorkspaceProtocolTest {
    @Test
    fun namesFollowTheKernelsFolderRules() {
        assertNull(LocalWorkspaceProtocol.validateName("Project alpha"))
        assertEquals(
            LocalWorkspaceProtocol.Problem.Empty,
            LocalWorkspaceProtocol.validateName("   "),
        )
        assertEquals(
            LocalWorkspaceProtocol.Problem.InvalidCharacters,
            LocalWorkspaceProtocol.validateName("../outside"),
        )
        assertEquals(
            LocalWorkspaceProtocol.Problem.TooLong,
            LocalWorkspaceProtocol.validateName("a".repeat(65)),
        )
    }

    @Test
    fun createSendsTheTrimmedNameAndReadsTheCreatedPath() {
        val payload = LocalWorkspaceProtocol.createPayload("  Project alpha  ")
        assertEquals("Project alpha", payload["name"]!!.jsonPrimitive.content)

        val response = Json.parseToJsonElement(
            """{"workspace":{"workspaceId":"Project alpha","title":"Project alpha","path":"/home/Project alpha","sessionIds":[]}}""",
        )
        assertEquals("/home/Project alpha", LocalWorkspaceProtocol.createdPath(response))
        assertNull(LocalWorkspaceProtocol.createdPath(Json.parseToJsonElement("{}")))
    }
}
