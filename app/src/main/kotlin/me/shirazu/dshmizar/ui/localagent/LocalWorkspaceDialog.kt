package me.shirazu.dshmizar.ui.localagent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.shirazu.dshmizar.AppViewModel
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.localagent.LocalWorkspaceProtocol

/** Create a folder inside the local kernel and select it in the existing composer flow. */
@Composable
fun LocalWorkspaceDialog(
    model: AppViewModel,
    onDismiss: () -> Unit,
    onCreated: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    fun create() {
        val validation = LocalWorkspaceProtocol.validateName(name)
        if (validation != null) {
            problem = validationMessage(context, validation)
            return
        }
        creating = true
        problem = null
        model.createLocalWorkspace(name) { result ->
            creating = false
            result.onSuccess(onCreated)
                .onFailure { problem = it.message ?: it.javaClass.simpleName }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!creating) onDismiss() },
        title = { Text(stringResource(R.string.localagent_workspace_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.localagent_workspace_note))
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        problem = null
                    },
                    enabled = !creating,
                    singleLine = true,
                    label = { Text(stringResource(R.string.localagent_workspace_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                problem?.let {
                    Text(
                        it,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::create, enabled = !creating && name.isNotBlank()) {
                if (creating) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(R.string.localagent_workspace_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !creating) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

private fun validationMessage(
    context: android.content.Context,
    problem: LocalWorkspaceProtocol.Problem,
): String = when (problem) {
    LocalWorkspaceProtocol.Problem.Empty -> context.getString(R.string.localagent_workspace_empty)
    LocalWorkspaceProtocol.Problem.TooLong -> context.getString(R.string.localagent_workspace_too_long)
    LocalWorkspaceProtocol.Problem.InvalidCharacters -> context.getString(R.string.localagent_workspace_invalid)
}
