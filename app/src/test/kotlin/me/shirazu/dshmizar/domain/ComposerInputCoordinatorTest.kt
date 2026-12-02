package me.shirazu.dshmizar.domain

import kotlinx.coroutines.flow.MutableStateFlow
import me.shirazu.dshmizar.ComposerEdit
import me.shirazu.dshmizar.ComposerNotice
import me.shirazu.dshmizar.ComposerScope
import me.shirazu.dshmizar.UiState
import me.shirazu.dshmizar.store.ComposerDraftStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerInputCoordinatorTest {
    private class FakeDrafts : ComposerDraftStore {
        val drafts = mutableMapOf<ComposerScope, String>()
        val pending = mutableMapOf<ComposerScope, String>()

        override fun draft(scope: ComposerScope): String = drafts[scope].orEmpty()

        override fun saveDraft(scope: ComposerScope, text: String) {
            if (text.isBlank()) drafts.remove(scope) else drafts[scope] = text
        }

        override fun pending(scope: ComposerScope): String? = pending[scope]

        override fun savePending(scope: ComposerScope, text: String) {
            if (text.isBlank()) pending.remove(scope) else pending[scope] = text
        }

        override fun clearPending(scope: ComposerScope) {
            pending.remove(scope)
        }
    }

    private class Fixture {
        val scope = ComposerScope("relay", "account", "host", "session")
        val other = ComposerScope("relay", "account", "host", "other")
        val drafts = FakeDrafts()
        val state = MutableStateFlow(UiState())
        val sends = mutableListOf<Triple<String, Boolean, (Boolean) -> Unit>>()
        val coordinator = ComposerInputCoordinator(
            store = FlowStateStore(state),
            drafts = drafts,
            send = { text, steer, result -> sends += Triple(text, steer, result) },
        )

        init {
            coordinator.open(scope)
        }

        val composer get() = state.value.composer
    }

    @Test
    fun `drafts and held prompts are isolated by the full scope`() {
        val f = Fixture()
        f.coordinator.setDraft("for one", 7, 7)
        f.coordinator.open(f.other)
        f.coordinator.setDraft("for another", 11, 11)
        f.coordinator.open(f.scope)

        assertEquals("for one", f.composer.draft)
        assertEquals("for another", f.drafts.draft(f.other))
    }

    @Test
    fun `a successful send clears the field only after acceptance`() {
        val f = Fixture()
        f.coordinator.setDraft("hello", 5, 5)

        f.coordinator.submit(running = false, steerByDefault = false, hasAttachments = false)
        assertEquals("hello", f.composer.draft)

        f.sends.single().third(true)
        assertEquals("", f.composer.draft)
        assertNull(f.drafts.draft(f.scope).takeIf { it.isNotBlank() })
    }

    @Test
    fun `a failed send keeps the draft and says so`() {
        val f = Fixture()
        f.coordinator.setDraft("hello", 5, 5)

        f.coordinator.submit(running = false, steerByDefault = false, hasAttachments = false)
        f.sends.single().third(false)

        assertEquals("hello", f.composer.draft)
        assertEquals(ComposerNotice.SEND_FAILED_KEPT, f.composer.notice)
    }

    @Test
    fun `a running turn holds text instead of queueing it`() {
        val f = Fixture()
        f.coordinator.setDraft("wait for this", 12, 12)

        f.coordinator.submit(running = true, steerByDefault = false, hasAttachments = false)

        assertTrue(f.sends.isEmpty())
        assertEquals("wait for this", f.composer.pending?.text)
        assertEquals("", f.composer.draft)
        assertEquals("wait for this", f.drafts.pending(f.scope))
    }

    @Test
    fun `held prompts append instead of replacing words already committed`() {
        val f = Fixture()
        f.coordinator.setDraft("first", 5, 5)
        f.coordinator.submit(running = true, steerByDefault = false, hasAttachments = false)
        f.coordinator.setDraft("second", 6, 6)
        f.coordinator.submit(running = true, steerByDefault = false, hasAttachments = false)

        assertEquals("first\nsecond", f.composer.pending?.text)
    }

    @Test
    fun `steer remains the explicit running send mode`() {
        val f = Fixture()
        f.coordinator.setDraft("guide it", 8, 8)

        f.coordinator.submit(running = true, steerByDefault = true, hasAttachments = false)

        assertEquals("guide it", f.sends.single().first)
        assertTrue(f.sends.single().second)
    }

    @Test
    fun `a failed held send stays in the bar`() {
        val f = Fixture()
        f.coordinator.setDraft("keep me", 7, 7)
        f.coordinator.submit(running = true, steerByDefault = false, hasAttachments = false)

        f.coordinator.sendPending(running = true)
        f.sends.single().third(false)

        assertEquals("keep me", f.composer.pending?.text)
        assertFalse(f.composer.pendingSending)
        assertEquals(ComposerNotice.PENDING_SEND_FAILED, f.composer.notice)
    }

    @Test
    fun `return puts held words at the caret and delete clears them`() {
        val f = Fixture()
        f.coordinator.setDraft("held", 4, 4)
        f.coordinator.submit(running = true, steerByDefault = false, hasAttachments = false)
        f.coordinator.setDraft("typed", 5, 5)

        f.coordinator.returnPending()
        assertEquals("typed\nheld", f.composer.draft)
        assertEquals(10, f.composer.selectionStart)
        assertNull(f.composer.pending)

        f.coordinator.setDraft("again", 5, 5)
        f.coordinator.submit(running = true, steerByDefault = false, hasAttachments = false)
        f.coordinator.deletePending()
        assertNull(f.composer.pending)
    }

    @Test
    fun `range edits refuse an invalid range and put the caret after a valid one`() {
        val f = Fixture()
        f.coordinator.setDraft("hello world", 11, 11)

        assertFalse(f.coordinator.apply(ComposerEdit(0, 99, "x")))
        assertTrue(f.coordinator.apply(ComposerEdit(6, 11, "there"), focus = true))

        assertEquals("hello there", f.composer.draft)
        assertEquals(11, f.composer.selectionStart)
        assertEquals(1, f.composer.focusRequest)
    }
}
