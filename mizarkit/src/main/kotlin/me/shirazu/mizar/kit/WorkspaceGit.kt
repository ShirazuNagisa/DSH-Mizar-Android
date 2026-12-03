package me.shirazu.mizar.kit

import kotlinx.serialization.Serializable

/** One working tree's net distance from HEAD. */
@Serializable
data class WorkspaceGitStatus(
    val files: Int,
    val additions: Int,
    val deletions: Int,
)

/**
 * The answer to `session.workspaceGit`.
 *
 * A missing `sessionId` reads as empty so a slightly older host can still deliver
 * useful figures. `git == null` means the directory is not a repository.
 */
@Serializable
data class SessionWorkspaceGitResult(
    val sessionId: String = "",
    val git: WorkspaceGitStatus? = null,
)
