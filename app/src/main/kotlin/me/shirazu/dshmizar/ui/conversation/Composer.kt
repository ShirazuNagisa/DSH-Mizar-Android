package me.shirazu.dshmizar.ui.conversation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import me.shirazu.dshmizar.ui.design.mizarPerform
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.UiState
import me.shirazu.dshmizar.ComposerInputUiState
import me.shirazu.dshmizar.ComposerNotice
import me.shirazu.dshmizar.ComposerEnhancementPhase
import me.shirazu.dshmizar.ComposerEnhancementSource
import me.shirazu.dshmizar.LocalEnhancementAvailability
import me.shirazu.dshmizar.domain.HostEnhancementIssue
import me.shirazu.dshmizar.domain.HostEnhancementPhase
import me.shirazu.dshmizar.domain.HostPromptEnhanceIntent
import me.shirazu.mizar.kit.ContextPressure
import me.shirazu.mizar.kit.ModelRouting
import me.shirazu.mizar.kit.WorkspaceGitStatus
import me.shirazu.dshmizar.ui.MizarColors
import me.shirazu.dshmizar.ui.modelLabel
import me.shirazu.dshmizar.ui.design.LocalReduceMotion
import me.shirazu.dshmizar.ui.design.Motion
import me.shirazu.dshmizar.ui.design.AnchoredPopover
import me.shirazu.dshmizar.ui.design.Corner
import me.shirazu.dshmizar.ui.design.Glass
import me.shirazu.dshmizar.ui.design.PopoverSize
import me.shirazu.dshmizar.ui.design.Radius
import me.shirazu.dshmizar.ui.design.Space
import me.shirazu.dshmizar.ui.design.glassCard
import me.shirazu.dshmizar.ui.design.pressable
import me.shirazu.dshmizar.ui.design.shapedClickable
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sending a prompt, and stopping one -- ported from iOS `Views/ComposerView.swift`
 * and `Views/ComposerBar.swift`.
 *
 * One slab of glass: the field on top, growing with the text, and along its
 * bottom edge the controls -- commands, the model, the context dial -- with the
 * one round button at the end. The button carries both actions, and which one
 * it carries is the whole state machine:
 *
 *   the session is running, and nothing has been typed   -> stop
 *   anything else                                        -> send
 *
 * One button that changes meaning keeps both one tap away; it changes shape as
 * it changes meaning, so the meaning is never a surprise.
 */
@Composable
internal fun Composer(
    state: UiState,
    input: ComposerInputUiState,
    onDraft: (String, TextRange) -> Unit,
    running: Boolean,
    onChooseModel: (me.shirazu.mizar.kit.ModelSelection) -> Unit,
    onCommand: (String) -> Unit,
    onEnhancePrompt: (ComposerEnhancementSource, HostPromptEnhanceIntent) -> Unit = { _, _ -> },
    onCancelEnhancement: () -> Unit = {},
    onDownloadLocalEnhancement: () -> Unit = {},
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPendingSend: () -> Unit = {},
    onPendingReturn: () -> Unit = {},
    onPendingDelete: () -> Unit = {},
    onDismissNotice: () -> Unit = {},
    onDictationStart: () -> Unit = {},
    onDictationEnd: () -> Unit = {},
    dictationSupported: Boolean = false,
    /** Whether the stop button's companion may go round: it is the one running
     *  mark in view. Otherwise it parks. */
    orbit: Boolean = false,
    /** A ready attachment can be sent without text; the send key must know. */
    hasAttachments: Boolean = false,
    /** Whether this draft may take attachments: a paid account, or a local link. */
    attachmentsEnabled: Boolean = false,
    onPickPhoto: () -> Unit = {},
    onPickFile: () -> Unit = {},
    /** "Compact the context" in the context window; disabled while a turn is running. */
    onCompactContext: () -> Unit = {},
    compactContextEnabled: Boolean = false,
    /** Reported upward so the interactions dock can tuck itself away while typing. */
    onFocusChanged: (Boolean) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val fieldValue = remember(input.draft, input.selectionStart, input.selectionEnd) {
        TextFieldValue(
            text = input.draft,
            selection = TextRange(input.selectionStart, input.selectionEnd),
        )
    }
    LaunchedEffect(input.focusRequest) {
        if (input.focusRequest > 0) focusRequester.requestFocus()
    }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val sendable = input.draft.isNotBlank() || hasAttachments
    // Each window grows out of the chip that opens it; the chips own their
    // windows, so the screen above never has to know they exist.
    var showingModel by remember { mutableStateOf(false) }
    var showingContext by remember { mutableStateOf(false) }
    var showingCommands by remember { mutableStateOf(false) }
    var showingEnhancement by remember { mutableStateOf(false) }
    val tools = state.hostTools.takeIf {
        it.hostId == state.host?.hostId && it.sessionId == state.selectedSessionId
    }
    val enhancementSelection = state.selectedSessionId?.let { state.modelChoice[it] }
        ?: state.stats?.model?.lastUsed
        ?: state.stats?.model?.next
    val enhancementModelLabel = modelLabel(enhancementSelection, state.modelCatalog)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .padding(bottom = 14.dp),
    ) {
        input.pending?.let { pending ->
            PendingPromptBar(
                prompt = pending,
                sending = input.pendingSending,
                onSend = onPendingSend,
                onReturn = onPendingReturn,
                onDelete = onPendingDelete,
            )
            Spacer(Modifier.height(6.dp))
        }
        input.notice?.let { notice ->
            ComposerNotice(
                text = stringResource(notice.messageRes()),
                onDismiss = onDismissNotice,
            )
        }
        // The field is its own slab now, and the send key rides at its right
        // end; the chips are not the field's contents, they are its company,
        // in a row of their own a breath below it.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { ComposerGeometry.slabTop = it.boundsInRoot().top }
                .glassCard(radius = Radius.xl)
                // A tap anywhere on the slab is a tap on the field.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { focusRequester.requestFocus() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (input.draft.isEmpty()) {
                    Text(
                        stringResource(R.string.composer_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp),
                    )
                }
                BasicTextField(
                    value = fieldValue,
                    onValueChange = { value ->
                        onDraft(value.text, value.selection)
                    },
                    maxLines = 8,
                    // Enter sends, as it does on the desktop. A multi-line draft is still
                    // possible -- the field grows -- but the key that people expect to
                    // submit is the one that submits.
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (sendable) onSend() }),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .onGloballyPositioned { ComposerGeometry.fieldBounds = it.boundsInRoot() }
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            focused = it.isFocused
                            onFocusChanged(it.isFocused)
                        }
                        .padding(start = 20.dp),
                )
            }
            if (dictationSupported) {
                DictationButton(
                    active = input.dictationPhase != me.shirazu.dshmizar.ComposerDictationPhase.IDLE,
                    onStart = onDictationStart,
                    onEnd = onDictationEnd,
                )
            }
            Box(modifier = Modifier.padding(end = 8.dp)) {
                PrimaryButton(
                    running = running,
                    orbit = orbit,
                    draftBlank = !sendable,
                    onSend = {
                        haptics.mizarPerform(HapticFeedbackType.LongPress)
                        onSend()
                    },
                    onStop = onStop,
                )
            }
        }

        tools?.workspaceGit?.let { git ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WorkspaceGitCapsule(git)
            }
        }

        tools?.enhancement?.issue?.let { issue ->
            val message = stringResource(
                when (issue) {
                    HostEnhancementIssue.DISCONNECTED -> R.string.host_rewrite_disconnected
                    HostEnhancementIssue.NO_MODEL -> R.string.host_rewrite_no_model
                    HostEnhancementIssue.UNSUPPORTED -> R.string.host_rewrite_unsupported
                    HostEnhancementIssue.INVALID_ANSWER -> R.string.host_rewrite_invalid
                    HostEnhancementIssue.FAILED -> R.string.host_rewrite_failed
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (issue == HostEnhancementIssue.INVALID_ANSWER ||
                        issue == HostEnhancementIssue.FAILED
                    ) {
                        MizarColors.Failure
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement6,
        ) {
            ComposerBarRow(
                state = state,
                focused = focused,
                attachmentsEnabled = attachmentsEnabled,
                onPickPhoto = onPickPhoto,
                onPickFile = onPickFile,
                showingModel = showingModel,
                showingContext = showingContext,
                showingCommands = showingCommands,
                showingEnhancement = showingEnhancement,
                onModel = { showingModel = true },
                onContext = { showingContext = true },
                onCommands = { showingCommands = true },
                onEnhancement = {
                    if (state.hostTools.enhancement.phase == HostEnhancementPhase.RUNNING ||
                        input.enhancementPhase == ComposerEnhancementPhase.RUNNING
                    ) {
                        showingEnhancement = false
                        onCancelEnhancement()
                    } else {
                        showingEnhancement = true
                    }
                },
                onDismissModel = { showingModel = false },
                onDismissContext = { showingContext = false },
                onDismissCommands = { showingCommands = false },
                onDismissEnhancement = { showingEnhancement = false },
                onChooseModel = { selection ->
                    showingModel = false
                    onChooseModel(selection)
                },
                onCommand = onCommand,
                onEnhancePrompt = { source, intent ->
                    showingEnhancement = false
                    onEnhancePrompt(source, intent)
                },
                enhancementEnabled = input.draft.isNotBlank(),
                enhancementModelLabel = enhancementModelLabel,
                localEnhancementAvailability = input.localEnhancementAvailability,
                onDownloadLocalEnhancement = onDownloadLocalEnhancement,
                onCompactContext = {
                    showingContext = false
                    onCompactContext()
                },
                compactContextEnabled = compactContextEnabled,
            )
        }
    }
}

/** Hold to record. Releasing hands the transcript to the field's captured caret. */
@Composable
private fun DictationButton(
    active: Boolean,
    onStart: () -> Unit,
    onEnd: () -> Unit,
) {
    val description = stringResource(R.string.composer_dictation_hold)
    Box(
        modifier = Modifier
            .size(38.dp)
            .background(
                if (active) MaterialTheme.colorScheme.primaryContainer
                else Glass.fill(),
                CircleShape,
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        onStart()
                        tryAwaitRelease()
                        onEnd()
                    },
                )
            }
            .semantics { contentDescription = description }
            .testTag("composer.dictation.hold"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.Mic,
            contentDescription = null,
            tint = if (active) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

private fun ComposerNotice.messageRes(): Int = when (this) {
    ComposerNotice.SEND_FAILED_KEPT -> R.string.composer_send_failed_kept
    ComposerNotice.PENDING_SEND_FAILED -> R.string.composer_pending_send_failed
    ComposerNotice.DICTATION_NEEDS_PERMISSION -> R.string.composer_dictation_permission
    ComposerNotice.DICTATION_UNAVAILABLE -> R.string.composer_dictation_unavailable
    ComposerNotice.DICTATION_LANGUAGE_UNAVAILABLE -> R.string.composer_dictation_language
    ComposerNotice.DICTATION_EMPTY -> R.string.composer_dictation_empty
    ComposerNotice.DICTATION_FAILED -> R.string.composer_dictation_failed
    ComposerNotice.ENHANCEMENT_UNAVAILABLE -> R.string.composer_enhancement_unavailable
    ComposerNotice.ENHANCEMENT_FAILED_KEPT -> R.string.composer_enhancement_failed_kept
}

private val Arrangement6 = Arrangement.spacedBy(6.dp)

/** The controls along the bottom of the composer: commands, the model, context.
 *  Each chip carries its window: a popover that grows out of the chip itself. */
@Composable
private fun ComposerBarRow(
    state: UiState,
    focused: Boolean,
    attachmentsEnabled: Boolean,
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    showingModel: Boolean,
    showingContext: Boolean,
    showingCommands: Boolean,
    showingEnhancement: Boolean,
    onModel: () -> Unit,
    onContext: () -> Unit,
    onCommands: () -> Unit,
    onEnhancement: () -> Unit,
    onDismissModel: () -> Unit,
    onDismissContext: () -> Unit,
    onDismissCommands: () -> Unit,
    onDismissEnhancement: () -> Unit,
    onChooseModel: (me.shirazu.mizar.kit.ModelSelection) -> Unit,
    onCommand: (String) -> Unit,
    onEnhancePrompt: (ComposerEnhancementSource, HostPromptEnhanceIntent) -> Unit,
    enhancementEnabled: Boolean,
    enhancementModelLabel: String?,
    localEnhancementAvailability: LocalEnhancementAvailability,
    onDownloadLocalEnhancement: () -> Unit,
    onCompactContext: () -> Unit = {},
    compactContextEnabled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement6) {
        Box {
            CommandButton(open = showingCommands, onClick = onCommands)
            AnchoredPopover(
                expanded = showingCommands,
                onDismiss = onDismissCommands,
                title = stringResource(R.string.commands),
                // Four short words that will never grow: the window fits them,
                // not some future list.
                // Wider than the four command words need: the two attachment
                // targets on top are half the window each and have to read as
                // buttons, not as squeezed text.
                width = 240.dp,
                maxHeight = 340.dp,
            ) {
                CommandContent(
                    state = state,
                    attachmentsEnabled = attachmentsEnabled,
                    onPickPhoto = { onDismissCommands(); onPickPhoto() },
                    onPickFile = { onDismissCommands(); onPickFile() },
                    onCommand = { onCommand(it); onDismissCommands() },
                )
            }
        }
        if (
            localEnhancementAvailability != LocalEnhancementAvailability.UNAVAILABLE ||
            (state.hostTools.connected && !state.hostTools.enhancement.unsupported)
        ) {
            Box {
                HostEnhancementButton(
                    open = showingEnhancement,
                    running = state.hostTools.enhancement.phase == HostEnhancementPhase.RUNNING ||
                        state.composer.enhancementPhase == ComposerEnhancementPhase.RUNNING,
                    enabled = enhancementEnabled,
                    onClick = onEnhancement,
                )
                AnchoredPopover(
                    expanded = showingEnhancement,
                    onDismiss = onDismissEnhancement,
                    title = stringResource(R.string.composer_enhancement),
                    width = PopoverSize.COMPACT_WIDTH,
                    maxHeight = PopoverSize.COMPACT_HEIGHT,
                ) {
                    ComposerEnhancementContent(
                        localAvailability = localEnhancementAvailability,
                        hostState = state.hostTools.enhancement,
                        hostConnected = state.hostTools.connected,
                        modelLabel = enhancementModelLabel,
                        onChoose = onEnhancePrompt,
                        onDownloadLocal = onDownloadLocalEnhancement,
                    )
                }
            }
        }
        Box(modifier = Modifier.weight(1f, fill = false)) {
            ModelPill(state = state, focused = focused, onClick = onModel)
            AnchoredPopover(
                expanded = showingModel,
                onDismiss = onDismissModel,
                title = stringResource(R.string.model),
            ) {
                ModelPickerContent(state = state, onChoose = onChooseModel)
            }
        }
        Box {
            ContextPill(context = state.stats?.context, onClick = onContext)
            AnchoredPopover(
                expanded = showingContext,
                onDismiss = onDismissContext,
                title = stringResource(R.string.context),
                width = PopoverSize.COMPACT_WIDTH,
                maxHeight = PopoverSize.COMPACT_HEIGHT,
            ) {
                ContextContent(
                    context = state.stats?.context,
                    onCompact = if (compactContextEnabled) onCompactContext else null,
                )
            }
        }
    }
}

/** The host model's explicit rewrite entry. */
@Composable
private fun HostEnhancementButton(
    open: Boolean,
    running: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val spoken = stringResource(
        if (running) R.string.host_rewrite_cancel else R.string.host_rewrite,
    )
    Box(
        modifier = Modifier
            .size(32.dp)
            .background(Glass.fill(), Corner.lg)
            .border(Glass.Hairline, MaterialTheme.colorScheme.outlineVariant, Corner.lg)
            .then(if (enabled) Modifier.pressable(scale = 0.9f) else Modifier)
            .shapedClickable(Corner.lg, enabled = enabled, onClick = onClick)
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        if (running) {
            CircularProgressIndicator(
                modifier = Modifier.size(15.dp),
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = when {
                    !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    open -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

/** A compact working-tree summary, shown only after the host validates the session. */
@Composable
private fun WorkspaceGitCapsule(status: WorkspaceGitStatus) {
    val spoken = stringResource(
        R.string.host_git_spoken,
        status.files,
        status.additions,
        status.deletions,
    )
    Row(
        modifier = Modifier
            .height(28.dp)
            .background(Glass.fill(), Corner.lg)
            .border(Glass.Hairline, MaterialTheme.colorScheme.outlineVariant, Corner.lg)
            .padding(horizontal = 9.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.AccountTree,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            stringResource(R.string.host_git_files, status.files),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "+${status.additions}",
            style = MaterialTheme.typography.labelSmall,
            color = MizarColors.Running,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "-${status.deletions}",
            style = MaterialTheme.typography.labelSmall,
            color = MizarColors.Failure,
        )
    }
}

/** The host's own commands, behind a plus that turns into a close. */
@Composable
private fun CommandButton(open: Boolean, onClick: () -> Unit) {
    val rotation by animateFloatAsState(if (open) 45f else 0f, Motion.pick(Motion.bouncy()), label = "plusSpin")
    Box(
        modifier = Modifier
            .size(32.dp)
            .background(Glass.fill(), Corner.lg)
            .border(Glass.Hairline, MaterialTheme.colorScheme.outlineVariant, Corner.lg)
            .pressable(scale = 0.9f)
            .shapedClickable(Corner.lg, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.Add,
            contentDescription = stringResource(R.string.commands),
            modifier = Modifier.size(18.dp).rotate(rotation),
        )
    }
}

/** `deepseek-v4 · High`, as the host reports the route it is using. */
@Composable
private fun ModelPill(
    state: UiState,
    focused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // One resolver for the pill and the picker: when they each carried their
    // own copy of this precedence, a switch made the pill name the old route
    // while the sheet named the new one.
    val chosen = ModelRouting.agreed(
        pending = state.selectedSessionId?.let { state.modelChoice[it] },
        reported = state.stats?.model,
        fallback = state.modelCatalog?.defaultSelection,
    )
    // The button naming nothing but "Model" is the one thing it must never do.
    val label = modelLabel(chosen, state.modelCatalog) ?: stringResource(R.string.model)

    // While the field has the keyboard the pill folds to its icon, a 32 dp circle.
    // The icon never moves; only the label fades, and the pill's width changes once
    // (as the label arrives, or once it has gone) instead of being animated frame by
    // frame and dragging the context pill beside it along.
    val reduceMotion = LocalReduceMotion.current
    val labelFade = if (reduceMotion) Motion.fade<Float>() else Motion.smooth()
    Row(
        modifier = modifier
            .height(32.dp)
            .background(Glass.fill(), Corner.lg)
            .border(Glass.Hairline, MaterialTheme.colorScheme.outlineVariant, Corner.lg)
            .pressable()
            .shapedClickable(Corner.lg, onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.Memory,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedVisibility(
            visible = !focused,
            enter = fadeIn(labelFade),
            exit = fadeOut(labelFade),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(5.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(2.dp))
            }
        }
    }
}

/** The context dial: how full the window is, warming as it fills. */
@Composable
private fun ContextPill(context: ContextPressure?, onClick: () -> Unit) {
    val percent = context?.percent
    // The pill itself says only the figure -- the dial beside it already says what
    // the figure is about, and the word made the row wide enough to crowd the model
    // pill next to it. A screen reader still gets the whole sentence.
    val spoken = percent?.let { stringResource(R.string.context_percent_spoken, it) }
    Row(
        modifier = Modifier
            .height(32.dp)
            .background(Glass.fill(), Corner.lg)
            .border(Glass.Hairline, MaterialTheme.colorScheme.outlineVariant, Corner.lg)
            .then(if (context != null) Modifier.pressable().shapedClickable(Corner.lg, onClick = onClick) else Modifier)
            .padding(horizontal = 9.dp)
            .semantics(mergeDescendants = true) {
                if (spoken != null) contentDescription = spoken
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ContextRing(percent = percent)
        if (percent != null) {
            Spacer(Modifier.width(5.dp))
            Text(
                stringResource(R.string.context_percent, percent),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
    }
}

/**
 * The little occupancy dial -- iOS `ContextRing`.
 *
 * Its colour slides rather than switches: the accent while there is room,
 * warming to amber past three quarters and to red past nine tenths -- a window
 * that is nearly full is the thing that makes a session start summarising
 * itself. Past nine tenths it also breathes, once every few seconds.
 */
@Composable
internal fun ContextRing(
    percent: Int?,
    size: androidx.compose.ui.unit.Dp = 15.dp,
    lineWidth: androidx.compose.ui.unit.Dp = 2.4.dp,
) {
    val tint = when {
        percent == null -> MaterialTheme.colorScheme.onSurfaceVariant
        percent >= 90 -> MizarColors.Failed
        percent >= 75 -> MizarColors.Waiting
        else -> MaterialTheme.colorScheme.primary
    }
    val fraction = ((percent ?: 0).coerceIn(0, 100)) / 100f
    val animatedFraction by animateFloatAsState(fraction, Motion.pick(Motion.gentle()), label = "ringFill")

    val breathing = percent != null && percent >= 90 && !LocalReduceMotion.current
    val breath by if (breathing) {
        rememberInfiniteTransition(label = "ringBreath").animateFloat(
            initialValue = 1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                keyframes {
                    durationMillis = 3400
                    1f at 0
                    1f at 2600
                    1.2f at 2900
                    1f at 3400
                },
            ),
            label = "ringBreathScale",
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    }

    val track = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f)
    Canvas(Modifier.size(size).scale(breath)) {
        val stroke = Stroke(width = lineWidth.toPx(), cap = StrokeCap.Round)
        // Track: the full circle, without the round cap showing at the seam.
        drawCircle(color = track, style = Stroke(width = lineWidth.toPx()))
        drawArc(
            color = tint,
            startAngle = -90f,
            sweepAngle = 360f * animatedFraction,
            useCenter = false,
            style = stroke,
        )
    }
}

/** The one round button: stop, send, or neither. */
@Composable
private fun PrimaryButton(
    running: Boolean,
    orbit: Boolean,
    draftBlank: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val mode = when {
        running && draftBlank -> Mode.STOP
        !draftBlank -> Mode.SEND
        else -> Mode.IDLE
    }
    val fill = when (mode) {
        Mode.STOP -> MizarColors.Failed
        Mode.SEND -> MaterialTheme.colorScheme.primary
        Mode.IDLE -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    }
    val ink = when (mode) {
        Mode.STOP -> Color.White
        Mode.SEND -> MizarColors.OnAccent
        Mode.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val scale by animateFloatAsState(
        if (mode == Mode.IDLE) 0.92f else 1f,
        Motion.pick(Motion.bouncy()),
        label = "primaryScale",
    )
    val companion = Modifier.alcor(stopping = mode == Mode.STOP, orbit = orbit)
    Box(
        modifier = Modifier
            .size(34.dp)
            .scale(scale)
            // Drawn before the clip, so it can go round outside the rim -- and
            // under the fill, so a companion spiralling in is taken in by it.
            .then(companion)
            .clip(CircleShape)
            .background(fill)
            .pressable(scale = 0.88f)
            .clickable(enabled = mode != Mode.IDLE, onClick = if (mode == Mode.STOP) onStop else onSend),
        contentAlignment = Alignment.Center,
    ) {
        if (mode == Mode.STOP) {
            Icon(
                Icons.Default.Stop,
                contentDescription = stringResource(R.string.stop),
                tint = ink,
                modifier = Modifier.size(15.dp),
            )
        } else {
            Icon(
                Icons.Default.KeyboardArrowUp,
                contentDescription = stringResource(R.string.send),
                tint = ink,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private enum class Mode { IDLE, SEND, STOP }

/** One turn of the companion: TwinStar's period. */
private const val AlcorPeriodMillis = 2400
private const val AlcorParkDegrees = -35f
private val AlcorOrbit = 20.dp
private val AlcorDot = 1.5.dp

/**
 * Alcor, Mizar's faint companion, going round the stop button while the turn is
 * running and the button is the one running mark in view ([orbit]); parked at -35°
 * when it is not, and under Reduce Motion.
 *
 * Out of the centre when the button becomes Stop; into it when the button stops
 * being Stop -- the turn finished, was cancelled, or a draft turned it into Send --
 * still turning as it goes, so the end of a turn is drawn as the companion coming
 * home. Its reach follows the state, not a timer: a cancel that lands mid-spiral
 * turns it round with the speed it has. Under Reduce Motion it fades rather than
 * travels.
 *
 * Everything moves in the draw phase: the angle and the reach are read as the dot
 * is drawn, and the button recomposes for none of it.
 */
@Composable
private fun Modifier.alcor(stopping: Boolean, orbit: Boolean): Modifier {
    val reduceMotion = LocalReduceMotion.current
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val reach = animateFloatAsState(
        if (stopping) 1f else 0f,
        Motion.pick(Motion.smooth()),
        label = "alcorReach",
    )
    val angle = remember { Animatable(AlcorParkDegrees) }
    val spinning = stopping && orbit && !reduceMotion
    LaunchedEffect(spinning, stopping, reduceMotion) {
        // Kept within one turn, so the numbers never grow.
        angle.snapTo(angle.value.mod(360f))
        val speed = 360f / AlcorPeriodMillis * 1000f // degrees per second
        when {
            reduceMotion -> angle.snapTo(AlcorParkDegrees.mod(360f))
            spinning -> while (true) {
                angle.animateTo(angle.value + 360f, tween(AlcorPeriodMillis, easing = LinearEasing))
                angle.snapTo(angle.value.mod(360f))
            }
            // Coming home: a last third of a turn as it spirals in.
            !stopping -> angle.animateTo(angle.value + 120f, Motion.smooth(), initialVelocity = speed)
            // Parked: on round to the park position, not back to it.
            else -> {
                var park = AlcorParkDegrees.mod(360f)
                if (park < angle.value) park += 360f
                angle.animateTo(park, Motion.smooth())
            }
        }
    }
    return this.drawBehind {
        val r = reach.value.coerceIn(0f, 1f)
        if (r <= 0.001f) return@drawBehind
        val rad = Math.toRadians(angle.value.toDouble())
        val orbitPx = AlcorOrbit.toPx() * (if (reduceMotion) 1f else r)
        drawCircle(
            color = color,
            alpha = if (reduceMotion) r else 1f,
            radius = AlcorDot.toPx(),
            center = Offset(
                center.x + orbitPx * cos(rad).toFloat(),
                center.y + orbitPx * sin(rad).toFloat(),
            ),
        )
    }
}
