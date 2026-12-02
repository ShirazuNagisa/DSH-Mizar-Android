package me.shirazu.dshmizar

/**
 * One session's input scope.
 *
 * A session id is not unique across relays or accounts. Keeping all four values in
 * the key prevents a draft from one server, account or computer appearing under a
 * session that happens to reuse its id.
 */
data class ComposerScope(
    val serverId: String,
    val accountId: String,
    val hostId: String,
    val sessionId: String,
)

/** A text waiting above the field while its session is running. */
data class ComposerPendingPrompt(
    val scope: ComposerScope,
    val text: String,
)

/** One replacement in the field, used by dictation and prompt enhancement. */
data class ComposerEdit(
    val start: Int,
    val end: Int,
    val replacement: String,
) {
    fun isInBounds(text: String): Boolean =
        start in 0..text.length &&
            end in start..text.length
}

enum class ComposerNotice {
    SEND_FAILED_KEPT,
    PENDING_SEND_FAILED,
    DICTATION_NEEDS_PERMISSION,
    DICTATION_UNAVAILABLE,
    DICTATION_LANGUAGE_UNAVAILABLE,
    DICTATION_EMPTY,
    DICTATION_FAILED,
    ENHANCEMENT_UNAVAILABLE,
    ENHANCEMENT_FAILED_KEPT,
}

enum class ComposerDictationPhase {
    IDLE,
    PREPARING,
    LISTENING,
}

enum class LocalEnhancementAvailability {
    UNKNOWN,
    CHECKING,
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
}

enum class ComposerEnhancementPhase {
    IDLE,
    RUNNING,
}

enum class ComposerEnhancementSource {
    ON_DEVICE,
    HOST,
}

/** Input state that belongs to the open session, never to the app as a whole. */
data class ComposerInputUiState(
    val scope: ComposerScope? = null,
    val draft: String = "",
    val selectionStart: Int = 0,
    val selectionEnd: Int = 0,
    val focusRequest: Long = 0,
    val pending: ComposerPendingPrompt? = null,
    val pendingSending: Boolean = false,
    val notice: ComposerNotice? = null,
    val dictationPhase: ComposerDictationPhase = ComposerDictationPhase.IDLE,
    val localEnhancementAvailability: LocalEnhancementAvailability =
        LocalEnhancementAvailability.UNKNOWN,
    val enhancementPhase: ComposerEnhancementPhase = ComposerEnhancementPhase.IDLE,
    val enhancementSource: ComposerEnhancementSource? = null,
)
