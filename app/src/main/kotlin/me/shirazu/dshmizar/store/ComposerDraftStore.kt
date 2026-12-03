package me.shirazu.dshmizar.store

import android.content.Context
import me.shirazu.dshmizar.ComposerScope
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** The persistent half of one session's composer. */
interface ComposerDraftStore {
    fun draft(scope: ComposerScope): String
    fun saveDraft(scope: ComposerScope, text: String)
    fun pending(scope: ComposerScope): String?
    fun savePending(scope: ComposerScope, text: String)
    fun clearPending(scope: ComposerScope)
}

/**
 * Plain preferences are enough: a draft is not a credential, and failing to restore
 * it because the keystore is unavailable would be the wrong trade.
 */
class SharedPreferencesComposerDraftStore(context: Context) : ComposerDraftStore {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun draft(scope: ComposerScope): String =
        prefs.getString(key(scope, DRAFT), null).orEmpty()

    override fun saveDraft(scope: ComposerScope, text: String) {
        val kept = text.take(MAX_CHARS)
        prefs.edit().apply {
            if (kept.isBlank()) remove(key(scope, DRAFT))
            else putString(key(scope, DRAFT), kept)
        }.apply()
    }

    override fun pending(scope: ComposerScope): String? =
        prefs.getString(key(scope, PENDING), null)?.takeIf { it.isNotBlank() }

    override fun savePending(scope: ComposerScope, text: String) {
        val kept = text.take(MAX_CHARS)
        prefs.edit().apply {
            if (kept.isBlank()) remove(key(scope, PENDING))
            else putString(key(scope, PENDING), kept)
        }.apply()
    }

    override fun clearPending(scope: ComposerScope) {
        prefs.edit().remove(key(scope, PENDING)).apply()
    }

    private fun key(scope: ComposerScope, kind: String): String =
        "$kind.${scopeDigest(scope)}"

    private fun scopeDigest(scope: ComposerScope): String {
        val identity = listOf(
            scope.serverId,
            scope.accountId,
            scope.hostId,
            scope.sessionId,
        ).joinToString("\u0000") { value -> "${value.length}:$value" }
        return MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private companion object {
        const val FILE = "mizar-composer"
        const val DRAFT = "draft"
        const val PENDING = "pending"
        const val MAX_CHARS = 20_000
    }
}
