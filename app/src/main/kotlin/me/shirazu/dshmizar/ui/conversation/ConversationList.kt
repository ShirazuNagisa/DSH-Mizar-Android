package me.shirazu.dshmizar.ui.conversation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.shirazu.dshmizar.ui.design.mizarPerform
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.UiState
import me.shirazu.dshmizar.domain.LiveTurnView
import me.shirazu.dshmizar.ui.Format
import me.shirazu.dshmizar.ui.MizarColors
import me.shirazu.dshmizar.ui.design.Corner
import me.shirazu.dshmizar.ui.design.LocalReduceMotion
import me.shirazu.dshmizar.ui.design.Motion
import me.shirazu.dshmizar.ui.design.Space
import me.shirazu.dshmizar.ui.design.TwinStar
import me.shirazu.dshmizar.ui.design.glassCapsule
import me.shirazu.dshmizar.ui.design.pressable
import me.shirazu.dshmizar.ui.design.shapedClickable
import me.shirazu.mizar.kit.ConversationItem
import me.shirazu.mizar.kit.ConversationTurn
import kotlinx.coroutines.delay

/**
 * What was said, and how long the agent took over it -- ported from iOS
 * `Views/ConversationView.swift`.
 *
 * A turn is drawn, not folded. The host sends a *summary* of each turn with the
 * per-step narration left out, so there is nothing to expand: the row says how
 * it went and the answer sits under it. A failed turn gets the most prominent
 * treatment of anything here.
 */
@Composable
internal fun ConversationList(
    state: UiState,
    listState: LazyListState,
    now: Long,
    onLoadOlder: () -> Unit,
    onCopy: (String) -> Unit,
    /** Put a user prompt back into this conversation's draft. */
    onEditPrompt: (String) -> Unit = {},
    onRetry: (String) -> Unit,
    highlightTurn: Int? = null,
    /** Whether this account may read a turn's whole log (paid, or on the LAN). */
    canLoadDetail: Boolean = false,
    onLoadDetail: (Int) -> Unit = {},
    canPreviewFiles: Boolean = false,
    onOpenFile: (String, String) -> Unit = { _, _ -> },
    /**
     * The live state channel's view of the newest turn, when one is subscribed.
     * Null (or the turn is not the stream's) keeps the existing history rendering.
     */
    liveTurn: LiveTurnView? = null,
    /** Branch a finished turn into a new conversation, at the turn's end log position. */
    onForkTurn: ((Int) -> Unit)? = null,
) {
    // What the host says about the session, and how fresh the newest record is: the
    // pair decides whether a copy of a turn can still be "in flight". A stale copy is
    // how a finished turn kept its running row until the next message refreshed it.
    val sessionRunning = state.sessions.firstOrNull { it.sessionId == state.selectedSessionId }?.running == true
    val newestAt = state.conversation.lastOrNull()?.atMillis
    val recent = isRecent(newestAt, System.currentTimeMillis())

    // The last answer that arrived while this screen was watching gets typed on.
    // Only a transition from in-flight to finished counts: history opened from the
    // cache and a message redrawn after a scroll are the message, not a re-run.
    var typingTurnId by remember { mutableStateOf<String?>(null) }
    var sawRunning by remember { mutableStateOf(false) }
    val newest = state.turns.lastOrNull()
    val newestActive = newest != null && (newest.isRunning || newest.isPending) && (sessionRunning || recent)
    LaunchedEffect(newest?.id, newestActive) {
        if (newestActive) {
            sawRunning = true
            typingTurnId = null
        } else if (sawRunning && newest != null) {
            sawRunning = false
            typingTurnId = newest.id
            // The reveal is over long before this, but the flag should not outlive a
            // row that was never actually drawn.
            delay(TYPEWRITER_GRACE_MILLIS)
            if (typingTurnId == newest.id) typingTurnId = null
        }
    }

    // Whether the stream's turn is one of the history rows below. When it is not --
    // a prompt the host has not recorded yet, or a session with no turns at all --
    // the stream gets a section of its own at the end. Without that it was either
    // invisible (history empty) or overwrote the previous settled turn (history had
    // one), which is the "live area never draws" half of the state-channel report.
    val live = liveTurn
    val liveConsumed = live != null && state.turns.indices.any { index ->
        liveApplies(state.turns[index], live, isLast = index == state.turns.lastIndex)
    }
    val workflow = state.hostTools.goalPlan?.takeIf {
        state.hostTools.connected &&
            state.hostTools.hostId == state.host?.hostId &&
            state.hostTools.sessionId == state.selectedSessionId
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // The top of the list, where older messages arrive. Always a visible
        // row, never a bare spinner.
        if (!state.exhausted && state.oldestSeq != null) {
            item(key = "loadOlder") {
                LoadOlderRow(loading = state.loadingConversation, onLoadOlder = onLoadOlder)
            }
        }

        if (workflow != null) {
            item(key = "hostWorkflow") {
                HostWorkflowCards(workflow)
            }
        }

        if (state.turns.isEmpty()) {
            items(state.conversation, key = { it.id }) { item ->
                ConversationItemView(
                    item,
                    isLastPrompt = false,
                    onCopy = onCopy,
                    onEditPrompt = onEditPrompt,
                )
            }
        } else {
            itemsIndexed(state.turns, key = { _, turn -> turn.id }) { index, turn ->
                // Only the newest turn can be in flight: either the host has opened it
                // (`isRunning`) or it has recorded the prompt and not yet the `turn/start`
                // (`isPending`). Nothing older is treated as waiting, and a copy that has
                // outlived the window is not trusted -- a stale "running" row is what made
                // a finished turn look unfinished until the next message refreshed it.
                TurnSection(
                    turn = turn,
                    now = now,
                    onCopy = onCopy,
                    onEditPrompt = onEditPrompt,
                    onRetry = onRetry,
                    highlighted = index == highlightTurn,
                    typing = turn.id == typingTurnId,
                    waiting = index == state.turns.lastIndex &&
                        (turn.isRunning || turn.isPending) &&
                        (sessionRunning || recent),
                    canLoadDetail = canLoadDetail,
                    onLoadDetail = onLoadDetail,
                    canPreviewFiles = canPreviewFiles,
                    onOpenFile = onOpenFile,
                    live = if (liveTurn != null &&
                        liveApplies(turn, liveTurn, isLast = index == state.turns.lastIndex)
                    ) {
                        liveTurn
                    } else {
                        null
                    },
                    onForkTurn = onForkTurn,
                )
            }
        }

        // The stream as its own section: the running turn before the host has written
        // its `turn/start`, or the whole live view of an empty conversation. It is
        // the same composable the history row uses when it does match, so a stream
        // that settles here folds exactly like one that replaced a row.
        if (live != null && !liveConsumed) {
            item(key = "live") {
                ConversationStream(view = live, onCopy = onCopy)
            }
        }

        // The very end of the page, where the scroll anchors.
        item(key = "bottom") { Spacer(Modifier.height(1.dp)) }
    }
}

/** The top row: tap to fetch the page before this one. */
@Composable
private fun LoadOlderRow(loading: Boolean, onLoadOlder: () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier
                .height(30.dp)
                .glassCapsule()
                .pressable(scale = 0.96f)
                .shapedClickable(CircleShape, enabled = !loading, onClick = onLoadOlder)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
            } else {
                Icon(
                    Icons.Default.KeyboardArrowUp,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.load_earlier),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One turn: the prompt, the row that says how it is going, and the answer. */
@Composable
private fun TurnSection(
    turn: ConversationTurn,
    now: Long,
    onCopy: (String) -> Unit,
    onEditPrompt: (String) -> Unit,
    onRetry: (String) -> Unit,
    highlighted: Boolean = false,
    /** This turn's answer arrived while looking: reveal it, do not blink it in. */
    typing: Boolean = false,
    /** The turn is in flight: opened by the host, or its prompt just recorded. */
    waiting: Boolean = false,
    canLoadDetail: Boolean = false,
    onLoadDetail: (Int) -> Unit = {},
    /** Whether this account may read a delivered file (paid, or on the LAN). */
    canPreviewFiles: Boolean = false,
    onOpenFile: (String, String) -> Unit = { _, _ -> },
    /** The state channel's view of this turn, when this is the one it describes. */
    live: LiveTurnView? = null,
    /** Branch this turn into a new conversation, when it has ended and a boundary is known. */
    onForkTurn: ((Int) -> Unit)? = null,
) {
    // The glow the turn index leaves behind: a wash that fades on its own, because the
    // point is to find the turn once, not to mark it. It comes up on the smooth spring
    // and goes on a slower one, both critically damped (it is opacity); under Reduce
    // Motion both are the fade. Read in the draw phase, so the fade redraws the wash
    // and recomposes nothing.
    val wash by animateFloatAsState(
        targetValue = if (highlighted) 1f else 0f,
        animationSpec = Motion.pick(if (highlighted) Motion.smooth() else WashOut),
        label = "turnGlow",
    )
    val washTint = MaterialTheme.colorScheme.primary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val w = wash.coerceIn(0f, 1f)
                if (w > 0f) drawOutline(Corner.md.createOutline(size, layoutDirection, this), washTint.copy(alpha = 0.10f * w))
            }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        turn.prompts.forEachIndexed { index, item ->
            ConversationItemView(
                item,
                isLastPrompt = index == turn.prompts.size - 1,
                onCopy = onCopy,
                onEditPrompt = onEditPrompt,
            )
        }

        // Prompt, row, answer -- and the row does not move.
        if (live != null) {
            // The state channel owns the running turn's whole shape: status runs,
            // streamed bodies, the live clock, and the settled header + fold. The
            // summary row and the history steps would be a second copy of it.
            // A settled stream still offers the fork: the history row's end position
            // is what `session.fork` needs, and the stream view replaced that row.
            ConversationStream(
                view = live,
                onCopy = onCopy,
                onFork = forkAction(turn, onForkTurn, live),
            )
        } else {
            TurnSummary(
                turn = turn,
                now = now,
                onRetry = onRetry,
                waiting = waiting,
                canLoadDetail = canLoadDetail,
                onLoadDetail = onLoadDetail,
                onForkTurn = onForkTurn,
            )

            turn.steps.forEach { step ->
                RiseOnce {
                    ConversationItemView(
                        step,
                        isLastPrompt = false,
                        onCopy = onCopy,
                        typing = typing && step.id == turn.steps.lastOrNull {
                            it is ConversationItem.Message && it.role == ConversationItem.Role.ASSISTANT
                        }?.id,
                    )
                }
            }
        }

        // The files this turn handed over. The host reads them out of the turn's
        // `present` calls, which a summary page never carries -- without this the
        // only route to a delivered document was reading its name in prose.
        if (canPreviewFiles) {
            turn.deliverables.forEach { file ->
                RiseOnce {
                    DeliveredFileCard(file) { onOpenFile(file.path, file.name) }
                }
            }
        }
    }
}

/** One delivered file, as a card under the answer that produced it. */
@Composable
private fun DeliveredFileCard(file: me.shirazu.mizar.kit.DeliveredFile, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, Corner.md)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, Corner.md)
            .shapedClickable(Corner.md, onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.Description,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                file.name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val note = file.description
            if (!note.isNullOrBlank()) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.file_card_preview),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * "深度求索中~", "Completed in 2 min 14 s", or why it did not.
 *
 * The state is a glyph that changes rather than appears: the twin star while it
 * works, settling into a tick when it is done. While a turn is in flight the row
 * says what the agent is doing rather than how long it is taking -- a stopwatch
 * counting up reads like a loading indicator, and the duration only means something
 * once there is an end to measure against.
 *
 * `waiting` is passed in rather than derived here: only the caller knows whether
 * this is the newest turn, and an unnumbered group further up the log is a page-edge
 * artifact, not something in flight.
 */
@Composable
private fun TurnSummary(
    turn: ConversationTurn,
    now: Long,
    onRetry: (String) -> Unit,
    waiting: Boolean = false,
    canLoadDetail: Boolean = false,
    onLoadDetail: (Int) -> Unit = {},
    onForkTurn: ((Int) -> Unit)? = null,
) {
    // One small tap when a turn the operator is watching finishes. Only on the
    // change, never on the first draw of a finished turn.
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val active = waiting || turn.isRunning
    // A prompt the host recorded and never opened a turn for. It did not finish --
    // nothing ran -- and it is not running now; drawing it with a tick was the
    // "a stopped turn says 已完成" report, because a turn the operator stops before
    // it speaks can leave exactly this: the message, and no turn to end.
    val neverStarted = !active && turn.turn == null && turn.endedAtMillis == null &&
        turn.steps.isEmpty() && turn.prompts.isNotEmpty()
    var wasActive by remember(turn.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(active) {
        if (wasActive == true && !active && !turn.failed && !neverStarted) {
            haptics.mizarPerform(HapticFeedbackType.LongPress)
        }
        wasActive = active
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            if (active) {
                TwinStar(size = 13.dp)
            } else {
                Icon(
                    if (turn.failed || neverStarted) Icons.Default.Warning else Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = if (turn.failed || neverStarted) MizarColors.Waiting else MizarColors.Running,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
        Spacer(Modifier.width(7.dp))

        val headline = when {
            active -> stringResource(R.string.turn_deep_seeking)
            turn.failed -> Format.duration(turn.durationMillis)?.let { stringResource(R.string.unfinished_after, it) }
                ?: stringResource(R.string.unfinished)

            // No end to measure, so no duration: just the fact that it did not run.
            neverStarted -> stringResource(R.string.unfinished)

            else -> Format.duration(turn.durationMillis)?.let { stringResource(R.string.completed_in, it) }
                ?: stringResource(R.string.completed)
        }
        Text(
            text = headline,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.shimmering(active = active),
        )

        // The trailing row is measured right-to-left in effect: the step count and the
        // short detail/retry labels keep their width, and only the optional fork label
        // takes what is left. On a 390 dp phone "Completed in 2 min 14 s" plus "Branch
        // in a new conversation" plus "3 steps" used to wrap the step count into
        // "3 ste / ps"; nothing in the row wraps now, and the fork label ellipsizes
        // instead of stealing a line from the counter.
        val forkAt = turn.endSeq
        // A known end position, an ended turn and a host that offers the branch: all
        // three, or there is no button to draw.
        val forkClick: (() -> Unit)? = forkAt
            ?.takeIf { !active && turn.turn != null }
            ?.let { at -> onForkTurn?.let { fork -> { fork(at) } } }
        if (forkClick == null) {
            Spacer(Modifier.weight(1f))
        }

        // Only while the detail is still missing: once a tool row is on screen the
        // turn already carries its full log, and the affordance would re-fetch what
        // is here.
        val turnNumber = turn.turn
        if (canLoadDetail && turnNumber != null &&
            turn.steps.none { it is ConversationItem.Tool }
        ) {
            TextButton(
                onClick = { onLoadDetail(turnNumber) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(
                    stringResource(R.string.turn_detail),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (turn.failed || neverStarted) {
            // The prompt is already here, so the retry is one tap rather than
            // retyping the sentence the agent failed to answer.
            val prompt = (turn.prompts.firstOrNull() as? ConversationItem.Message)?.text
            if (prompt != null) {
                TextButton(
                    onClick = { onRetry(prompt) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(
                        stringResource(R.string.retry_turn),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        // Branch after a finished turn, at the log position of its `turn/end`. A turn
        // with no known boundary shows nothing: the host would have to guess where to
        // cut, and a fork in the wrong place is worse than no fork.
        if (forkClick != null) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                TextButton(
                    onClick = forkClick,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) {
                    Text(
                        stringResource(R.string.conv_fork_turn),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                }
            }
        }
        if (turn.steps.isNotEmpty()) {
            Text(
                stringResource(R.string.step_count, turn.steps.size),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** The wash leaving: critically damped, slower than it came, so it fades rather than blinks. */
private val WashOut = spring<Float>(dampingRatio = 1f, stiffness = 260f)

/**
 * A step rising into place as it arrives -- iOS `.transition(.rise)`.
 *
 * Drawn, never laid out: the step takes its place at once and only its layer travels
 * the last 14 dp, so the list does not re-measure an item for every frame of the rise.
 * Under Reduce Motion it only fades in.
 */
@Composable
private fun RiseOnce(content: @Composable () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val reduceMotion = LocalReduceMotion.current
    val rise by animateFloatAsState(
        targetValue = if (visible) 0f else 1f,
        animationSpec = Motion.pick(Motion.smooth()),
        label = "stepRise",
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = Motion.pick(Motion.smooth()),
        label = "stepFade",
    )
    Box(
        Modifier.graphicsLayer {
            translationY = if (reduceMotion) 0f else rise * RiseDistance.toPx()
            this.alpha = alpha.coerceIn(0f, 1f)
        },
    ) {
        content()
    }
}

private val RiseDistance = 14.dp

/** How long the typewriter's grace lasts after a turn lands. */
private const val TYPEWRITER_GRACE_MILLIS = 2_500L

/**
 * Whether the live stream describes this turn.
 *
 * The stream is per session and only ever covers the running (or just-settled)
 * turn; a numbered stream applies to the turn with that number, and a stream the
 * host has not numbered yet belongs to whatever is the newest row.
 */
private fun liveApplies(turn: ConversationTurn, live: LiveTurnView, isLast: Boolean): Boolean {
    val streamTurn = live.turn ?: live.stream.turn
    val matches = if (streamTurn != null) turn.turn == streamTurn else isLast
    if (!matches) return false
    // Only an in-flight row may be replaced by the stream. A settled history row is
    // the transcript's own rendering of a turn the stream is no longer in charge of;
    // replacing it would hide the previous answer the moment a new prompt is sent.
    // Anything that cannot replace a row becomes the live section at the end.
    val inFlight = turn.isRunning || turn.isPending ||
        (turn.turn != null && live.stream.turn != null && live.stream.turn == turn.turn)
    if (!inFlight) return false
    // A settled stream that carries no block can draw nothing: an old host (no
    // journal), or a frame that never arrived. Falling back to the history is the
    // only honest answer -- the alternative is a finished turn rendered as a bare
    // header with its answer missing.
    if (live.settled && live.stream.blocks.isEmpty()) return false
    return true
}

/**
 * The fork affordance a settled stream should show, if any.
 *
 * The stream view took the history row's place, so it inherits that row's gate: a
 * finished turn, a host that offers `session.fork`, and a known end boundary.
 */
private fun forkAction(
    turn: ConversationTurn,
    onForkTurn: ((Int) -> Unit)?,
    live: LiveTurnView,
): (() -> Unit)? {
    if (!live.settled || turn.turn == null || onForkTurn == null) return null
    val atSeq = turn.endSeq ?: return null
    return { onForkTurn(atSeq) }
}
