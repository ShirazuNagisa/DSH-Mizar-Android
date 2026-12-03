package me.shirazu.dshmizar.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.shirazu.dshmizar.AppViewModel
import me.shirazu.dshmizar.ui.design.mizarPerform
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.UiState
import me.shirazu.dshmizar.ui.MizarColors
import me.shirazu.dshmizar.ui.modelLabel
import me.shirazu.dshmizar.ui.design.AnchoredPopover
import me.shirazu.dshmizar.ui.design.Corner
import me.shirazu.dshmizar.ui.design.Glass
import me.shirazu.dshmizar.ui.design.MizarMarkConnecting
import me.shirazu.dshmizar.ui.design.Radius
import me.shirazu.dshmizar.ui.design.glassCard
import me.shirazu.dshmizar.ui.design.pressable
import me.shirazu.dshmizar.ui.design.shapedClickable
import me.shirazu.dshmizar.ui.conversation.ModelPickerContent
import me.shirazu.mizar.kit.ModelSelection
import me.shirazu.dshmizar.ui.settings.NewSessionDialog
import androidx.compose.animation.core.animateFloatAsState
import me.shirazu.dshmizar.ui.design.Motion
import me.shirazu.dshmizar.ui.localagent.LocalWorkspaceDialog

/**
 * The conversation pane with no conversation in it -- which is a place to start
 * one, not an empty screen. Ported from iOS `Views/Shell/HomeView.swift`: the
 * computer's name, the mark lighting up dot-outward as if finding it, and the
 * composer, ready. Sending starts a session in the chosen workspace with those
 * words as its first prompt.
 */
@Composable
fun HomeView(
    model: AppViewModel,
    state: UiState,
    onOpenSidebar: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    // Where the new session will work. Defaults to the first workspace, and
    // follows the list if the choice disappears.
    var workspace by remember { mutableStateOf<String?>(null) }
    var creatingLocalWorkspace by remember { mutableStateOf(false) }
    // The host's workspaces are the authority on what can be started and what each
    // workspace is called; the session-derived groups are only a fallback for a
    // host whose `workspace.list` this app could not read.
    val choices = if (state.workspaces.isNotEmpty()) {
        state.workspaces.map { it.path to it.title }
    } else {
        state.groups.map { it.path to it.title }
    }
    if (workspace == null || choices.none { it.first == workspace }) {
        workspace = choices.firstOrNull()?.first
    }
    LaunchedEffect(Unit) { model.loadCatalogs() }
    // The usage history belongs to the computer, so it is read once per connection
    // rather than on every visit to the home screen.
    LaunchedEffect(state.host?.storageKey) {
        if (state.host != null) model.loadUsageOverview()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Spacer(Modifier.weight(1f))
        // The greeting.
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MizarMarkConnecting(modifier = Modifier.width(64.dp))
            Spacer(Modifier.height(18.dp))
            // A word for the hour before the machine's name: the console greets
            // the operator, not the other way round.
            Text(
                text = stringResource(
                    when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) {
                        in 5..11 -> R.string.greeting_morning
                        in 12..17 -> R.string.greeting_afternoon
                        in 18..22 -> R.string.greeting_evening
                        else -> R.string.greeting_night
                    },
                ),
                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.2.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = state.host?.displayName ?: stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.home_ask),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            // The list is a swipe away; the button says so for anyone who has
            // not learned the gesture yet.
            Spacer(Modifier.height(10.dp))
            androidx.compose.material3.TextButton(onClick = onOpenSidebar) {
                Text(stringResource(R.string.show_sidebar))
            }
        }
        // The computer's work, as figures: only when the host answered, so a build
        // talking to an older computer draws nothing rather than a row of zeroes.
        if (state.usageOverview != null || state.usageLoading) {
            HomeUsage(
                overview = state.usageOverview,
                loading = state.usageLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(top = 14.dp),
            )
        }
        Spacer(Modifier.weight(1f))

        if (choices.isEmpty()) {
            Text(
                stringResource(R.string.home_no_workspaces),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                textAlign = TextAlign.Center,
            )
        }

        // The composer, ready: type, choose where the work happens, send. The
        // field is its own slab with the send key at its right end; the
        // workspace menu is the company's row a breath below, as in the session.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .padding(bottom = 14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassCard(radius = Radius.xl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (draft.isEmpty()) {
                        Text(
                            stringResource(R.string.composer_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 20.dp),
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        maxLines = 8,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                val target = workspace
                                if (target != null && draft.isNotBlank()) {
                                    haptics.mizarPerform(HapticFeedbackType.LongPress)
                                    val text = draft
                                    draft = ""
                                    model.createSessionWithPrompt(target, text)
                                }
                            },
                        ),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .wrapContentHeight(Alignment.CenterVertically)
                            .padding(start = 20.dp),
                    )
                }
                val canSend = workspace != null && draft.isNotBlank()
                val scale by animateFloatAsState(if (canSend) 1f else 0.92f, Motion.pick(Motion.bouncy()), label = "homeSend")
                Box(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(34.dp)
                        .scale(scale)
                        .clip(CircleShape)
                        .background(
                            if (canSend) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        )
                        .pressable(scale = 0.88f)
                        .clickable(enabled = canSend) {
                            val target = workspace ?: return@clickable
                            haptics.mizarPerform(HapticFeedbackType.LongPress)
                            val text = draft
                            draft = ""
                            model.createSessionWithPrompt(target, text)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.send),
                        tint = if (canSend) MizarColors.OnAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WorkspaceMenu(
                    choices = choices,
                    selected = workspace,
                    state = state,
                    model = model,
                    onSelect = { workspace = it },
                    onCreateLocalWorkspace = { creatingLocalWorkspace = true },
                )
                Spacer(Modifier.weight(1f))
                HomeModelPill(state = state, onChoose = { model.setHomeModel(it) })
            }
        }
    }
    if (creatingLocalWorkspace && state.localAgentActive) {
        LocalWorkspaceDialog(
            model = model,
            onDismiss = { creatingLocalWorkspace = false },
            onCreated = { path ->
                creatingLocalWorkspace = false
                workspace = path
            },
        )
    }
}

/** One button, labelled with its choice, opening the list of workspaces; the
 *  "somewhere else" window grows out of the same button. */
@Composable
private fun WorkspaceMenu(
    choices: List<Pair<String, String>>,
    selected: String?,
    state: UiState,
    model: AppViewModel,
    onSelect: (String) -> Unit,
    onCreateLocalWorkspace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    var choosingOther by remember { mutableStateOf(false) }
    val title = choices.firstOrNull { it.first == selected }?.second
        ?: stringResource(R.string.choose_workspace)

    Box(modifier) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .background(Glass.fill(), Corner.lg)
                .border(Glass.Hairline, MaterialTheme.colorScheme.outlineVariant, Corner.lg)
                .pressable()
                .shapedClickable(Corner.lg) { open = true }
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Place,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                title,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // A dropdown's measure -- as wide as its widest workspace, no nudge off the
        // chip -- in the windows' clothes, so every window in the app is one kind.
        AnchoredPopover(
            expanded = open,
            onDismiss = { open = false },
            width = Dp.Unspecified,
            offset = DpOffset.Zero,
        ) {
            for ((path, name) in choices) {
                DropdownMenuItem(
                    text = { Text(name) },
                    trailingIcon = {
                        if (path == selected) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    onClick = {
                        onSelect(path)
                        open = false
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.somewhere_else)) },
                onClick = {
                    open = false
                    choosingOther = true
                },
            )
            if (state.localAgentActive) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.localagent_workspace_create_menu)) },
                    onClick = {
                        open = false
                        onCreateLocalWorkspace()
                    },
                )
            }
        }
        AnchoredPopover(
            expanded = choosingOther,
            onDismiss = { choosingOther = false },
        ) {
            NewSessionDialog(
                state = state,
                onDismiss = { choosingOther = false },
                onCreate = { cwd ->
                    choosingOther = false
                    model.createSession(cwd)
                },
            )
        }
    }
}

/**
 * The model the new session will start on, before there is a session to point
 * `session.model.set` at. Kept as its own control so the choice is visible on the
 * home screen rather than applied silently after the fact, as on iOS 0.9.4.
 */
@Composable
private fun HomeModelPill(
    state: UiState,
    onChoose: (ModelSelection) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val chosen = state.newSessionModel ?: state.modelCatalog?.defaultSelection
    val label = modelLabel(chosen, state.modelCatalog) ?: stringResource(R.string.model)

    Box {
        Row(
            modifier = Modifier
                .height(32.dp)
                .background(Glass.fill(), Corner.lg)
                .border(Glass.Hairline, MaterialTheme.colorScheme.outlineVariant, Corner.lg)
                .pressable()
                .shapedClickable(Corner.lg) { open = true }
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Memory,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AnchoredPopover(
            expanded = open,
            onDismiss = { open = false },
            title = stringResource(R.string.model),
        ) {
            ModelPickerContent(
                state = state,
                onChoose = { selection ->
                    onChoose(selection)
                    open = false
                },
                homeChoice = state.newSessionModel,
            )
        }
    }
}
