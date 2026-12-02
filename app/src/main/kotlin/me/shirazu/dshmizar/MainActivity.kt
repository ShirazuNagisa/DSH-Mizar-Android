package me.shirazu.dshmizar

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.shirazu.dshmizar.push.EXTRA_SESSION_ID
import me.shirazu.dshmizar.push.Notifications
import me.shirazu.dshmizar.push.PushApprovalExecutor
import me.shirazu.dshmizar.push.PushApprovalResult
import me.shirazu.dshmizar.push.PushApprovalTarget
import me.shirazu.dshmizar.push.PushNavigationTarget
import me.shirazu.dshmizar.push.PushNotificationExtras
import me.shirazu.dshmizar.push.PushPairIdentity
import me.shirazu.dshmizar.push.pushIdentity
import me.shirazu.dshmizar.push.pushStateStore
import me.shirazu.dshmizar.store.FileSessionIndexStore
import me.shirazu.dshmizar.store.ScopedPairings
import me.shirazu.dshmizar.ui.MizarTheme
import me.shirazu.dshmizar.ui.RootScreen
import me.shirazu.mizar.kit.ApprovalOutcome

/**
 * The single activity.
 *
 * Three entry points land here besides the launcher: a `mizar://pair?...` deep
 * link, a `mizar://auth?...` link from the GitHub landing page, and a
 * notification tap carrying a session id.
 */
class MainActivity : ComponentActivity() {

    private val model: AppViewModel by viewModels()

    /** A pairing or sign-in URI the UI has not consumed yet. */
    private var incomingUri by mutableStateOf<String?>(null)

    private var awaitingPushApproval: PushApprovalTarget? = null
    private val pushState by lazy { pushStateStore(applicationContext) }

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* refused is fine */ }

    private val confirmPushApproval =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val target = awaitingPushApproval
            awaitingPushApproval = null
            if (target != null && result.resultCode == Activity.RESULT_OK) {
                executePushApproval(target)
            } else if (target != null) {
                Toast.makeText(this, R.string.push_approval_cancelled, Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Notifications.ensureChannel(this)
        askForNotificationPermission()

        // Only on a cold start: a rotation must not reconnect a second time.
        if (savedInstanceState == null) {
            model.start()
            readIntent(intent)
        } else {
            awaitingPushApproval = savedInstanceState.restorePushApproval()
        }

        setContent {
            val state by model.state.collectAsState()
            MizarTheme(mode = state.themeMode) {
                RootScreen(
                    model = model,
                    incomingUri = incomingUri,
                    onUriHandled = { incomingUri = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        awaitingPushApproval?.let { target ->
            outState.putBoolean(STATE_AWAITING_PUSH_APPROVAL, true)
            outState.putString(STATE_PUSH_SERVER, target.identity.server)
            outState.putString(STATE_PUSH_HOST, target.identity.hostId)
            outState.putString(STATE_PUSH_DEVICE, target.identity.deviceId)
            outState.putString(STATE_PUSH_EVENT, target.eventId)
            outState.putString(STATE_PUSH_SESSION, target.sessionId)
            outState.putString(STATE_PUSH_REQUEST, target.requestId)
            outState.putString(STATE_PUSH_OUTCOME, target.outcome.wire)
        }
        super.onSaveInstanceState(outState)
    }

    /** Foreground, so the host stops notifying this device about what it is looking at. */
    override fun onStart() {
        super.onStart()
        model.setPresence(true); me.shirazu.dshmizar.push.ConnectionService.start(this, getString(R.string.link_connecting))
        model.refreshAccountOnForeground()
        // Banners are served by the relay over their own socket; it is only worth
        // holding while a person can see the screen.
        model.announcementsForeground(true)
    }

    override fun onStop() {
        // The service deliberately survives this: going to the background is the
        // case it exists for. It stops in onDestroy, when the task really ends.
        model.setPresence(false)
        model.announcementsForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        // Only a finishing activity means the connection is going away; a rotation
        // or a configuration change must not drop the keep-alive.
        if (isFinishing) me.shirazu.dshmizar.push.ConnectionService.stop(this)
        super.onDestroy()
    }

    private fun readIntent(intent: Intent?) {
        if (intent?.hasExtra(PushNotificationExtras.SCHEMA) == true) {
            readPushIntent(intent)
            return
        }
        val uri = intent?.data
        when {
            // Split by host: every mizar:// link used to be treated as a pairing
            // code, which silently swallowed the sign-in callback. `github` is the
            // relay 0.3.x spelling; `auth` is the older one, kept so an app that
            // was already on a phone during the upgrade still finishes its flow.
            uri?.scheme == "mizar" &&
                (uri.host == "pair" || uri.host == "auth" || uri.host == "account" || uri.host == "github") ->
                incomingUri = uri.toString()
            else -> intent?.getStringExtra(EXTRA_SESSION_ID)?.let(::openLegacySession)
        }
    }

    private fun readPushIntent(intent: Intent) {
        val target = intent.pushNavigationTarget() ?: return
        lifecycleScope.launch {
            val current = withContext(Dispatchers.IO) {
                ScopedPairings.load(applicationContext).any { host ->
                    host.pushIdentity() == target.identity
                }
            }
            if (!current) {
                Toast.makeText(this@MainActivity, R.string.push_approval_unavailable, Toast.LENGTH_SHORT).show()
                return@launch
            }
            continuePushIntent(intent, target)
        }
    }

    private fun continuePushIntent(intent: Intent, target: PushNavigationTarget) {
        val outcome = intent.getStringExtra(PushNotificationExtras.APPROVAL_OUTCOME)
            ?.let { wire -> ApprovalOutcome.entries.firstOrNull { it.wire == wire } }
        val requestId = target.requestId
        if (outcome == null || requestId == null) {
            openNamespacedPush(target)
            return
        }

        val approval = PushApprovalTarget(
            identity = target.identity,
            eventId = target.eventId,
            sessionId = target.sessionId,
            requestId = requestId,
            outcome = outcome,
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            // API 26-30 have no native credential-confirmation contract suitable
            // for this flow. Land on the detailed approval card instead.
            Toast.makeText(this, R.string.push_approval_review, Toast.LENGTH_SHORT).show()
            openNamespacedPush(target)
            return
        }

        val keyguard = getSystemService(KeyguardManager::class.java)
        val confirmation = keyguard
            ?.takeIf { it.isDeviceSecure }
            ?.createConfirmDeviceCredentialIntent(
                getString(R.string.push_approval_auth_title),
                getString(R.string.push_approval_auth_detail),
            )
        if (confirmation == null) {
            Toast.makeText(this, R.string.push_approval_review, Toast.LENGTH_SHORT).show()
            openNamespacedPush(target)
            return
        }
        awaitingPushApproval = approval
        confirmPushApproval.launch(confirmation)
    }

    private fun openNamespacedPush(target: PushNavigationTarget) {
        model.openPushSession(
            identity = target.identity,
            sessionId = target.sessionId,
            onAccepted = {
                pushState.claimNavigation(target.identity, target.eventId)
            },
        )
    }

    private fun executePushApproval(target: PushApprovalTarget) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                PushApprovalExecutor(applicationContext).execute(target)
            }
            val message = when (result) {
                PushApprovalResult.Answered -> R.string.push_approval_answered
                PushApprovalResult.AlreadyHandled -> R.string.push_approval_already_handled
                PushApprovalResult.NotPending -> R.string.push_approval_expired
                PushApprovalResult.NeedsReview -> R.string.push_approval_review
                PushApprovalResult.PairingMissing,
                PushApprovalResult.HostUnreachable,
                is PushApprovalResult.Failed,
                -> R.string.push_approval_unavailable
            }
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            if (result == PushApprovalResult.NeedsReview) {
                val target = PushNavigationTarget(
                    identity = target.identity,
                    eventId = target.eventId,
                    sessionId = target.sessionId,
                    requestId = target.requestId,
                )
                openNamespacedPush(target)
            }
        }
    }

    /**
     * Old relay messages contain only a session id. Route only when every local
     * record points at one computer. Multiple possible hosts get an explicit picker.
     */
    private fun openLegacySession(sessionId: String) {
        lifecycleScope.launch {
            val indexStore = FileSessionIndexStore(applicationContext)
            val hosts = withContext(Dispatchers.IO) { ScopedPairings.load(applicationContext) }
            if (hosts.isEmpty()) return@launch

            val live = model.state.value
            val liveCandidate = live.host?.takeIf { host ->
                hosts.any { it.storageKey == host.storageKey } &&
                live.sessions.any { it.sessionId == sessionId }
            }
            val candidates = buildList {
                if (liveCandidate != null) add(liveCandidate)
                for (host in hosts) {
                    if (host.storageKey in map { it.storageKey }) continue
                    val index = indexStore.load(host.storageKey) ?: continue
                    if (index.sessions.any { it.sessionId == sessionId }) add(host)
                }
            }

            when {
                candidates.size == 1 -> {
                    val host = candidates.single()
                    model.openPushSession(host.pushIdentity(), sessionId)
                }

                candidates.isEmpty() && hosts.size == 1 -> {
                    model.openPushSession(hosts.single().pushIdentity(), sessionId)
                }

                candidates.isEmpty() -> chooseLegacyHost(hosts)
                else -> AlertDialog.Builder(this@MainActivity)
                    .setTitle(R.string.push_choose_host)
                    .setItems(
                        candidates.map { "${it.displayName} · $sessionId" }.toTypedArray(),
                    ) { _, index ->
                        val host = candidates[index]
                        model.openPushSession(host.pushIdentity(), sessionId)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun chooseLegacyHost(hosts: List<me.shirazu.mizar.kit.PairedHost>) {
        AlertDialog.Builder(this)
            .setTitle(R.string.push_choose_host)
            .setItems(hosts.map { it.displayName }.toTypedArray()) { _, index ->
                model.openPushSession(hosts[index].pushIdentity(), null)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun Intent.pushNavigationTarget(): PushNavigationTarget? {
        if (getStringExtra(PushNotificationExtras.SCHEMA) != me.shirazu.dshmizar.push.ANDROID_PUSH_SCHEMA) {
            return null
        }
        val server = requiredPushExtra(PushNotificationExtras.SERVER) ?: return null
        val hostId = requiredPushExtra(PushNotificationExtras.HOST_ID) ?: return null
        val deviceId = requiredPushExtra(PushNotificationExtras.DEVICE_ID) ?: return null
        val eventId = requiredPushExtra(PushNotificationExtras.EVENT_ID) ?: return null
        return PushNavigationTarget(
            identity = PushPairIdentity(server, hostId, deviceId),
            eventId = eventId,
            sessionId = getStringExtra(PushNotificationExtras.SESSION_ID)?.takeIf { it.isNotBlank() },
            requestId = getStringExtra(PushNotificationExtras.REQUEST_ID)?.takeIf { it.isNotBlank() },
        )
    }

    private fun Intent.requiredPushExtra(key: String): String? =
        getStringExtra(key)?.takeIf { it.isNotBlank() }

    /**
     * Ask for notification permission once, where the operator can see why.
     *
     * Below Android 13 there is nothing to ask: the permission is granted at install
     * time, and the app already declares it.
     */
    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun Bundle.restorePushApproval(): PushApprovalTarget? {
        if (!getBoolean(STATE_AWAITING_PUSH_APPROVAL, false)) return null
        val server = getString(STATE_PUSH_SERVER)?.takeIf(String::isNotBlank) ?: return null
        val hostId = getString(STATE_PUSH_HOST)?.takeIf(String::isNotBlank) ?: return null
        val deviceId = getString(STATE_PUSH_DEVICE)?.takeIf(String::isNotBlank) ?: return null
        val eventId = getString(STATE_PUSH_EVENT)?.takeIf(String::isNotBlank) ?: return null
        val requestId = getString(STATE_PUSH_REQUEST)?.takeIf(String::isNotBlank) ?: return null
        val outcome = getString(STATE_PUSH_OUTCOME)?.let { wire ->
            ApprovalOutcome.entries.firstOrNull { it.wire == wire }
        } ?: return null
        return PushApprovalTarget(
            identity = PushPairIdentity(server, hostId, deviceId),
            eventId = eventId,
            sessionId = getString(STATE_PUSH_SESSION)?.takeIf(String::isNotBlank),
            requestId = requestId,
            outcome = outcome,
        )
    }

    private companion object {
        const val STATE_AWAITING_PUSH_APPROVAL = "push.approval.awaiting"
        const val STATE_PUSH_SERVER = "push.approval.server"
        const val STATE_PUSH_HOST = "push.approval.host"
        const val STATE_PUSH_DEVICE = "push.approval.device"
        const val STATE_PUSH_EVENT = "push.approval.event"
        const val STATE_PUSH_SESSION = "push.approval.session"
        const val STATE_PUSH_REQUEST = "push.approval.request"
        const val STATE_PUSH_OUTCOME = "push.approval.outcome"
    }
}
