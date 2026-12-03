package me.shirazu.dshmizar.domain

import me.shirazu.dshmizar.ComposerEdit
import me.shirazu.dshmizar.ComposerInputUiState
import me.shirazu.dshmizar.ComposerDictationPhase
import me.shirazu.dshmizar.ComposerNotice
import me.shirazu.dshmizar.ComposerPendingPrompt
import me.shirazu.dshmizar.ComposerScope
import me.shirazu.dshmizar.LocalEnhancementAvailability
import me.shirazu.dshmizar.store.ComposerDraftStore

/**
 * Owns the text and held prompt of the open session.
 *
 * The field, storage and pending bar all move through this one object. A send only
 * clears its source after the host accepts it, and every asynchronous result is
 * checked against the scope it started under.
 */
internal class ComposerInputCoordinator(
    private val store: StateStore,
    private val drafts: ComposerDraftStore,
    private val send: (text: String, steer: Boolean, onResult: (Boolean) -> Unit) -> Unit,
) {
    fun open(scope: ComposerScope?) {
        val current = store.state.value.composer
        if (scope == null) {
            store.update { it.copy(composer = ComposerInputUiState()) }
            return
        }
        if (scope == current.scope) return
        val draft = drafts.draft(scope)
        val pending = drafts.pending(scope)?.let { ComposerPendingPrompt(scope, it) }
        store.update {
            it.copy(
                composer = ComposerInputUiState(
                    scope = scope,
                    draft = draft,
                    selectionStart = draft.length,
                    selectionEnd = draft.length,
                    pending = pending,
                    localEnhancementAvailability =
                        if (scope == current.scope) {
                            current.localEnhancementAvailability
                        } else {
                            me.shirazu.dshmizar.LocalEnhancementAvailability.UNKNOWN
                        },
                ),
            )
        }
    }

    fun setDraft(text: String, selectionStart: Int, selectionEnd: Int) {
        val current = store.state.value.composer
        val scope = current.scope ?: return
        val kept = text.take(MAX_CHARS)
        val start = selectionStart.coerceIn(0, kept.length)
        val end = selectionEnd.coerceIn(start, kept.length)
        drafts.saveDraft(scope, kept)
        store.update {
            if (it.composer.scope != scope) return@update it
            it.copy(
                composer = it.composer.copy(
                    draft = kept,
                    selectionStart = start,
                    selectionEnd = end,
                    notice = null,
                ),
            )
        }
    }

    /**
     * Replace one range and place the caret after the replacement.
     *
     * Edit from a message uses [replace], while dictation and model suggestions use
     * this range form. An out-of-bounds range is refused instead of clamped.
     */
    fun apply(edit: ComposerEdit, focus: Boolean = false): Boolean {
        val current = store.state.value.composer
        if (!edit.isInBounds(current.draft)) return false
        val next = current.draft.replaceRange(edit.start, edit.end, edit.replacement)
            .take(MAX_CHARS)
        val caret = (edit.start + edit.replacement.length).coerceAtMost(next.length)
        setDraftInternal(
            text = next,
            start = caret,
            end = caret,
            focusRequest = if (focus) current.focusRequest + 1 else current.focusRequest,
        )
        return true
    }

    /** Replace the whole field, as Edit does, and ask it to take focus. */
    fun replace(text: String) {
        val kept = text.take(MAX_CHARS)
        val current = store.state.value.composer
        setDraftInternal(
            text = kept,
            start = kept.length,
            end = kept.length,
            focusRequest = current.focusRequest + 1,
        )
    }

    /** Submit the field, holding a text-only prompt while a turn runs by default. */
    fun submit(running: Boolean, steerByDefault: Boolean, hasAttachments: Boolean) {
        val current = store.state.value.composer
        val scope = current.scope ?: return
        if (current.draft.isBlank() && !hasAttachments) return
        if (running && !steerByDefault && !hasAttachments && current.draft.isNotBlank()) {
            hold(scope, current.draft)
            return
        }
        val text = current.draft
        send(text, running && steerByDefault) { accepted ->
            if (!accepted) {
                showNotice(scope, ComposerNotice.SEND_FAILED_KEPT)
                return@send
            }
            store.update {
                if (it.composer.scope != scope || it.composer.draft != text) return@update it
                drafts.saveDraft(scope, "")
                it.copy(
                    composer = it.composer.copy(
                        draft = "",
                        selectionStart = 0,
                        selectionEnd = 0,
                        notice = null,
                    ),
                )
            }
        }
    }

    /** Send the held prompt with the mode the running state asks for. */
    fun sendPending(running: Boolean) {
        val current = store.state.value.composer
        val pending = current.pending ?: return
        if (current.pendingSending) return
        drafts.savePending(pending.scope, pending.text)
        store.update {
            if (it.composer.pending != pending) return@update it
            it.copy(composer = it.composer.copy(pendingSending = true, notice = null))
        }
        send(pending.text, running) { accepted ->
            store.update {
                if (it.composer.scope != pending.scope || it.composer.pending != pending) {
                    return@update it
                }
                if (accepted) {
                    drafts.clearPending(pending.scope)
                    it.copy(composer = it.composer.copy(pending = null, pendingSending = false))
                } else {
                    it.copy(
                        composer = it.composer.copy(
                            pendingSending = false,
                            notice = ComposerNotice.PENDING_SEND_FAILED,
                        ),
                    )
                }
            }
        }
    }

    /** Put the held words back into the field, after anything already typed. */
    fun returnPending() {
        val current = store.state.value.composer
        val pending = current.pending ?: return
        val joined = when {
            current.draft.isBlank() -> pending.text
            else -> "${current.draft.trimEnd()}\n${pending.text}"
        }.take(MAX_CHARS)
        drafts.saveDraft(pending.scope, joined)
        drafts.clearPending(pending.scope)
        store.update {
            if (it.composer.scope != pending.scope || it.composer.pending != pending) return@update it
            it.copy(
                composer = it.composer.copy(
                    draft = joined,
                    selectionStart = joined.length,
                    selectionEnd = joined.length,
                    focusRequest = it.composer.focusRequest + 1,
                    pending = null,
                    pendingSending = false,
                ),
            )
        }
    }

    fun deletePending() {
        val pending = store.state.value.composer.pending ?: return
        drafts.clearPending(pending.scope)
        store.update {
            if (it.composer.pending != pending) return@update it
            it.copy(composer = it.composer.copy(pending = null, pendingSending = false))
        }
    }

    fun notice(scope: ComposerScope?, value: ComposerNotice?) {
        val current = store.state.value.composer
        if (scope != null && current.scope != scope) return
        store.update { it.copy(composer = it.composer.copy(notice = value)) }
    }

    fun dismissNotice() = notice(null, null)

    fun showNotice(value: ComposerNotice) {
        store.update { it.copy(composer = it.composer.copy(notice = value)) }
    }

    fun setDictationPhase(phase: ComposerDictationPhase) {
        store.update { it.copy(composer = it.composer.copy(dictationPhase = phase)) }
    }

    fun localEnhancementStatus(
        scope: ComposerScope,
        status: LocalEnhancementAvailability,
    ) {
        store.update {
            if (it.composer.scope != scope) return@update it
            it.copy(composer = it.composer.copy(localEnhancementAvailability = status))
        }
    }

    private fun hold(scope: ComposerScope, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val current = store.state.value.composer
        val held = current.pending
            ?.takeIf { it.scope == scope }
            ?.text
            ?.let { "$it\n$trimmed" }
            ?: trimmed
        drafts.clearPending(scope)
        drafts.savePending(scope, held)
        drafts.saveDraft(scope, "")
        store.update {
            if (it.composer.scope != scope) return@update it
            it.copy(
                composer = it.composer.copy(
                    draft = "",
                    selectionStart = 0,
                    selectionEnd = 0,
                    pending = ComposerPendingPrompt(scope, held),
                    pendingSending = false,
                    notice = null,
                ),
            )
        }
    }

    private fun setDraftInternal(
        text: String,
        start: Int,
        end: Int,
        focusRequest: Long,
    ) {
        val scope = store.state.value.composer.scope ?: return
        drafts.saveDraft(scope, text)
        store.update {
            if (it.composer.scope != scope) return@update it
            it.copy(
                composer = it.composer.copy(
                    draft = text,
                    selectionStart = start,
                    selectionEnd = end,
                    focusRequest = focusRequest,
                    notice = null,
                ),
            )
        }
    }

    private fun showNotice(scope: ComposerScope, value: ComposerNotice) = notice(scope, value)

    private companion object {
        const val MAX_CHARS = 20_000
    }
}
