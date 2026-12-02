package me.shirazu.mizar.kit

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private class RelayTransport(private val answer: (HttpRequest) -> HttpResponse) : HttpTransport {
    val requests = mutableListOf<HttpRequest>()
    override suspend fun send(request: HttpRequest): HttpResponse {
        requests += request
        return answer(request)
    }
}

class ServerProbeTest {
    private val selection = ServerSelection(
        mode = ServerMode.SELF_HOSTED,
        origin = "relay.example.com",
        pin = "K7QP-3M2X",
    )

    @Test
    fun `health is checked before pin and pin goes only to the directory`() = runBlocking {
        val transport = RelayTransport { request ->
            when (request.url.substringAfter("relay.example.com")) {
                "/healthz" -> HttpResponse(
                    200,
                    """{"product":"dsh-mizar-relay","version":1,"pinRequired":true}""",
                )
                "/selfhost/v1/desktops" -> HttpResponse(200, """{"desktops":[]}""")
                else -> error("unexpected ${request.url}")
            }
        }
        val health = ServerProbe.check(selection, transport)
        assertTrue(health.requiresPin)
        assertEquals(2, transport.requests.size)
        assertFalse(transport.requests[0].headers.containsKey("x-mizar-server-pin"))
        assertEquals("K7QP-3M2X", transport.requests[1].headers["x-mizar-server-pin"])
    }

    @Test
    fun `pin failures and rate limits remain distinguishable`() = runBlocking {
        for ((status, code) in listOf(401 to "PIN_REQUIRED", 403 to "PIN_INVALID", 429 to "RATE_LIMITED")) {
            val transport = RelayTransport {
                if (it.url.endsWith("/healthz")) {
                    HttpResponse(200, """{"product":"dsh-mizar-relay","version":1,"pinRequired":true}""")
                } else {
                    HttpResponse(status, "")
                }
            }
            val error = assertThrows(ServerProbeError::class.java) {
                runBlocking { ServerProbe.check(selection, transport) }
            }
            assertEquals(code, error.code)
        }
    }

    @Test
    fun `wrong product malformed health and old protocol do not pass`() = runBlocking {
        for ((body, code) in listOf(
            """{"product":"nginx","version":1}""" to "NOT_RELAY",
            """not-json""" to "NOT_RELAY",
            """{"product":"dsh-mizar-relay","version":0}""" to "PROTOCOL_TOO_OLD",
        )) {
            val transport = RelayTransport { HttpResponse(200, body) }
            val error = assertThrows(ServerProbeError::class.java) {
                runBlocking { ServerProbe.check(selection, transport) }
            }
            assertEquals(code, error.code)
        }
    }

    @Test
    fun `directory reads rooms and ignores unscoped stale fields`() = runBlocking {
        val transport = RelayTransport {
            HttpResponse(
                200,
                """{"desktops":[{"room":"ROOM1","deviceId":"d1","name":"Studio","platform":"windows","onlineSince":7,"extra":true}]}""",
            )
        }
        val list = SelfHostedDirectoryClient(selection, transport).list()
        assertEquals(1, list.size)
        assertEquals("ROOM1", list.single().room)
        assertEquals("Studio", list.single().name)
    }
}
