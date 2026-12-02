package me.shirazu.dshmizar.localagent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelSettingsTest {
    @Test
    fun addressesAndIdsAreStableAndSafeForKeys() {
        assertEquals(
            "https://api.deepseek.com",
            LocalProviderDraft.normalizedBaseURL(" api.deepseek.com/ "),
        )
        assertEquals(
            "custom-my-provider",
            LocalProviderDraft.makeID("My Provider", "https://x.dev", emptySet()),
        )
        assertEquals(
            "custom-openai-2",
            LocalProviderDraft.makeID("OpenAI", "https://x.dev", setOf("custom-openai")),
        )
        assertNull(LocalProviderDraft.normalizedBaseURL("ftp://example.com"))
        assertNull(LocalProviderDraft.normalizedBaseURL("https://user:password@example.com"))
    }

    @Test
    fun theFirstModelBecomesTheDefaultAndDeletingItChoosesTheNextProvider() {
        val empty = LocalKernelConfig(
            providers = emptyList(),
            defaultModel = LocalModelRef("", ""),
        )
        val alpha = LocalProviderDraft(
            name = "Alpha",
            baseURL = "https://alpha.example",
            apiKey = "secret",
            modelIDs = listOf("a1", "a2", "a1"),
        ).provider("alpha")
        val beta = LocalProviderDraft(
            name = "Beta",
            baseURL = "https://beta.example",
            apiKey = "secret",
            modelIDs = listOf("b1"),
        ).provider("beta")

        assertEquals(listOf("a1", "a2"), alpha.models.map { it.id })
        val withAlpha = LocalModelSetup.upserting(alpha, empty)
        assertEquals(LocalModelRef("alpha", "a1"), withAlpha.defaultModel)
        val withBeta = LocalModelSetup.upserting(beta, withAlpha)
        assertEquals("the operator's existing route stays", LocalModelRef("alpha", "a1"), withBeta.defaultModel)
        val removed = LocalModelSetup.removing("alpha", withBeta)
        assertEquals(LocalModelRef("beta", "b1"), removed.defaultModel)
        assertTrue(LocalModelSetup.isUsable(removed))
    }

    @Test
    fun formValidationExplainsEachMissingPart() {
        assertEquals(
            LocalProviderDraft.Problem.MISSING_ADDRESS,
            LocalProviderDraft().validate(),
        )
        assertEquals(
            LocalProviderDraft.Problem.MISSING_KEY,
            LocalProviderDraft(baseURL = "api.example.com", modelIDs = listOf("m")).validate(),
        )
        assertEquals(
            LocalProviderDraft.Problem.MISSING_MODEL,
            LocalProviderDraft(baseURL = "api.example.com", apiKey = "k").validate(),
        )
        assertNull(
            LocalProviderDraft(baseURL = "api.example.com", modelIDs = listOf("m"))
                .validate(requiringKey = false),
        )
    }

    @Test
    fun theModelTestSendsTheActualCredentialAndDecodesBothSupportedShapes() = runBlocking {
        val calls = mutableListOf<Pair<String, String>>()
        val client = ModelListClient { url, key ->
            calls += url to key
            LocalModelHttpResponse(
                200,
                """{"data":[{"id":"model-a"},{"id":"model-b"}]}""",
            )
        }

        val result = client.models("api.example.com/", " real-secret ").getOrThrow()

        assertEquals(listOf("https://api.example.com/models" to "real-secret"), calls)
        assertEquals(listOf("model-a", "model-b"), result)
        assertEquals(
            listOf("llama3:latest"),
            ModelListClient.decodeModelIds("""{"models":[{"name":"llama3:latest"}]}"""),
        )
    }

    @Test
    fun theModelTestDistinguishesRejectedCredentialsFromMissingEndpoints() = runBlocking {
        val unauthorized = ModelListClient { _, _ -> LocalModelHttpResponse(401, "") }
            .models("https://api.example.com", "bad")
        assertEquals(LocalModelListFailure.Unauthorized, unauthorized.exceptionOrNull())

        val missing = ModelListClient { _, _ -> LocalModelHttpResponse(404, "") }
            .models("https://api.example.com", "good")
        assertEquals(LocalModelListFailure.MissingEndpoint, missing.exceptionOrNull())

        val malformed = ModelListClient { _, _ -> LocalModelHttpResponse(200, "not-json") }
            .models("https://api.example.com", "good")
        assertEquals(LocalModelListFailure.Unreadable, malformed.exceptionOrNull())
        assertFalse(malformed.isSuccess)
    }
}
