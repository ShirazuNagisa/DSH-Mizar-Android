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
            null,
            ServerScope.inferLegacy(
                legacy.copy(baseUrl = "${RelayTier.FREE_BASE_URL}/r/ROOM/"),
                official,
            ),
        )
        assertEquals("selfhost:https://relay.example", ServerScope.inferLegacy(legacy, selfHosted))
        assertEquals(
            null,
            ServerScope.inferLegacy(
                legacy.copy(baseUrl = "https://other.example/r/room/"),
                selfHosted,
            ),
        )
        assertEquals(
            null,
            ServerScope.inferLegacy(
                legacy.copy(authority = "desk.local:19390", baseUrl = null),
                official,
            ),
        )
    }

    @Test
    fun `current hosts require an exact canonical server and account scope`() {
        val legacy = host("", "legacy").copy(serverScope = null)
        val first = host("official:user-1", "first")
        val second = host("official:user-2", "second")
        val oldSelfHost = host("selfhost:https://old.example", "old-self")

        assertEquals(
            listOf(first.storageKey),
            ServerScope.currentHosts(
                hosts = listOf(legacy, first, second, oldSelfHost),
                selection = ServerSelection.official,
                accountId = "user-1",
            ).map { it.storageKey },
        )
        assertEquals(
            listOf(second.storageKey),
            ServerScope.currentHosts(
                hosts = listOf(first, second),
                selection = ServerSelection.official,
                accountId = "user-2",
            ).map { it.storageKey },
        )
        assertEquals(
            emptyList<String>(),
            ServerScope.currentHosts(
                hosts = listOf(legacy, first, second),
                selection = ServerSelection.official,
                accountId = null,
            ),
        )
        assertEquals(
            emptyList<String>(),
            ServerScope.currentHosts(
                hosts = listOf(first, oldSelfHost),
                selection = ServerSelection(
                    mode = ServerMode.SELF_HOSTED,
                    origin = "https://relay.example",
                ),
                accountId = "user-1",
            ),
        )
    }

    @Test
    fun `an account desktop binding keeps its storage key while host and device become canonical`() {
        val pending = host("official:user-1", "token").copy(
            hostId = "",
            deviceId = "",
            pairingId = "pairing-1",
            accountDesktopId = "account-desktop-1",
        )
        val bound = pending.copy(hostId = "protocol-host-1", deviceId = "phone-device-1")

        assertEquals("official:user-1|pairing-1", pending.storageKey)
        assertEquals(pending.storageKey, bound.storageKey)
        assertEquals("account-desktop-1", bound.accountDesktopId)
        assertEquals("protocol-host-1", bound.hostId)
        assertEquals("phone-device-1", bound.deviceId)
    }

    @Test
    fun `account desktop and manual pairing reuse one stable identity`() {
        val accountHost = host("official:user-1", "token").copy(
            hostId = "protocol-host-1",
            deviceId = "phone-device-1",
            pairingId = "pairing-account",
            accountDesktopId = "account-desktop-1",
            label = "Studio",
        )
        val manualHost = host("official:user-1", "manual-token").copy(
            hostId = "manual-host-1",
            deviceId = "phone-device-1",
            pairingId = "pairing-manual",
        )
        val hosts = listOf(accountHost, manualHost)

        assertEquals(
            accountHost,
            ServerScope.accountDesktopPairing(hosts, "official:user-1", "account-desktop-1"),
        )
        assertEquals("Studio", ServerScope.accountDesktopPairing(hosts, "official:user-1", "account-desktop-1")?.label)
        assertEquals(
            manualHost,
            ServerScope.manualPairing(hosts, "official:user-1", "manual-host-1", "phone-device-1"),
        )
        assertEquals(
            null,
            ServerScope.accountDesktopPairing(hosts, "official:user-2", "account-desktop-1"),
        )
    }

    @Test
    fun `rebinding an account desktop replaces one record instead of creating a second`() = runBlocking {
        val pending = host("official:user-1", "old-token").copy(
            hostId = "",
            deviceId = "",
            pairingId = "pairing-1",
            accountDesktopId = "account-desktop-1",
        )
        val store = InMemoryCredentialStore(listOf(pending))

        store.save(pending.copy(deviceToken = "minted-again"))
        store.save(pending.copy(hostId = "protocol-host-1", deviceId = "phone-device-1"))

        assertEquals(1, store.loadAll().size)
        assertEquals("protocol-host-1", store.loadAll().single().hostId)
        assertEquals("phone-device-1", store.loadAll().single().deviceId)
    }
}
