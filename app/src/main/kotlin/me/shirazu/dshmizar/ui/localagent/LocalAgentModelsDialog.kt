package me.shirazu.dshmizar.ui.localagent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import me.shirazu.dshmizar.AppViewModel
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.localagent.LocalKernelConfig
import me.shirazu.dshmizar.localagent.LocalModelListFailure
import me.shirazu.dshmizar.localagent.LocalModelSettingsSession
import me.shirazu.dshmizar.localagent.LocalProviderConfig
import me.shirazu.dshmizar.localagent.LocalProviderDraft

/**
 * Local model configuration lives outside the conversation popover because it
 * owns a second kernel connection and can be used while a session is open.
 */
@Composable
fun LocalAgentModelsDialog(
    model: AppViewModel,
    onDismiss: () -> Unit,
    onChanged: () -> Unit = {},
) {
    val session = remember { model.newLocalModelSettingsSession() }
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var config by remember { mutableStateOf<LocalKernelConfig?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<ProviderEditorSeed?>(null) }

    DisposableEffect(session) {
        onDispose { session.close() }
    }
    LaunchedEffect(session) {
        loading = true
        loadError = null
        runCatching { session.open() }
            .onSuccess { config = it }
            .onFailure { loadError = it.message ?: it.javaClass.simpleName }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            val currentEditor = editor
            if (currentEditor != null) {
                ProviderEditor(
                    session = session,
                    seed = currentEditor,
                    hasSavedKey = currentEditor.provider?.id in session.keyedProviderIDs,
                    defaultModelID = config
                        ?.defaultModel
                        ?.takeIf { it.provider == currentEditor.provider?.id }
                        ?.model,
                    onBack = { editor = null },
                    onSaved = { updated ->
                        config = updated
                        editor = null
                        onChanged()
                    },
                )
            } else {
                ProviderList(
                    loading = loading,
                    error = loadError,
                    config = config,
                    keyedProviderIDs = session.keyedProviderIDs,
                    onAdd = { editor = ProviderEditorSeed(null) },
                    onEdit = { editor = ProviderEditorSeed(it) },
                    onRetry = {
                        scope.launch {
                            loading = true
                            loadError = null
                            runCatching { session.open() }
                                .onSuccess { config = it }
                                .onFailure { loadError = it.message ?: it.javaClass.simpleName }
                            loading = false
                        }
                    },
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

private data class ProviderEditorSeed(val provider: LocalProviderConfig?)

@Composable
private fun ProviderList(
    loading: Boolean,
    error: String?,
    config: LocalKernelConfig?,
    keyedProviderIDs: Set<String>,
    onAdd: () -> Unit,
    onEdit: (LocalProviderConfig) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        DialogHeader(
            title = stringResource(R.string.localagent_models_title),
            onClose = onDismiss,
        )
        when {
            loading -> Row(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.localagent_models_loading))
            }

            error != null -> Column(Modifier.padding(20.dp)) {
                Text(error, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onRetry) {
                    Text(stringResource(R.string.retry))
                }
            }

            else -> {
                val providers = config?.providers.orEmpty()
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (providers.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.localagent_models_empty),
                                modifier = Modifier.padding(20.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(providers, key = { it.id }) { provider ->
                        val isDefault = config?.defaultModel?.provider == provider.id
                        val hasKey = provider.id in keyedProviderIDs
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        provider.name,
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isDefault) {
                                        Spacer(Modifier.width(6.dp))
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = stringResource(R.string.localagent_models_default),
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                Text(
                                    provider.baseUrl,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!hasKey) {
                                    Text(
                                        stringResource(R.string.localagent_models_no_key),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            TextButton(onClick = { onEdit(provider) }) {
                                Text(stringResource(R.string.localagent_models_edit))
                            }
                        }
                        HorizontalDivider()
                    }
                    item {
                        Button(
                            onClick = onAdd,
                            modifier = Modifier.fillMaxWidth().padding(18.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.localagent_models_add))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderEditor(
    session: LocalModelSettingsSession,
    seed: ProviderEditorSeed,
    hasSavedKey: Boolean,
    defaultModelID: String?,
    onBack: () -> Unit,
    onSaved: (LocalKernelConfig) -> Unit,
) {
    val provider = seed.provider
    var name by remember(provider?.id) { mutableStateOf(provider?.name.orEmpty()) }
    var address by remember(provider?.id) { mutableStateOf(provider?.baseUrl.orEmpty()) }
    var apiKey by remember(provider?.id) { mutableStateOf("") }
    var models by remember(provider?.id) { mutableStateOf(provider?.models?.map { it.id }.orEmpty()) }
    var manualModel by remember(provider?.id) { mutableStateOf("") }
    var defaultID by remember(provider?.id, defaultModelID) { mutableStateOf(defaultModelID) }
    var testing by remember { mutableStateOf(false) }
    var testSucceeded by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var modelMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val selectedModels = if (models.isNotEmpty()) models else manualModel.trim().let {
        if (it.isEmpty()) emptyList() else listOf(it)
    }

    Column(Modifier.fillMaxSize()) {
        DialogHeader(
            title = stringResource(
                if (provider == null) R.string.localagent_models_new else R.string.localagent_models_edit_title,
            ),
            onClose = onBack,
            leading = {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.localagent_models_back),
                    )
                }
            },
        )
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.localagent_models_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text(stringResource(R.string.localagent_models_address)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = {
                    Text(
                        stringResource(
                            if (hasSavedKey) R.string.localagent_models_key_saved
                            else R.string.localagent_models_key,
                        ),
                    )
                },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        if (apiKey.isBlank() && !hasSavedKey) {
                            message = context.getString(R.string.localagent_models_missing_key)
                            return@OutlinedButton
                        }
                        scope.launch {
                            testing = true
                            testSucceeded = false
                            message = null
                            session.testModels(address, apiKey, provider?.id)
                                .onSuccess { ids ->
                                    models = ids
                                    defaultID = defaultID?.takeIf { it in ids } ?: ids.firstOrNull()
                                    testSucceeded = true
                                }
                                .onFailure { error ->
                                    message = modelListMessage(context, error)
                                }
                            testing = false
                        }
                    },
                    enabled = !testing && address.isNotBlank(),
                ) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.localagent_models_test))
                }
            }
            if (message != null) {
                Text(
                    message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (testSucceeded) {
                Text(
                    if (models.isEmpty()) {
                        stringResource(R.string.localagent_models_connected_empty)
                    } else {
                        stringResource(R.string.localagent_models_connected, models.size)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (models.isEmpty()) {
                OutlinedTextField(
                    value = manualModel,
                    onValueChange = {
                        manualModel = it
                        defaultID = it.trim().takeIf(String::isNotEmpty)
                    },
                    label = { Text(stringResource(R.string.localagent_models_manual)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Box {
                    OutlinedButton(onClick = { modelMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            defaultID ?: stringResource(R.string.localagent_models_choose_default),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                        for (id in models) {
                            DropdownMenuItem(
                                text = { Text(id) },
                                onClick = {
                                    defaultID = id
                                    modelMenu = false
                                },
                            )
                        }
                    }
                }
            }
            if (provider != null) {
                OutlinedButton(
                    onClick = { confirmingDelete = true },
                    enabled = !saving,
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.localagent_models_delete))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(18.dp),
        ) {
            TextButton(onClick = onBack, enabled = !saving) {
                Text(stringResource(R.string.cancel))
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = {
                    val draft = LocalProviderDraft(
                        name = name,
                        baseURL = address,
                        apiKey = apiKey,
                        modelIDs = selectedModels,
                        existingID = provider?.id,
                    )
                    val problem = draft.validate(requiringKey = !(hasSavedKey && apiKey.isBlank()))
                    if (problem != null) {
                        message = problemMessage(context, problem)
                        return@Button
                    }
                    scope.launch {
                        saving = true
                        message = null
                        runCatching {
                            session.save(draft, defaultID ?: selectedModels.firstOrNull())
                            session.reload()
                        }.onSuccess(onSaved)
                            .onFailure { message = it.message ?: it.javaClass.simpleName }
                        saving = false
                    }
                },
                enabled = !saving,
            ) {
                if (saving) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(R.string.localagent_models_save))
            }
        }
    }

    if (confirmingDelete && provider != null) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(R.string.localagent_models_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        scope.launch {
                            saving = true
                            runCatching {
                                session.remove(provider.id)
                                session.reload()
                            }.onSuccess(onSaved)
                                .onFailure { message = it.message ?: it.javaClass.simpleName }
                            saving = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.localagent_models_delete_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun DialogHeader(
    title: String,
    onClose: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        IconButton(onClick = onClose, modifier = Modifier.size(42.dp)) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.localagent_models_close))
        }
    }
    HorizontalDivider()
}

private fun modelListMessage(context: android.content.Context, error: Throwable): String = when (error) {
    LocalModelListFailure.Unauthorized -> context.getString(R.string.localagent_models_key_rejected)
    LocalModelListFailure.MissingEndpoint -> context.getString(R.string.localagent_models_missing_endpoint)
    LocalModelListFailure.Unreachable -> context.getString(R.string.localagent_models_unreachable)
    LocalModelListFailure.Unreadable -> context.getString(R.string.localagent_models_unreadable)
    is LocalModelListFailure.Server -> context.getString(R.string.localagent_models_server_error, error.status)
    else -> error.message ?: error.javaClass.simpleName
}

private fun problemMessage(context: android.content.Context, problem: LocalProviderDraft.Problem): String = when (problem) {
    LocalProviderDraft.Problem.MISSING_ADDRESS -> context.getString(R.string.localagent_models_missing_address)
    LocalProviderDraft.Problem.INVALID_ADDRESS -> context.getString(R.string.localagent_models_invalid_address)
    LocalProviderDraft.Problem.MISSING_KEY -> context.getString(R.string.localagent_models_missing_key)
    LocalProviderDraft.Problem.MISSING_MODEL -> context.getString(R.string.localagent_models_missing_model)
}
