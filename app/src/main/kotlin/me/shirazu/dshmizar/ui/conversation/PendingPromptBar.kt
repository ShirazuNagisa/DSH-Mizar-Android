package me.shirazu.dshmizar.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.shirazu.dshmizar.ComposerPendingPrompt
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.ui.MizarColors
import me.shirazu.dshmizar.ui.design.Corner
import me.shirazu.dshmizar.ui.design.Glass
import me.shirazu.dshmizar.ui.design.pressable
import me.shirazu.dshmizar.ui.design.shapedClickable

/**
 * The one text the phone is holding for a running session.
 *
 * The keys match the decisions in order: hand it over, put it back in the field,
 * or throw it away. Nothing here sends automatically.
 */
@Composable
internal fun PendingPromptBar(
    prompt: ComposerPendingPrompt,
    sending: Boolean,
    onSend: () -> Unit,
    onReturn: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Glass.fill(), Corner.lg)
            .padding(start = 14.dp, end = 5.dp, top = 5.dp, bottom = 5.dp)
            .testTag("composer.pending"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            prompt.text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        PendingKey(
            label = stringResource(R.string.composer_pending_send),
            tag = "composer.pending.send",
            enabled = !sending,
            onClick = onSend,
        ) {
            if (sending) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    Icons.Default.KeyboardArrowUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        PendingKey(
            label = stringResource(R.string.composer_pending_return),
            tag = "composer.pending.return",
            enabled = !sending,
            onClick = onReturn,
        ) {
            Icon(
                Icons.Default.Undo,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        PendingKey(
            label = stringResource(R.string.composer_pending_delete),
            tag = "composer.pending.delete",
            enabled = !sending,
            onClick = onDelete,
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = null,
                tint = MizarColors.Failure,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun PendingKey(
    label: String,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .size(30.dp)
            .background(
                if (tag == "composer.pending.send") {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                CircleShape,
            )
            .then(if (enabled) Modifier.pressable(scale = 0.88f) else Modifier)
            .shapedClickable(CircleShape, enabled = enabled, onClick = onClick)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        content()
    }
}

@Composable
internal fun ComposerNotice(text: String, onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shapedClickable(Corner.md, onClick = onDismiss)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = MizarColors.Warning,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
