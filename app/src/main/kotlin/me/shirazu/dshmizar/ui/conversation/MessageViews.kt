package me.shirazu.dshmizar.ui.conversation

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.runtime.mutableStateOf
import me.shirazu.dshmizar.ui.design.Glass
import me.shirazu.dshmizar.ui.design.shapedClickable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.ui.Format
import me.shirazu.dshmizar.ui.MizarColors
import me.shirazu.dshmizar.ui.design.ContinuousCornerShape
import me.shirazu.dshmizar.ui.design.Corner
import me.shirazu.dshmizar.ui.design.LocalReduceMotion
import me.shirazu.dshmizar.ui.design.LocalSlowTypewriter
import me.shirazu.dshmizar.ui.design.Radius
import me.shirazu.dshmizar.ui.design.Space
import me.shirazu.mizar.kit.ConversationItem
import me.shirazu.mizar.kit.TypewriterPlan

/**
 * The voices of a conversation, ported from iOS `Views/ConversationView.swift`.
 *
 * Two voices, drawn differently on purpose. The operator's words are a bubble
 * in the accent, on the right: short, theirs, and easy to find when scrolling
 * back for "what did I ask". The agent's answer is not a bubble at all -- it is
 * the page, full width, set like text to be read, because that is what it is.
 */

/** One item, drawn by kind. */
@Composable
internal fun ConversationItemView(
    item: ConversationItem,
    isLastPrompt: Boolean,
    onCopy: (String) -> Unit,
    /** First-party users can put a selected prompt back into that session's draft. */
    onEditPrompt: (String) -> Unit = {},
    /** This answer arrived while the operator was watching: type it on. */
    typing: Boolean = false,
) {
    when (item) {
        is ConversationItem.Message -> when (item.role) {
            ConversationItem.Role.USER -> UserBubble(
                item.text,
                tail = isLastPrompt,
                onCopy = onCopy,
                onEditPrompt = onEditPrompt,
                attachments = item.attachments,
            )
            ConversationItem.Role.ASSISTANT -> AgentText(item.text, typing = typing, onCopy = onCopy)
            ConversationItem.Role.SYSTEM -> SystemNote(item.text, onCopy = onCopy)
        }

        is ConversationItem.Activity -> ActivityRow(item)
        is ConversationItem.Failure -> FailureCard(item)
        is ConversationItem.Tool -> ToolRow(item)
        // Always folded into its call before anything draws; a loose one has no
        // row to sit on, and inventing one would be a second copy of the call.
        is ConversationItem.ToolResult -> Unit
    }
}

/**
 * A tool the agent ran: one line for the call, the rest behind a tap.
 *
 * These rows only exist on a full-turn read, which is what the paid-or-local
 * gate buys -- a summary page carries none, because the screen draws one bubble
 * per turn. Arguments are collapsed to one line because a shell command arrives
 * as a JSON string with newlines in it, and an unbounded row would push the
 * answer it belongs to off the screen.
 */
@Composable
private fun ToolRow(tool: ConversationItem.Tool) {
    var open by remember(tool.id) { mutableStateOf(false) }
    val tint = when {
        tool.failed -> MizarColors.Failure
        tool.result == null -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MizarColors.Running
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Glass.fill(), Corner.sm)
            .border(Glass.Hairline, MaterialTheme.colorScheme.outlineVariant, Corner.sm)
            .shapedClickable(Corner.sm, onClick = { open = !open })
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Terminal,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = tint,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                tool.name,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            Text(
                stringResource(
                    when {
                        tool.result == null -> R.string.tool_running
                        tool.failed -> R.string.tool_failed
                        else -> R.string.tool_done
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = tint,
            )
        }
        val arguments = tool.arguments?.replace(Regex("\\s+"), " ")?.trim()
        if (!arguments.isNullOrEmpty()) {
            Spacer(Modifier.height(3.dp))
            Text(
                if (open) arguments else arguments.take(90),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (open) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val result = tool.result
        if (open && result != null) {
            Spacer(Modifier.height(5.dp))
            Text(
                result,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = if (tool.failed) MizarColors.Failure else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Selectable text: blocks when the body is markdown, one run of text otherwise. */
@Composable
private fun MessageText(
    text: String,
    color: Color,
    codeColor: Color,
    linkColor: Color,
    onCopy: (String) -> Unit,
    style: androidx.compose.ui.text.TextStyle,
) {
    if (MarkdownBlocks.looksBlocky(text)) {
        MarkdownMessage(text, color = color, codeColor = codeColor, linkColor = linkColor, onCopy = onCopy)
    } else {
        Text(text, style = style, color = color)
    }
}

/** The operator's words: a gradient bubble on the right, with the quiet tail. */
@Composable
private fun UserBubble(
    text: String,
    tail: Boolean,
    onCopy: (String) -> Unit,
    onEditPrompt: (String) -> Unit,
    attachments: List<me.shirazu.mizar.kit.ConversationAttachment> = emptyList(),
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var menuOpen by remember(text) { mutableStateOf(false) }
    var selecting by remember(text) { mutableStateOf(false) }
    val longPressLabel = stringResource(R.string.message_actions)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Column(horizontalAlignment = Alignment.End) {
            // What was sent with it. The bytes went to the host and are gone from
            // this phone; the name and the size are all that is left to say so.
            if (attachments.isNotEmpty()) {
                attachments.forEach { attachment ->
                    AttachmentChip(attachment)
                    Spacer(Modifier.height(4.dp))
                }
                Spacer(Modifier.height(2.dp))
            }
            Box(
                modifier = Modifier
                    .then(
                        if (selecting) {
                            Modifier
                        } else {
                            Modifier.pointerInput(text) {
                                detectTapGestures(
                                    onLongPress = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        menuOpen = true
                                    },
                                )
                            }
                        },
                    )
                    .semantics {
                        onLongClick(label = longPressLabel) {
                            menuOpen = true
                            true
                        }
                    },
            ) {
                SelectionContainer {
                    SentBubbleBody(text = text, tail = tail, onCopy = onCopy)
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_copy)) },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onCopy(text)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_edit)) },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onEditPrompt(text)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_select)) },
                        leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            selecting = true
                            Toast.makeText(
                                context,
                                context.getString(R.string.message_selection_enabled),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_share)) },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, text)
                            }
                            runCatching {
                                context.startActivity(
                                    Intent.createChooser(
                                        send,
                                        context.getString(R.string.message_share),
                                    ),
                                )
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.message_share_unavailable),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }
            }
        }
    }
}

/** One file a sent message carried, as the host stored it. */
@Composable
private fun AttachmentChip(attachment: me.shirazu.mizar.kit.ConversationAttachment) {
    Row(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, Corner.sm)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (attachment.kind == "image") Icons.Default.Image else Icons.Default.Description,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            attachment.name,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        attachment.bytes?.takeIf { it > 0 }?.let { bytes ->
            Text(
                "  " + Format.bytes(bytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The look of a sent message, shared by the bubble in the conversation and the
 * ghost that flies there -- iOS `SentBubbleBody`.
 */
@Composable
internal fun SentBubbleBody(
    text: String,
    tail: Boolean = true,
    onCopy: (String) -> Unit = {},
) {
    val accent = MaterialTheme.colorScheme.primary
    val ink = MizarColors.OnAccent
    // One flat slab of accent; the tightened corner nearest the answer is all the
    // tail that remains.
    val shape = ContinuousCornerShape(
        topStartSize = CornerSize(Radius.sm),
        topEndSize = CornerSize(Radius.sm),
        bottomEndSize = CornerSize(if (tail) Radius.tail else Radius.sm),
        bottomStartSize = CornerSize(Radius.sm),
    )
    Box(
        modifier = Modifier
            .background(accent, shape)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        MessageText(
            text = text,
            color = ink,
            codeColor = ink,
            linkColor = ink,
            onCopy = onCopy,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** The agent's answer: the page, not a bubble. */
@Composable
private fun AgentText(text: String, typing: Boolean, onCopy: (String) -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
        // A readable measure on a wide screen; edge to edge on a phone.
        Box(modifier = Modifier.widthIn(max = 680.dp)) {
            SelectionContainer {
                if (typing) {
                    TypewriterAgentText(text, onCopy)
                } else {
                    MessageText(
                        text = text,
                        color = MaterialTheme.colorScheme.onSurface,
                        codeColor = MaterialTheme.colorScheme.onSurface,
                        linkColor = MaterialTheme.colorScheme.primary,
                        onCopy = onCopy,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.15,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * An answer revealed a character at a time.
 *
 * Plain bodies are cut by character, which is the cheap path. A Markdown body is
 * cut on its **parsed blocks** instead: revealing the raw source would crawl `**`
 * and fence markers across the screen, which is why formatted answers used to
 * appear whole. The blocks arrive already styled, so a heading, a list and a table
 * now type as the text they will be.
 */
@Composable
private fun TypewriterAgentText(text: String, onCopy: (String) -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val slow = LocalSlowTypewriter.current
    val blocky = remember(text) { MarkdownBlocks.looksBlocky(text) }
    val blocks = remember(text, blocky) { if (blocky) MarkdownBlocks.parse(text) else emptyList() }
    // What the plan paces: the characters that will actually appear on screen.
    val paced = remember(text, blocks, blocky) {
        if (blocky) MarkdownReveal.plainText(blocks) else text
    }
    val plan = remember(paced, slow) {
        TypewriterPlan.forText(
            paced,
            maximumDurationMillis = if (slow) 8_000L else TypewriterPlan.DEFAULT_MAXIMUM_DURATION_MILLIS,
        )
    }
    var revealed by remember(text) { mutableIntStateOf(if (reduceMotion) paced.length else 0) }
    LaunchedEffect(text) {
        if (reduceMotion) {
            revealed = paced.length
            return@LaunchedEffect
        }
        android.util.Log.i("mizar-notify", "typewriter start: ${paced.length} chars blocky=$blocky")
        val start = System.nanoTime()
        while (true) {
            val elapsedMicros = (System.nanoTime() - start) / 1_000L
            revealed = plan.revealedCount(elapsedMicros)
            if (plan.isFinished(elapsedMicros)) break
            delay(16)
        }
        android.util.Log.i("mizar-notify", "typewriter done")
    }
    if (blocky) {
        MarkdownBlocksView(
            blocks = MarkdownReveal.blocks(blocks, revealed),
            color = MaterialTheme.colorScheme.onSurface,
            codeColor = MaterialTheme.colorScheme.onSurface,
            linkColor = MaterialTheme.colorScheme.primary,
            onCopy = onCopy,
        )
    } else {
        Text(
            text = text.take(revealed),
            style = MaterialTheme.typography.bodyLarge.copy(
                lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.15,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** What the system said, as an aside: a bordered log line, not a tinted card. */
@Composable
private fun SystemNote(text: String, onCopy: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, Corner.sm)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, Corner.sm)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            text = stringResource(R.string.system_label).uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.5.sp,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Space.xs))
        SelectionContainer {
            MessageText(
                text = text,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                codeColor = MaterialTheme.colorScheme.onSurface,
                linkColor = MaterialTheme.colorScheme.primary,
                onCopy = onCopy,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** An activity marker: a dot, what happened, and when. */
@Composable
private fun ActivityRow(item: ConversationItem.Activity) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(4.dp).background(MaterialTheme.colorScheme.outline, CircleShape))
        Spacer(Modifier.width(Space.sm))
        Text(
            item.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        item.atMillis?.let {
            Text(
                Format.clockTime(it),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A turn that produced nothing -- the most prominent treatment of anything
 * here, because it is the one state where the agent looks busy and is in fact
 * doing nothing. Shakes once when it first comes on screen: two swings of four
 * points, the "no" of a head being shaken. A failure scrolled back into view is
 * news nobody needs announced twice.
 */
@Composable
private fun FailureCard(item: ConversationItem.Failure) {
    val shake = remember { Animatable(0f) }
    val reduceMotion = LocalReduceMotion.current
    LaunchedEffect(item.id) {
        val at = item.atMillis
        if (!reduceMotion && at != null && System.currentTimeMillis() - at < 20_000) {
            shake.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = 450
                    4f at 70
                    -4f at 170
                    3f at 270
                    -2f at 360
                    0f at 450
                },
            )
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(shake.value.roundToInt(), 0) }
            .background(MizarColors.Failed.copy(alpha = 0.09f), Corner.md)
            .border(1.dp, MizarColors.Failed.copy(alpha = 0.28f), Corner.md)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MizarColors.Failed,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(Space.sm))
            Text(
                stringResource(R.string.turn_failed),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MizarColors.Failed,
            )
        }
        Spacer(Modifier.height(6.dp))
        SelectionContainer {
            Text(item.message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * A band of light sweeping across, for text that is still being worked on --
 * iOS `.shimmering()`. Drawn over the content with `SrcAtop`, so only the
 * glyphs catch the light and what a screen reader sees is untouched.
 */
@Composable
internal fun Modifier.shimmering(active: Boolean = true): Modifier {
    if (!active || LocalReduceMotion.current) return this
    val accent = MaterialTheme.colorScheme.primary
    val phase by rememberInfiniteTransition(label = "shimmer").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing)),
        label = "shimmerPhase",
    )
    return drawWithContent {
        drawContent()
        val band = size.width * 0.45f
        if (band <= 0f) return@drawWithContent
        val x = -band + phase * (size.width + band)
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color.Transparent,
                0.35f to accent.copy(alpha = 0.55f),
                0.5f to Color.White.copy(alpha = 0.5f),
                0.65f to accent.copy(alpha = 0.55f),
                1f to Color.Transparent,
                startX = x,
                endX = x + band,
            ),
            blendMode = BlendMode.SrcAtop,
        )
    }
}
