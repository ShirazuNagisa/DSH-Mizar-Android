package me.shirazu.dshmizar.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.ui.design.ButtonShape
import me.shirazu.dshmizar.ui.design.SegmentedControl
import me.shirazu.mizar.kit.ServerMode
import me.shirazu.mizar.kit.ServerSelection

/** The one server chooser shared by first-run setup and Settings. */
@Composable
internal fun ServerSettingsPanel(
    selection: ServerSelection,
    verifying: Boolean,
    error: String?,
    onVerify: (ServerSelection) -> Unit,
    onDraftChanged: (ServerSelection) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var mode by remember(selection.mode) { mutableStateOf(selection.mode) }
    var origin by remember(selection.origin) { mutableStateOf(selection.origin) }
    var pin by remember(selection.pin) { mutableStateOf(selection.pin) }

    Column(modifier.fillMaxWidth().testTag("server.panel")) {
        SegmentedControl(
            options = listOf(
                stringResource(R.string.server_official),
                stringResource(R.string.server_self_hosted),
            ),
            selected = if (mode == ServerMode.SELF_HOSTED) 1 else 0,
            onSelect = { selected ->
                mode = if (selected == 1) ServerMode.SELF_HOSTED else ServerMode.OFFICIAL
                onVerify(
                    ServerSelection(
                        mode = mode,
                        origin = origin.trim(),
                        pin = pin.trim(),
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        if (mode == ServerMode.SELF_HOSTED) {
            OutlinedTextField(
                value = origin,
                onValueChange = {
                    origin = it
                    onDraftChanged(ServerSelection(mode, it.trim(), pin.trim()))
                },
                label = { Text(stringResource(R.string.server_origin)) },
                placeholder = { Text("https://relay.example.com") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                ),
                modifier = Modifier.fillMaxWidth().testTag("server.origin"),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = pin,
                onValueChange = {
                    pin = it
                    onDraftChanged(ServerSelection(mode, origin.trim(), it.trim()))
                },
                label = { Text(stringResource(R.string.server_pin_optional)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().testTag("server.pin"),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.server_pin_scope_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = stringResource(R.string.server_official_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                onVerify(
                    ServerSelection(
                        mode = mode,
                        origin = origin.trim(),
                        pin = pin.trim(),
                    ),
                )
            },
            enabled = !verifying,
            shape = ButtonShape.Primary,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("server.verify"),
        ) {
            if (verifying) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text(
                    stringResource(
                        if (mode == ServerMode.SELF_HOSTED) {
                            R.string.server_verify_and_use
                        } else {
                            R.string.server_use_official
                        },
                    ),
                )
            }
        }
    }
}
