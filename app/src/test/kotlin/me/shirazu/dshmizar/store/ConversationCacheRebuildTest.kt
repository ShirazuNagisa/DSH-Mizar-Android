package me.shirazu.dshmizar.store

import kotlinx.coroutines.runBlocking
import me.shirazu.mizar.kit.SessionMessagesResult
import me.shirazu.mizar.kit.jsonInt
import me.shirazu.mizar.kit.jsonObjectOf
import me.shirazu.mizar.kit.jsonString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ConversationCacheRebuildTest {
    @Test
    fun `per-session replacement keeps old content when a later page fails`() {
        runBlocking {
            val directory = Files.createTempDirectory("conversation-rebuild").toFile()
            val cache = ConversationCache(directory) {}
            cache.replace("host", "a", page("a", "old-a"))
            cache.replace("host", "b", page("b", "old-b"))

            // Session A succeeded, then the rebuild stopped before session B. A gets
            // its replacement while B must still be the complete old page.
            cache.replace("host", "a", page("a", "new-a"))

            assertTrue(cache.load("host", "a")?.messages?.records?.single()?.toString()?.contains("new-a") == true)
            assertEquals("old-b", cacheText(cache, "b"))
            directory.deleteRecursively()
        }
    }

    @Test
    fun `confirmed rebuild removes only stale host files`() {
        runBlocking {
            val directory = Files.createTempDirectory("conversation-retain").toFile()
            val cache = ConversationCache(directory) {}
            cache.replace("host", "keep", page("keep", "kept"))
            cache.replace("host", "stale", page("stale", "gone"))
            cache.replace("other", "elsewhere", page("elsewhere", "other-host"))

            cache.retainSessions("host", setOf("keep"))

            assertEquals("kept", cacheText(cache, "keep"))
            assertNull(cache.load("host", "stale"))
            assertEquals("other-host", cacheText(cache, "elsewhere", host = "other"))
            directory.deleteRecursively()
        }
    }

    private suspend fun cacheText(cache: ConversationCache, sessionId: String, host: String = "host"): String? =
        cache.load(host, sessionId)
            ?.messages
            ?.records
            ?.single()
            ?.toString()
            ?.substringAfter("\"text\":\"")
            ?.substringBefore("\"")

    private fun page(sessionId: String, text: String) = SessionMessagesResult(
        sessionId = sessionId,
        records = listOf(
            jsonObjectOf(
                "type" to jsonString("assistant/message"),
                "seq" to jsonInt(1),
                "time" to jsonInt(1),
                "text" to jsonString(text),
            ),
        ),
    )
}
