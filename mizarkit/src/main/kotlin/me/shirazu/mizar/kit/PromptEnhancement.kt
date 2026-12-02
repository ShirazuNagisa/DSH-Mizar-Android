package me.shirazu.mizar.kit

import kotlinx.serialization.Serializable

/** The host's one-shot rewritten draft. */
@Serializable
data class SessionEnhancePromptResult(
    val text: String,
)
