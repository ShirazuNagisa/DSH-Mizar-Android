package me.shirazu.dshmizar.ui.conversation

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellationException
import me.shirazu.dshmizar.LocalEnhancementAvailability
import me.shirazu.dshmizar.domain.HostPromptEnhanceIntent
import me.shirazu.dshmizar.domain.HostPromptEnhancement

/** The narrow local model surface the composer can test with a fake. */
internal interface ComposerLocalModel {
    suspend fun status(): LocalEnhancementAvailability
    suspend fun rewrite(draft: String, intent: HostPromptEnhanceIntent): String
    suspend fun download(): Boolean
    fun close()
}

/**
 * ML Kit GenAI Prompt over Android AICore and Gemini Nano.
 *
 * Every request starts from a fresh client response and contains only the selected
 * draft plus the intent instructions. The result still passes the same anchor,
 * language and size checks as the desktop-model path before it can reach the field.
 */
internal class MlKitComposerLocalModel : ComposerLocalModel {
    private val delegate = lazy(Generation::getClient)
    private val model get() = delegate.value

    override suspend fun status(): LocalEnhancementAvailability =
        statusOf(runCatching { model.checkStatus() }.getOrNull())

    override suspend fun rewrite(draft: String, intent: HostPromptEnhanceIntent): String {
        val request = buildString {
            appendLine(HostPromptEnhancement.instructions(intent))
            appendLine()
            appendLine("Draft:")
            append(draft)
        }
        return model.generateContent(request)
            .candidates
            .firstOrNull()
            ?.text
            .orEmpty()
            .trim()
    }

    override suspend fun download(): Boolean {
        var completed = false
        try {
            model.download().collect { status ->
                when (status) {
                    is DownloadStatus.DownloadCompleted -> completed = true
                    is DownloadStatus.DownloadFailed -> Unit
                    else -> Unit
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return false
        }
        return completed
    }

    override fun close() {
        if (delegate.isInitialized()) delegate.value.close()
    }

    internal companion object {
        fun statusOf(value: Int?): LocalEnhancementAvailability = when (value) {
            FeatureStatus.AVAILABLE -> LocalEnhancementAvailability.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> LocalEnhancementAvailability.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> LocalEnhancementAvailability.DOWNLOADING
            FeatureStatus.UNAVAILABLE -> LocalEnhancementAvailability.UNAVAILABLE
            else -> LocalEnhancementAvailability.UNAVAILABLE
        }
    }
}
