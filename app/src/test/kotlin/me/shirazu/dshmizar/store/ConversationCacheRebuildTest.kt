package me.shirazu.dshmizar.store

import kotlinx.coroutines.runBlocking
import me.shirazu.mizar.kit.SessionMessagesResult
import me.shirazu.mizar.kit.jsonInt
import me.shirazu.mizar.kit.jsonObjectOf
import me.shirazu.mizar.kit.jsonString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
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

    @Test
    fun `atomic replacement failure throws and keeps the confirmed old page`() {
        runBlocking {
            val directory = Files.createTempDirectory("conversation-atomic-failure").toFile()
            var failMove = false
            val cache = ConversationCache(
                directory = directory,
                log = {},
                moveAtomically = { source, target ->
                    if (failMove) throw IOException("simulated atomic move failure")
                    Files.move(
                        source.toPath(),
                        target.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                },
            )
            cache.replace("host", "session", page("session", "confirmed-old"))
            failMove = true

            try {
                cache.replace("host", "session", page("session", "unconfirmed-new"))
                fail()
            } catch (_: IOException) {
                // The rebuild caller must see the failed replacement.
            }

            assertEquals("confirmed-old", cacheText(cache, "session"))
            assertTrue(
                "the same-directory temporary file must be cleaned up",
                File(directory, "host").listFiles().orEmpty().none { it.name.endsWith(".tmp") },
            )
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
