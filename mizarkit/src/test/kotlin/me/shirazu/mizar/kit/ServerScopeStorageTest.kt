package me.shirazu.mizar.kit

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ServerScopeStorageTest {
    private fun host(scope: String, token: String) = PairedHost(
        hostId = "same-host",
        hostName = "Studio",
        baseUrl = "https://relay.example/r/ROOM/",
        deviceId = "phone",
        deviceToken = token,
        serverScope = scope,
    )

    @Test
    fun `the same host id can exist in two server scopes`() = runBlocking {
        val official = host("official:user-1", "official-token")
        val selfHosted = host("selfhost:https://relay.example", "self-token")
        val store = InMemoryCredentialStore(listOf(official, selfHosted))

        assertEquals(2, store.loadAll().size)
        assertEquals("official-token", store.loadAll().single { it.serverScope == official.serverScope }.deviceToken)

        store.remove(selfHosted.storageKey)

        assertEquals(listOf(official.storageKey), store.loadAll().map { it.storageKey })
    }

    @Test
    fun `legacy pairing scope is inferred only from a matching origin`() {
        val legacy = host("", "token").copy(serverScope = null)
        val official = ServerSelection.official
        val selfHosted = ServerSelection(
            mode = ServerMode.SELF_HOSTED,
            origin = "https://relay.example",
        )

        assertEquals(
            "official:user-1",
            ServerScope.inferLegacy(
                legacy.copy(baseUrl = "${RelayTier.FREE_BASE_URL}/r/ROOM/"),
                official,
                "user-1",
            ),
        )
        assertEquals("selfhost:https://relay.example", ServerScope.inferLegacy(legacy, selfHosted, null))
        assertEquals(
            null,
            ServerScope.inferLegacy(
                legacy.copy(baseUrl = "https://other.example/r/room/"),
                selfHosted,
                null,
            ),
        )
    }
}
