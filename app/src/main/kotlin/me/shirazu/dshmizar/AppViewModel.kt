package me.shirazu.dshmizar

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.shirazu.dshmizar.domain.ActivityCoordinator
import me.shirazu.dshmizar.domain.AttachmentCoordinator
import me.shirazu.dshmizar.domain.AccountCoordinator
import me.shirazu.dshmizar.domain.AdoptionPlan
import me.shirazu.dshmizar.domain.CONVERSATION_FULL_PAGE
import me.shirazu.dshmizar.domain.CONVERSATION_REFRESH_PAGE
import me.shirazu.dshmizar.domain.ConnectionMonitor
import me.shirazu.dshmizar.domain.ConversationCoordinator
import me.shirazu.dshmizar.domain.ConversationPrefetch
import me.shirazu.dshmizar.domain.ComposerInputCoordinator
import me.shirazu.dshmizar.domain.SendCoordinator
import me.shirazu.dshmizar.domain.ReconnectCoordinator
import me.shirazu.dshmizar.domain.RouteOutcome
import me.shirazu.dshmizar.domain.RouteRace
import me.shirazu.dshmizar.domain.SessionIndexCoordinator
import me.shirazu.dshmizar.domain.SocketTitlesLink
import me.shirazu.dshmizar.domain.SocketConversationLink
import me.shirazu.dshmizar.domain.SocketMonitor
import me.shirazu.dshmizar.domain.SocketSendLink
import me.shirazu.dshmizar.domain.Text
import me.shirazu.dshmizar.domain.NotificationCoordinator
import me.shirazu.dshmizar.domain.InteractionsCoordinator
import me.shirazu.dshmizar.domain.SocketInteractionsLink
import me.shirazu.dshmizar.domain.LinkOwnership
import me.shirazu.dshmizar.domain.LiveTurnCoordinator
import me.shirazu.dshmizar.domain.FlowStateStore
import me.shirazu.dshmizar.domain.HostPromptEnhanceIntent
import me.shirazu.dshmizar.domain.HostPromptEnhancement
import me.shirazu.dshmizar.domain.HostToolsCoordinator
import me.shirazu.dshmizar.domain.SettingsCoordinator
import me.shirazu.dshmizar.domain.StashCoordinator
import me.shirazu.dshmizar.domain.StashDeferredReason
import me.shirazu.dshmizar.domain.SocketActivityLink
import me.shirazu.dshmizar.domain.SocketHostToolsLink
import me.shirazu.dshmizar.domain.SocketSettingsLink
import me.shirazu.dshmizar.domain.PreferencesCoordinator
import me.shirazu.dshmizar.domain.storedPreferences
import me.shirazu.dshmizar.push.PushTokens
import me.shirazu.dshmizar.push.AndroidPushNotifications
import me.shirazu.dshmizar.push.PushPairIdentity
import me.shirazu.dshmizar.push.pushIdentity
import me.shirazu.dshmizar.push.ConnectionService
import me.shirazu.dshmizar.push.LiveTurn
import me.shirazu.dshmizar.push.LiveTurnCommands
import me.shirazu.dshmizar.push.Notifications
import me.shirazu.dshmizar.store.ActivityStore
import me.shirazu.dshmizar.store.FileAgentSkillStore
import me.shirazu.dshmizar.store.SharedPreferencesComposerDraftStore
import me.shirazu.dshmizar.store.ConversationCache
import me.shirazu.dshmizar.store.EncryptedAccountStore
import me.shirazu.mizar.kit.account.AccountClient
import me.shirazu.mizar.kit.account.AccountIdentity
import me.shirazu.mizar.kit.account.AccountNotice
import me.shirazu.mizar.kit.account.AccountSession
import me.shirazu.mizar.kit.account.AccountStoring
import me.shirazu.dshmizar.ui.ThemeMode
import me.shirazu.dshmizar.store.EncryptedCredentialStore
import me.shirazu.dshmizar.store.FileSessionIndexStore
import me.shirazu.mizar.kit.AcceptanceResult
import me.shirazu.mizar.kit.ApprovalOutcome
import me.shirazu.mizar.kit.ArchiveSessionResult
import me.shirazu.mizar.kit.AttachmentCapabilities
import me.shirazu.mizar.kit.AttachmentUploader
import me.shirazu.mizar.kit.attachmentRpc
import me.shirazu.mizar.kit.Conversation
import me.shirazu.mizar.kit.ConversationItem
import me.shirazu.mizar.kit.ConversationTurn
import me.shirazu.mizar.kit.CreateSessionResult
import me.shirazu.mizar.kit.CredentialStore
import me.shirazu.mizar.kit.Diagnosis
import me.shirazu.mizar.kit.Diagnoses
import me.shirazu.mizar.kit.HostInfo
import me.shirazu.mizar.kit.DeliveredStateFrame
import me.shirazu.mizar.kit.FileSlice
import me.shirazu.mizar.kit.TurnStream
import me.shirazu.mizar.kit.SessionMessagesCursor
import me.shirazu.mizar.kit.SessionSyncOutcome
import me.shirazu.mizar.kit.SessionSyncRequest
import me.shirazu.mizar.kit.UsageOverview as HostUsageOverview
import me.shirazu.dshmizar.domain.AgentCatalog
import me.shirazu.dshmizar.domain.AgentEngine
import me.shirazu.dshmizar.domain.AgentScoping
import me.shirazu.dshmizar.domain.AgentSurface
import me.shirazu.dshmizar.domain.AgentTarget
import me.shirazu.dshmizar.domain.HostAgent
import me.shirazu.dshmizar.domain.LiveTurnView
import me.shirazu.dshmizar.domain.OnboardingStorageKeys
import me.shirazu.dshmizar.domain.OnboardingVersion
import me.shirazu.dshmizar.domain.UsageOverview as UsageHistory
import me.shirazu.dshmizar.domain.toAppHistory
import me.shirazu.dshmizar.domain.toUi
import me.shirazu.dshmizar.ui.conversation.ConversationImageBridge
import me.shirazu.dshmizar.ui.conversation.ConversationImagePresenter
import me.shirazu.dshmizar.ui.conversation.PictureFacts
import me.shirazu.dshmizar.ui.conversation.ComposerDictation
import me.shirazu.dshmizar.ui.conversation.ComposerLocalModel
import me.shirazu.dshmizar.ui.conversation.MlKitComposerLocalModel
import me.shirazu.dshmizar.ui.settings.SettingsFileCache
import me.shirazu.dshmizar.ui.settings.SettingsTopic
import me.shirazu.dshmizar.domain.AnnouncementAction
import me.shirazu.dshmizar.domain.AnnouncementBannerState
import me.shirazu.dshmizar.domain.AnnouncementCoordinator
import me.shirazu.dshmizar.domain.AnnouncementFeed
import me.shirazu.dshmizar.domain.AnnouncementPreferenceStore
import me.shirazu.dshmizar.domain.SurveyCoordinator
import me.shirazu.dshmizar.domain.SurveysUiState
import me.shirazu.mizar.kit.account.AnnouncementClient
import me.shirazu.mizar.kit.probeHostId
import me.shirazu.dshmizar.ui.Format
import me.shirazu.mizar.kit.MizarConnection
import me.shirazu.mizar.kit.ModelCatalog
import me.shirazu.mizar.kit.ModelSelection
import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.PairingTarget
import me.shirazu.mizar.kit.PairingClient
import me.shirazu.mizar.kit.PairingFailure
import me.shirazu.mizar.kit.PairingRoute
import me.shirazu.mizar.kit.HostRelay
import me.shirazu.mizar.kit.RelaySetResult
import me.shirazu.mizar.kit.RelayTier
import me.shirazu.mizar.kit.label
import me.shirazu.mizar.kit.ProtocolLog
import me.shirazu.mizar.kit.SyncProgress
import me.shirazu.mizar.kit.PendingInteractions
import me.shirazu.mizar.kit.PermissionCatalog
import me.shirazu.mizar.kit.QuestionAnswer
import me.shirazu.mizar.kit.SessionActivityResult
import me.shirazu.mizar.kit.SessionIndexStore
import me.shirazu.mizar.kit.SessionListResult
import kotlinx.serialization.json.contentOrNull
import me.shirazu.mizar.kit.SessionMessagesResult
import me.shirazu.mizar.kit.SessionRow
import me.shirazu.mizar.kit.SessionStatsFrame
import me.shirazu.mizar.kit.SessionStatsResult
import me.shirazu.mizar.kit.OkHttpStashTransport
import me.shirazu.mizar.kit.StashCache
import me.shirazu.mizar.kit.StashCacheState
import me.shirazu.mizar.kit.StashConversationProjection
import me.shirazu.mizar.kit.StashFileStore
import me.shirazu.mizar.kit.ServerFrame
import me.shirazu.mizar.kit.SelfHostedDesktop
import me.shirazu.mizar.kit.SelfHostedDirectoryClient
import me.shirazu.mizar.kit.ServerMode
import me.shirazu.mizar.kit.ServerProbe
import me.shirazu.mizar.kit.ServerProbeError
import me.shirazu.mizar.kit.ServerScope
import me.shirazu.mizar.kit.ServerSelection
import me.shirazu.mizar.kit.WorkspaceGroup
import me.shirazu.mizar.kit.WorkspaceListResult
import me.shirazu.mizar.kit.WorkspaceRow
import me.shirazu.mizar.kit.get
import me.shirazu.mizar.kit.intValue
import me.shirazu.mizar.kit.jsonBool
import me.shirazu.mizar.kit.jsonString
import java.io.IOException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Which screen the app is on, which is a property of the connection rather than of navigation. */
enum class Phase { LAUNCHING, UNPAIRED, CONNECTING, READY, FAILED }

/** Which part of the first pairing is running, for the connecting screen. */
enum class PairingStage { PAIRING, SYNCING }

/** Where the account is, which is independent of the connection. */
enum class AccountPhase { IDLE, LOADING, READY, UNREACHABLE }

/** Which half of the signed-out form is showing. */
enum class AccountMode { SIGN_IN, REGISTER }

/**
 * The account, as the UI draws it.
 *
 * `UNREACHABLE` keeps the session: a phone on a train still shows whose account
 * it is and what plan it has. Only a 401/403 clears it, which is the one case
 * where the cached profile is known to be wrong rather than merely stale.
 */
data class AccountUiState(
    val phase: AccountPhase = AccountPhase.IDLE,
    val session: AccountSession? = null,
    val notice: AccountNotice? = null,
    val error: String? = null,
    val working: Boolean = false,
    val screenOpen: Boolean = false,
    val mode: AccountMode = AccountMode.SIGN_IN,
    /** The landing page's "type the code" fallback is showing. */
    val handoffEntry: Boolean = false,
    /** The password-reset form is showing instead of the sign-in form. */
    val resetOpen: Boolean = false,
    /** Set once the reset code has been asked for: which address, and for how long. */
    val resetChallenge: me.shirazu.mizar.kit.account.EmailChallenge? = null,
    /**
     * A registration waiting on its code. The service creates nothing until the
     * code is accepted, so the form's three fields are held here and sent again.
     */
    val pendingRegistration: PendingRegistration? = null,
    val registerChallenge: me.shirazu.mizar.kit.account.EmailChallenge? = null,
    /** The redeem-code dialog, and what the last successful redeem bought. */
    val redeemOpen: Boolean = false,
    val redeemNotice: String? = null,
    /** The computers this account can open without a pairing code. */
    val desktops: List<me.shirazu.mizar.kit.account.AccountDesktop> = emptyList(),
    val desktopsLoading: Boolean = false,
    val desktopsError: String? = null,
) {
    val profile get() = session?.profile
    val isPaid: Boolean get() = profile?.isPaid == true
}

/**
 * The balance screen's own state.
 *
 * Kept apart from the account's: the figure belongs to the computer, not to this
 * phone's login, and it is refreshed on demand rather than on every profile read.
 */
data class BalanceUiState(
    val loading: Boolean = false,
    val result: me.shirazu.mizar.kit.account.BalanceResult? = null,
    val failed: Boolean = false,
)

/**
 * The file preview screen.
 *
 * One file at a time, and the bytes are either text or an image: everything else
 * is "cannot preview here", which is a state rather than an error -- the file
 * exists and the computer can open it, this phone just cannot draw it.
 */
enum class FilePreviewFailure {
    READ,
    TOO_LARGE,
    CACHE,
    PDF,
    DOCX,
    SHARE,
}

data class FilePreviewUiState(
    val open: Boolean = false,
    /** The request that owns every asynchronous preview update. */
    val requestId: Long = 0,
    val sessionId: String? = null,
    val hostId: String? = null,
    val path: String = "",
    val name: String = "",
    val kind: FilePreviewKind = FilePreviewKind.OTHER,
    val loading: Boolean = false,
    val text: String? = null,
    val docxDocument: DocxDocument? = null,
    /** The bounded local source used by the sheet and by a one-off share copy. */
    val sourceFile: File? = null,
    /** PDF pages are rendered only when their lazy-list row approaches the viewport. */
    val pdfPages: Map<Int, android.graphics.Bitmap> = emptyMap(),
    val pdfLoadingPages: Set<Int> = emptySet(),
    val pdfFailedPages: Set<Int> = emptySet(),
    val pdfPageCount: Int = 0,
    /** The whole file's size, so a first page can say how much is missing. */
    val byteSize: Long = 0,
    /** Text is shown from the first 256 KB while sharing still uses the full source. */
    val truncated: Boolean = false,
    /** The file is real, and not something this screen can draw. */
    val unsupported: Boolean = false,
    val failure: FilePreviewFailure? = null,
    val sharing: Boolean = false,
    val shareFailure: Boolean = false,
)

/** A registration whose code has been asked for and not yet typed. */
data class PendingRegistration(val username: String, val email: String, val password: String)

/** Progress and recoverable failure for a host-confirmed cache rebuild. */
data class CacheRebuildUiState(
    val running: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val currentSessionId: String? = null,
    val failedSessionId: String? = null,
    val error: String? = null,
    val completed: Boolean = false,
)

/** Everything the UI draws. */
data class UiState(
    val phase: Phase = Phase.LAUNCHING,
    /** Set while a fresh pairing is between its steps; null once connected. */
    val pairingStage: PairingStage? = null,
    /** How far the first pairing's index warm-up has got, while it runs. */
    val syncProgress: SyncProgress? = null,
    /** Milliseconds left in that warm-up, once there is a rate to go on. */
    val syncEtaMillis: Long? = null,
    /** Showing the cached session list while the host is unreachable. */
    val offlineBrowser: Boolean = false,
    /** Titles read from the delegated children themselves, by session id. */
    val subagentTitles: Map<String, String> = emptyMap(),
    val subagentLoading: Boolean = false,
    val hosts: List<PairedHost> = emptyList(),
    val host: PairedHost? = null,
    val welcome: ServerFrame.Welcome? = null,
    val sessions: List<SessionRow> = emptyList(),
    val titles: Map<String, String> = emptyMap(),
    val workspacePaths: Set<String> = emptySet(),
    /** The workspaces the host lists now, with the names its operator gave them. */
    val workspaces: List<WorkspaceRow> = emptyList(),
    val groups: List<WorkspaceGroup> = emptyList(),
    val selectedSessionId: String? = null,
    val conversation: List<ConversationItem> = emptyList(),
    val turns: List<ConversationTurn> = emptyList(),
    val oldestSeq: Int? = null,
    val hasMore: Boolean = false,
    val exhausted: Boolean = false,
    val stats: SessionStatsFrame? = null,
    val pending: PendingInteractions? = null,
    val modelCatalog: ModelCatalog? = null,
    val permissionCatalog: PermissionCatalog? = null,
    val modelChoice: Map<String, ModelSelection> = emptyMap(),
    /** Goal, plan, Git, skills and one-shot rewrite state for the live host. */
    val hostTools: HostToolsUiState = HostToolsUiState(),
    /** The model a session started from the home screen should begin on. */
    val newSessionModel: ModelSelection? = null,
    val problem: String? = null,
    /** A dropped socket is being retried; the screen stays as it was. */
    val reconnecting: Boolean = false,
    /** Why the last connection ended, shown beside the reconnect notice. */
    val disconnectReason: String? = null,
    /** Round trip to the host, from the last poll that got an answer. */
    val latencyMillis: Long? = null,
    /** When the current link came up, for the connection panel's uptime. */
    val connectedAtMillis: Long? = null,
    /** The last few round trips, oldest first, for the panel's tiny chart. */
    val latencyHistory: List<Long> = emptyList(),
    /**
     * The host refused this phone's credential: only pairing again can help, so the
     * screen must offer that instead of a retry that cannot work.
     */
    val needsPairing: Boolean = false,
    /**
     * A pairing just succeeded and the operator has not yet been offered to name
     * the computer. Set by `pair`, cleared by `renameHost`/`dismissNaming` and by
     * switching computers: a naming prompt belongs to the pairing that raised it.
     */
    val pendingNameHostId: String? = null,
    val statsError: String? = null,
    val conversationError: String? = null,
    val loadingConversation: Boolean = false,
    val busy: Boolean = false,
    /** A refresh is in flight, so the screen can say so and refuse a second one. */
    val refreshing: Boolean = false,
    /** The log position this screen has read up to, so a refresh can ask for a delta. */
    val newestSeq: Int? = null,
    /** How the screen is lit; the settings dialog can override the system. */
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Silence finished-turn notices at night; the settings dialog owns the switch. */
    val quietHours: Boolean = false,
    /** Four independent notice categories, as in iOS. */
    val notifyCompleted: Boolean = true,
    val notifyInterrupted: Boolean = true,
    val notifyQuestions: Boolean = true,
    val notifyApprovals: Boolean = true,
    /** Master switch for every haptic in the app. */
    val hapticsEnabled: Boolean = true,
    /** Diagnostic: stretch the typewriter to eight seconds so it can be watched. */
    val slowTypewriter: Boolean = false,
    /**
     * Send a message typed while a turn is running straight to the host as a steer,
     * instead of holding it above the composer until the turn settles. Off by
     * default, like iOS 0.9.9's 「默认引导发送」.
     */
    val steerByDefault: Boolean = false,
    /** Prefer a direct LAN socket over the relay when one can be found. */
    val localNetworkFirst: Boolean = false,
    /** The live link is a direct/LAN socket rather than the relay. */
    val isLocalNetwork: Boolean = false,
    /** A LAN scan is in flight, so the connection panel can say so. */
    val lanScanning: Boolean = false,
    /** The open turn's compact activity feed; only requested on a LAN link. */
    val activity: SessionActivityResult? = null,
    val activityExpanded: Boolean = false,
    val activityLoading: Boolean = false,
    val activityLoadingOlder: Boolean = false,
    val activityError: String? = null,
    /** Attachments staged for the next prompt, uploaded in the background. */
    val attachments: List<DraftAttachment> = emptyList(),
    /** The draft and held prompt that belong to the open session. */
    val composer: ComposerInputUiState = ComposerInputUiState(),
    /** The host's advertised attachment limits, read once per connection. */
    val attachmentCapabilities: AttachmentCapabilities? = null,
    /** An upload is still running; send is refused until every draft is ready. */
    val attachmentBusy: Boolean = false,
    /** When each session was last on screen, so the list can mark what is new. */
    val seenAt: Map<String, Long> = emptyMap(),
    /** The account service, which is optional and never gates the free features. */
    val account: AccountUiState = AccountUiState(),
    val balance: BalanceUiState = BalanceUiState(),
    val filePreview: FilePreviewUiState = FilePreviewUiState(),
    /** A per-session replacement of the local session cache, when the operator asks. */
    val cacheRebuild: CacheRebuildUiState = CacheRebuildUiState(),
    /**
     * The open session's running turn, reduced from the host's state channel.
     *
     * Null when no turn is running, when nothing is selected, or when the host is
     * too old to push state frames — the screen then falls back to what the
     * transcript says, which is what it drew before the channel existed.
     */
    val liveTurn: LiveTurnView? = null,
    /** The host's usage history for the home page, or null when it cannot be read. */
    val usageOverview: UsageHistory? = null,
    val usageLoading: Boolean = false,
    val usageUpdatedAtMillis: Long? = null,
    /** The agents this computer serves, and which one this phone is scoped to. */
    val agentCatalog: AgentCatalog = AgentCatalog(),
    /** The on-device agent's status, once the picker or settings asked for it. */
    val localAgentStatus: me.shirazu.dshmizar.localagent.LocalAgentStatus? = null,
    /** The screen is talking to the phone's own kernel, not to a computer. */
    val localAgentActive: Boolean = false,
    /** The first-run guide is on screen. */
    val onboardingOpen: Boolean = false,
    /** The guide is replaying because this build is newer than the stored version. */
    val onboardingUpdate: Boolean = false,
    /** The official or self-hosted relay this app is scoped to. */
    val serverSelection: ServerSelection = ServerSelection.official,
    /** A saved choice is verified; a failed new choice cannot be left in the guide. */
    val serverReady: Boolean = true,
    val serverVerifying: Boolean = false,
    val serverError: String? = null,
    /** The current self-hosted relay's own online-computer directory. */
    val selfHostedDesktops: List<SelfHostedDesktop> = emptyList(),
    val selfHostedDesktopsLoading: Boolean = false,
    val selfHostedDesktopsError: String? = null,
) {
    /**
     * The gate iOS uses for attachments and the running turn's detail: a paying
     * account anywhere, or any account on the LAN (which costs the relay nothing).
     */
    val isSelfHosted: Boolean get() = serverSelection.isSelfHosted

    val advancedFeaturesUnlocked: Boolean get() = isSelfHosted || account.isPaid || isLocalNetwork

    /** Drop every view of the previous computer/account scope. Preferences survive. */
    fun withoutHostScope(): UiState = copy(
        phase = Phase.UNPAIRED,
        pairingStage = null,
        syncProgress = null,
        syncEtaMillis = null,
        offlineBrowser = false,
        subagentTitles = emptyMap(),
        subagentLoading = false,
        hosts = emptyList(),
        host = null,
        welcome = null,
        sessions = emptyList(),
        titles = emptyMap(),
        workspacePaths = emptySet(),
        workspaces = emptyList(),
        groups = emptyList(),
        selectedSessionId = null,
        conversation = emptyList(),
        turns = emptyList(),
        oldestSeq = null,
        hasMore = false,
        exhausted = false,
        stats = null,
        pending = null,
        modelCatalog = null,
        permissionCatalog = null,
        modelChoice = emptyMap(),
        newSessionModel = null,
        problem = null,
        reconnecting = false,
        disconnectReason = null,
        latencyMillis = null,
        connectedAtMillis = null,
        latencyHistory = emptyList(),
        needsPairing = false,
        pendingNameHostId = null,
        statsError = null,
        conversationError = null,
        loadingConversation = false,
        busy = false,
        refreshing = false,
        newestSeq = null,
        isLocalNetwork = false,
        lanScanning = false,
        activity = null,
        activityExpanded = false,
        activityLoading = false,
        activityLoadingOlder = false,
        activityError = null,
        attachments = emptyList(),
        attachmentCapabilities = null,
        attachmentBusy = false,
        seenAt = emptyMap(),
        liveTurn = null,
        usageOverview = null,
        usageLoading = false,
        usageUpdatedAtMillis = null,
        agentCatalog = AgentCatalog(),
        localAgentActive = false,
    )
}

/**
 * The app's one state holder.
 *
 * It owns the connection, the session list, the open conversation and the
 * interaction surface, because all four are views of the same socket: a fresh
 * connection invalidates every one of them together.
 *
 * Two behaviours here are ports of bugs the iOS app paid for:
 *
 *  - **A refresh that arrives while one is running is remembered, not dropped.**
 *    Dropping it made the screen ignore the operator asking it to refresh.
 *  - **A load that returns nothing on a live connection is retried once.** The first
 *    request after a launch lands while the socket is still settling, and without
 *    the retry the figures above the composer and the transcript both stay blank
 *    until the operator leaves the session and comes back.
 */
class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val credentials: CredentialStore = EncryptedCredentialStore(application)
    private val activity = ActivityStore(application)
    private val indexStore: SessionIndexStore = FileSessionIndexStore(application)
    private val conversationCache = ConversationCache(application)
    private val skillCache = FileAgentSkillStore(application)
    private val stashFileStore = StashFileStore(File(application.filesDir, "MizarStash"))
    private val stash = StashCoordinator(
        store = stashFileStore,
        sessionHeaders = { host ->
            if (_state.value.serverSelection.isSelfHosted) {
                emptyMap()
            } else {
                val accountId = _state.value.account.session?.profile?.id
                val currentScope = _state.value.serverSelection.scope(accountId)
                if (accountId == null || host.serverScope != currentScope) {
                    emptyMap()
                } else {
                    AccountIdentity.headers(
                        installId = accounts.installId,
                        token = _state.value.account.session?.token,
                        relayBaseUrl = host.baseUrl,
                        accountBaseUrl = BuildConfig.ACCOUNT_BASE_URL,
                    )
                }
            }
        },
        note = ::note,
        transport = OkHttpStashTransport(),
    )
    private val composerDrafts = SharedPreferencesComposerDraftStore(application)
    private val accounts: AccountStoring = EncryptedAccountStore(application)
    private val accountClient = AccountClient(
        baseUrl = BuildConfig.ACCOUNT_BASE_URL,
        appVersion = BuildConfig.VERSION_NAME,
    )

    private val _state = MutableStateFlow(storedPreferences(activity, activity))
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** What the domain coordinators read and write app state through. */
    private val store = FlowStateStore(_state)

    /** Host rows before stash-only inferred rows are merged into the sidebar. */
    private var hostSessionRows: List<SessionRow> = emptyList()
    /** The host whose disk-backed rows are currently allowed on screen. */
    private var hostCacheScope: String? = null

    /** The settings switches; see [PreferencesCoordinator]. */
    private val preferences = PreferencesCoordinator(store, activity)

    init {
        // The live update's stop button is a broadcast: it reaches this model through
        // a slot that exists only while the model does, so a dead process cannot be
        // asked to cancel anything and the receiver falls back to opening the app.
        LiveTurnCommands.install { sessionId ->
            cancelSession(sessionId)
            true
        }
    }

    override fun onCleared() {
        dictation.close()
        localEnhancementModel.close()
        LiveTurnCommands.install(null)
        LiveTurn.hide(getApplication())
        monitor.stopConnectionWatch()
        stopWatchers()
        localAgent.close()
        super.onCleared()
    }

    /**
     * The live socket, the epoch that identifies it, and why the last dial failed.
     *
     * The rules that used to be comments beside three separate fields -- a replaced
     * socket cannot act, and replacing comes before closing -- live in the object.
     */
    private val ownership = LinkOwnership()
    /** Bumped per settings request, so a late answer cannot overwrite a newer one. */
    private var settingsRevision = 0L
    private var localEnhancementJob: Job? = null
    private var localEnhancementRevision = 0L
    private var localEnhancementProbeJob: Job? = null
    private var localEnhancementProbeRevision = 0L
    /** Last presence we reported, re-asserted after a reconnect. */
    // False until an activity says otherwise: a process restarted in the background by
    // the foreground service is *not* being watched, and defaulting to true made the app
    // suppress exactly the notifications that restart exists to deliver.
    private var foreground = false

    /** When the screen last read the host, so returning to it can decide whether to refresh. */
    private var lastRefreshAt = 0L



    /** The app's own events, newest last, for the diagnostics export. */
    private val recentNotes = ArrayDeque<String>()

    /**
     * What crossed the wire, newest last, for the diagnostics export.
     *
     * The other half of [recentNotes]: a note says what the app decided, this says
     * whether the frame left and what came back. Bounded in the kit, so a long
     * session cannot grow it.
     */
    private val traffic = ProtocolLog()

    /** One LAN discovery at a time; a second trigger reuses the first. */
    private var lanSwitchJob: Job? = null

    /** The relay redial after a tier change, so two changes cannot stack two of them. */
    private var relaySwitchJob: Job? = null

    /**
     * The one in-flight re-read of the open conversation after a turn ended.
     *
     * Two things can say the transcript is stale -- the host's `turn.settled` event,
     * and the session list turning a row from running to idle -- and both can arrive
     * within the same second. One job, replaced never, keeps the two from fighting.
     */
    private var quietRefreshJob: Job? = null

    // ── conversation prefetch ────────────────────────────────────────────────
    //
    // iOS warms the cache for the sessions in the list with one `session.sync` batch;
    // without it, opening a session costs a full page read before anything is drawn.
    // Android reads only the open session on demand, so the list read is the natural
    // moment to warm the next few -- one throttled batch, best effort, and skipped for
    // the rest of the connection once the host says it does not know the method.

    private var prefetchJob: Job? = null
    private var prefetchedAtMillis = 0L
    private var syncUnsupported = false

    /** The sentence the permanent notice currently shows, so it is only rewritten on change. */
    private var lastLinkNotice: String? = null

    private val appVersion: String get() = BuildConfig.VERSION_NAME
    private val deviceModel: String
        get() = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" ")

    private val isSelfHosted: Boolean get() = _state.value.isSelfHosted

    // ── launch, pairing, connection ──────────────────────────────────────────

    /** Load what is stored and connect to the most recent host. */
    fun start() {
        viewModelScope.launch {
            // The first-run guide comes before anything else: it is what explains the
            // computer to a person holding a phone with no pairing code yet. An
            // upgrade replays it once when the build is newer than the stored one.
            val (guide, update) = onboardingShouldOpen()
            if (guide) _state.update { it.copy(onboardingOpen = true, onboardingUpdate = update) }
            if (isSelfHosted) {
                PushTokens.store(getApplication(), null)
                _state.update { it.copy(account = AccountUiState(phase = AccountPhase.READY)) }
            } else {
                loadAccount()
            }
            val hosts = loadScopedHosts(migrateLegacy = true)
            val host = hosts.lastOrNull()
            // The account is a hard gate, so a signed-out phone does not dial: the
            // session list is kept on screen for after sign-in, and the gate owns the
            // window until then. Signing in redials through onAccountIdentityChanged().
            if (!isSelfHosted && _state.value.account.session == null) {
                _state.update { it.copy(phase = Phase.UNPAIRED, hosts = hosts, host = host) }
                return@launch
            }
            if (host == null) {
                _state.update { it.copy(phase = Phase.UNPAIRED, hosts = emptyList()) }
                if (isSelfHosted) {
                    loadSelfHostedDesktops()
                } else {
                    publishLinkNotice(getApplication<Application>().getString(R.string.link_no_host))
                }
                return@launch
            }
            _state.update { it.copy(phase = Phase.CONNECTING, hosts = hosts, host = host) }
            publishLinkNotice(getApplication<Application>().getString(R.string.link_connecting))
            connect(host)
        }
    }

    /**
     * Every stored host is scoped to exactly one server and account. Legacy
     * unscoped pairings are adopted only when their relay origin proves the scope.
     */
    private suspend fun loadScopedHosts(migrateLegacy: Boolean = false): List<PairedHost> {
        val selection = _state.value.serverSelection
        val accountId = _state.value.account.session?.profile?.id
        val migrated = mutableListOf<PairedHost>()
        for (host in credentials.loadAll()) {
            val assigned = if (host.serverScope != null) {
                host
            } else {
                if (!migrateLegacy || (!selection.isSelfHosted && accountId == null)) {
                    migrated += host
                    continue
                }
                val inferred = ServerScope.inferLegacy(host, selection)
                if (inferred == null) {
                    migrated += host
                    continue
                }
                val scoped = host.copy(serverScope = inferred)
                val committed = runCatching {
                    if (host.storageKey != scoped.storageKey) {
                        indexStore.load(host.storageKey)?.let { index ->
                            indexStore.save(index.copy(hostId = scoped.hostId, storageKey = scoped.storageKey))
                        }
                        conversationCache.moveHost(host.storageKey, scoped.storageKey)
                        stashFileStore.move(host.storageKey, scoped.storageKey)
                        activity.moveHostKeys(host.storageKey, scoped.storageKey)
                    }
                    credentials.save(scoped)
                }.isSuccess
                if (committed) scoped else host
            }
            migrated += assigned
        }
        return ServerScope.currentHosts(migrated, selection, accountId)
    }

    // ── account ──────────────────────────────────────────────────────────────
    //
    // The account domain lives in AccountCoordinator; these keep the names the
    // screens already call. What stays here is the wiring: where a string comes
    // from, how a browser is opened, and what a changed identity means for the
    // socket. The explanations sit with the code that does the work.

    private val strings = object : Text {
        override fun get(id: Int): String = this@AppViewModel.getApplication<Application>().getString(id)

        override fun get(id: Int, vararg args: Any): String =
            this@AppViewModel.getApplication<Application>().getString(id, *args)
    }

    private val account = AccountCoordinator(
        store = store,
        accounts = accounts,
        api = accountClient,
        scope = viewModelScope,
        text = strings,
        deviceName = deviceModel,
        deviceModel = Build.MODEL,
        appVersion = appVersion,
        openBrowser = ::openBrowser,
        onIdentityChanged = {
            // The account is a hard gate: signing out must stop the socket rather than
            // leave it carrying anonymous relay traffic behind the gate screen, and
            // signing in must redial with the new identity headers.
            onAccountIdentityChanged()
            // The announcement socket is per account session: a sign-in or sign-out
            // has to move it to the token that is current now.
            announcements.update(_state.value.account.session?.token, foregroundForAnnouncements)
        },
        // The plan decides which relay the host's tunnel uses; a change asks the
        // host to move. Nothing else in the account domain touches the socket.
        onPlanChanged = {
            if (!isSelfHosted) {
                ownership.current?.let { socket -> viewModelScope.launch { syncRelayTier(socket) } }
            }
        },
        onDeviceRemoved = ::onAccountDeviceRemoved,
        desktopsApi = accountClient,
    )

    /** Read the stored session and quietly refresh it. Never blocks a launch. */
    private suspend fun loadAccount() {
        account.load()
        // The stored session is what a cold start finds already signed in, and it
        // arrives after the activity's first onStart. The identity callback covers a
        // sign-in but not this, so the announcement socket would stay shut for a
        // signed-in phone until the next foreground cycle without this line.
        if (!isSelfHosted) {
            announcements.update(_state.value.account.session?.token, foregroundForAnnouncements)
        }
    }

    /**
     * Verify a server choice before persisting it.
     *
     * Official mode stays a switch back to the account service. Self-hosted mode
     * must prove its HTTPS origin, tunnel protocol and optional PIN first.
     */
    fun verifyAndApplyServer(selection: ServerSelection) {
        if (_state.value.serverVerifying) return
        if (selection.mode == ServerMode.OFFICIAL) {
            // Preserve the self-hosted origin and PIN so switching back is one tap,
            // while official scoping ignores both.
            viewModelScope.launch { applyServerSelection(selection.copy(mode = ServerMode.OFFICIAL)) }
            return
        }
        val origin = selection.normalizedOrigin
        if (origin == null) {
            _state.update {
                it.copy(
                    serverReady = false,
                    serverError = "Enter an HTTPS relay origin without a path.",
                )
            }
            return
        }
        val checked = selection.copy(origin = origin, pin = selection.pin.trim())
        _state.update { it.copy(serverReady = false, serverVerifying = true, serverError = null) }
        viewModelScope.launch {
            try {
                ServerProbe.check(checked)
                applyServerSelection(checked)
            } catch (error: ServerProbeError) {
                _state.update {
                    it.copy(serverReady = false, serverVerifying = false, serverError = error.message)
                }
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        serverVerifying = false,
                        serverReady = false,
                        serverError = error.message ?: "The relay verification failed.",
                    )
                }
            }
        }
    }

    /** An edited saved server is not the verified choice until it is checked again. */
    fun serverDraftChanged(selection: ServerSelection) {
        val saved = _state.value.serverSelection
        val unchanged = selection.mode == saved.mode &&
            selection.origin.trim() == saved.origin.trim() &&
            selection.pin.trim() == saved.pin.trim()
        _state.update {
            it.copy(
                serverReady = selection.mode == ServerMode.OFFICIAL ||
                    (selection.mode == saved.mode && unchanged),
                serverError = if (unchanged) it.serverError else null,
            )
        }
    }

    /**
     * Switch scopes without deleting anything from either side.
     *
     * The live socket and every visible host cache belong to the old scope, so they
     * are cleared before the new scope's credentials are read. Official credentials
     * remain encrypted on disk while self-hosted mode runs without them.
     */
    private suspend fun applyServerSelection(selection: ServerSelection) {
        if (_state.value.localAgentActive) leaveLocalAgent()
        invalidateConnectionScope(unregisterPush = true, cancelVisibleScope = true)
        liveTurn.hide()
        announcements.clear()
        surveys.close()
        clearAttachments()

        activity.setServerSelection(selection)
        if (selection.isSelfHosted) PushTokens.store(getApplication(), null)
        _state.update {
            it.withoutHostScope().copy(
                serverSelection = selection,
                serverReady = true,
                serverVerifying = false,
                serverError = null,
                phase = Phase.UNPAIRED,
                host = null,
                welcome = null,
                hosts = emptyList(),
                sessions = emptyList(),
                groups = emptyList(),
                titles = emptyMap(),
                conversation = emptyList(),
                turns = emptyList(),
                stats = null,
                selectedSessionId = null,
                selfHostedDesktops = emptyList(),
                selfHostedDesktopsError = null,
                account = AccountUiState(phase = AccountPhase.READY),
            )
        }
        if (!selection.isSelfHosted) loadAccount()
        val hosts = loadScopedHosts()
        val restored = hosts.lastOrNull()
        _state.update {
            it.copy(
                hosts = hosts,
                host = restored,
                phase = if (restored == null) Phase.UNPAIRED else Phase.CONNECTING,
            )
        }
        if (selection.isSelfHosted) loadSelfHostedDesktops()
        if (restored != null) connect(restored)
        note("server: switched to ${selection.mode.name.lowercase()}")
    }

    /** Read the computers online on the configured self-hosted relay. */
    fun loadSelfHostedDesktops() {
        val selection = _state.value.serverSelection
        if (!selection.isSelfHosted || selection.normalizedOrigin == null) return
        if (_state.value.selfHostedDesktopsLoading) return
        _state.update {
            it.copy(selfHostedDesktopsLoading = true, selfHostedDesktopsError = null)
        }
        val generation = ownership.currentEpoch
        viewModelScope.launch {
            try {
                val desktops = SelfHostedDirectoryClient(selection).list()
                if (ownership.currentEpoch != generation || _state.value.serverSelection != selection) {
                    return@launch
                }
                _state.update {
                    it.copy(
                        selfHostedDesktops = desktops,
                        selfHostedDesktopsLoading = false,
                        selfHostedDesktopsError = null,
                    )
                }
            } catch (error: ServerProbeError) {
                if (ownership.currentEpoch != generation || _state.value.serverSelection != selection) {
                    return@launch
                }
                _state.update {
                    it.copy(
                        selfHostedDesktopsLoading = false,
                        selfHostedDesktopsError = error.message,
                    )
                }
            } catch (error: Throwable) {
                if (ownership.currentEpoch != generation || _state.value.serverSelection != selection) {
                    return@launch
                }
                _state.update {
                    it.copy(
                        selfHostedDesktopsLoading = false,
                        selfHostedDesktopsError = error.message ?: "The computer directory could not be read.",
                    )
                }
            }
        }
    }

    /** Pair one computer found in the self-hosted directory with its 8-character code. */
    fun pairSelfHosted(desktop: SelfHostedDesktop, code: String, deviceName: String) {
        val selection = _state.value.serverSelection
        val origin = selection.normalizedOrigin
        if (!selection.isSelfHosted || origin == null) return
        val room = desktop.room.trim().trim('/')
        if (room.isEmpty()) return
        pair(
            target = PairingTarget(
                authority = null,
                code = code,
                hostName = desktop.name,
                protocolVersion = 1,
                baseUrl = "$origin/r/$room/",
            ),
            deviceName = deviceName,
        )
    }


    /** Pull the profile again; the account screen's retry and the foreground hook. */
    fun refreshAccount() = account.refresh()

    /** A phone that comes back to the foreground asks once, quietly. */
    fun refreshAccountOnForeground() = account.refreshOnForeground()

    fun openAccountScreen() = account.openScreen()

    // ── balance ─────────────────────────────────────────────────────────────

    fun refreshBalance() {
        _state.update { it.copy(balance = it.balance.copy(loading = true, failed = false)) }
        viewModelScope.launch {
            val socket = ownership.current
            if (socket == null) {
                _state.update { it.copy(balance = it.balance.copy(loading = false, failed = true)) }
                return@launch
            }
            // The host validates all three: a version, a locale and an offset, because
            // DeepSeek's own answer is formatted for whoever asks.
            val client = me.shirazu.mizar.kit.jsonObjectOf(
                "version" to jsonString(appVersion),
                "locale" to jsonString(java.util.Locale.getDefault().toLanguageTag()),
                "timezoneOffsetSeconds" to me.shirazu.mizar.kit.jsonInt(
                    java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000,
                ),
            )
            val result = runCatching {
                socket.call<me.shirazu.mizar.kit.account.BalanceResult>(
                    "account.balance",
                    payload("client" to client),
                )
            }
            result.fold(
                onSuccess = { answer ->
                    _state.update {
                        it.copy(balance = it.balance.copy(loading = false, failed = false, result = answer))
                    }
                    note("balance: ${answer.status}")
                },
                onFailure = { error ->
                    _state.update { it.copy(balance = it.balance.copy(loading = false, failed = true)) }
                    note("balance failed: ${error.message}")
                },
            )
        }
    }

    fun closeAccountScreen() = account.closeScreen()

    /** Read the account's computers for the account screen. */
    fun loadAccountDesktops() {
        if (!isSelfHosted) account.loadDesktops()
    }

    /**
     * Open a computer the account found, without a pairing code.
     *
     * The relay asks the computer to mint a token for this phone; the room it
     * answers in is the same shape a paired host stores, so everything after this
     * point is the ordinary connection path. The token is a bearer credential, so it
     * only travels over the account's TLS connection and is stored like a pairing's.
     */
    fun openAccountDesktop(desktop: me.shirazu.mizar.kit.account.AccountDesktop) {
        if (isSelfHosted) return
        val session = _state.value.account.session ?: return
        val selection = _state.value.serverSelection
        if (_state.value.account.desktopsLoading) return
        viewModelScope.launch {
            val generation = invalidateConnectionScope(unregisterPush = true)
            _state.update {
                it.withoutHostScope().copy(
                    phase = Phase.CONNECTING,
                    account = it.account.copy(desktopsLoading = true, desktopsError = null),
                )
            }
            try {
                val connection = accountClient.connectToDesktop(
                    token = session.token,
                    deviceId = desktop.deviceId,
                    engine = activity.agentEngine(),
                )
                val currentSession = _state.value.account.session
                if (ownership.currentEpoch != generation ||
                    currentSession?.token != session.token ||
                    currentSession?.profile?.id != session.profile.id ||
                    _state.value.serverSelection != selection
                ) {
                    return@launch
                }
                val base = me.shirazu.mizar.kit.account.relayRoomUrl(
                    BuildConfig.ACCOUNT_BASE_URL,
                    connection.room,
                ) ?: throw IllegalStateException("the account service named a room this build cannot dial")
                val serverScope = _state.value.serverSelection.scope(session.profile.id)
                val existing = ServerScope.accountDesktopPairing(
                    hosts = credentials.loadAll(),
                    serverScope = serverScope,
                    accountDesktopId = desktop.deviceId,
                )
                val pending = PairedHost(
                    hostId = "",
                    hostName = desktop.name.ifBlank { desktop.model.ifBlank { desktop.deviceId } },
                    authority = null,
                    baseUrl = base.trimEnd('/'),
                    deviceId = "",
                    deviceToken = connection.token,
                    pairedAtMillis = existing?.pairedAtMillis ?: System.currentTimeMillis(),
                    pairingId = existing?.pairingId ?: UUID.randomUUID().toString(),
                    accountDesktopId = desktop.deviceId,
                    serverScope = serverScope,
                    label = existing?.label,
                )
                _state.update {
                    it.copy(
                        host = pending,
                        account = it.account.copy(desktopsLoading = false, screenOpen = false),
                        phase = Phase.CONNECTING,
                    )
                }
                connect(pending)
            } catch (error: Throwable) {
                val currentSession = _state.value.account.session
                if (ownership.currentEpoch != generation ||
                    currentSession?.token != session.token ||
                    currentSession?.profile?.id != session.profile.id ||
                    _state.value.serverSelection != selection
                ) {
                    return@launch
                }
                _state.update {
                    it.copy(
                        phase = Phase.UNPAIRED,
                        account = it.account.copy(
                            desktopsLoading = false,
                            desktopsError = messageOf(error, desktop.name),
                        ),
                    )
                }
            }
        }
    }

    /** Remove another signed-in device; the current one leaves through logout. */
    fun removeAccountDevice(deviceId: String) {
        if (isSelfHosted) return
        if (_state.value.host?.accountDesktopId == deviceId) {
            invalidateConnectionScope(unregisterPush = true)
            liveTurn.hide()
            announcements.clear()
            clearAttachments()
            _state.update {
                it.withoutHostScope().copy(phase = Phase.UNPAIRED)
            }
        }
        account.removeDevice(deviceId)
    }

    /**
     * A removed account computer cannot remain selected or paired in this account
     * scope. Other servers' pairings with the same host id are untouched.
     */
    private fun onAccountDeviceRemoved(deviceId: String) {
        viewModelScope.launch {
            val current = _state.value.host
            val open = current?.accountDesktopId == deviceId
            if (open) {
                invalidateConnectionScope(unregisterPush = true)
                liveTurn.hide()
            }
            val matches = credentials.loadAll().filter {
                it.accountDesktopId == deviceId &&
                    it.serverScope == _state.value.serverSelection.scope(_state.value.account.profile?.id)
            }
            for (host in matches) {
                AndroidPushNotifications.cancelScope(getApplication(), host.pushIdentity())
                credentials.remove(host.storageKey)
                indexStore.remove(host.storageKey)
                stash.remove(host.storageKey)
                conversationCache.removeHost(host.storageKey)
                hostTools.forgetHost(host.storageKey)
            }
            val hosts = loadScopedHosts()
            _state.update { current ->
                if (open) {
                    current.withoutHostScope().copy(hosts = hosts)
                } else {
                    current.copy(hosts = hosts)
                }
            }
        }
    }

    fun setAccountMode(mode: AccountMode) = account.setMode(mode)

    fun showHandoffEntry(show: Boolean) = account.showHandoffEntry(show)

    // ── delivered files ─────────────────────────────────────────────────────

    /**
     * Open one of the files a turn handed over.
     *
     * The source is read in protocol slices into one request-scoped cache file.
     * Text and DOCX display bounded excerpts, images decode from the file, and PDF
     * keeps only a small window of lazily rendered pages in memory. Every update is
     * fenced by the request id and by the live socket that supplied the bytes.
     */
    fun openFilePreview(path: String, name: String) {
        val requestId = ++filePreviewGeneration
        val previous = _state.value.filePreview.sourceFile
        val hostId = _state.value.host?.hostId
        val sessionId = _state.value.selectedSessionId
        val socket = ownership.current
        val epoch = ownership.currentEpoch
        val kind = FilePreviewPolicy.kindOf(name)
        _state.update {
            it.copy(
                filePreview = FilePreviewUiState(
                    open = true,
                    requestId = requestId,
                    sessionId = sessionId,
                    hostId = hostId,
                    path = path,
                    name = name,
                    kind = kind,
                    loading = true,
                ),
            )
        }
        if (socket == null || sessionId == null) {
            _state.update {
                if (it.filePreview.requestId != requestId) it
                else it.copy(filePreview = it.filePreview.copy(loading = false, failure = FilePreviewFailure.READ))
            }
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                previous?.parentFile?.deleteRecursively()
            }
            val source = runCatching {
                downloadFilePreview(socket, epoch, sessionId, path, name, requestId)
            }.onFailure { note("file.read failed: ${it.message}") }.getOrNull()
            if (source == null) {
                _state.update {
                    if (it.filePreview.requestId == requestId) {
                        it.copy(
                            filePreview = it.filePreview.copy(
                                loading = false,
                                failure = FilePreviewFailure.READ,
                            ),
                        )
                    } else {
                        it
                    }
                }
                return@launch
            }
            if (_state.value.filePreview.requestId != requestId) {
                source.file.parentFile?.deleteRecursively()
                return@launch
            }
            val failure = source.failure
            if (failure != null) {
                source.file.parentFile?.deleteRecursively()
                _state.update {
                    if (it.filePreview.requestId == requestId) {
                        it.copy(filePreview = it.filePreview.copy(loading = false, failure = failure))
                    } else {
                        it
                    }
                }
                return@launch
            }
            val file = source.file
            if (kind == FilePreviewKind.PDF) {
                val count = withContext(Dispatchers.IO) { pdfPageCount(file) }
                if (count == null) {
                    file.parentFile?.deleteRecursively()
                    _state.update {
                        if (it.filePreview.requestId == requestId) {
                            it.copy(
                                filePreview = it.filePreview.copy(
                                    loading = false,
                                    failure = FilePreviewFailure.PDF,
                                ),
                            )
                        } else {
                            it
                        }
                    }
                    return@launch
                }
                _state.update {
                    if (it.filePreview.requestId == requestId) {
                        it.copy(
                            filePreview = it.filePreview.copy(
                                loading = false,
                                sourceFile = file,
                                byteSize = source.byteSize,
                                pdfPageCount = count,
                            ),
                        )
                    } else {
                        it
                    }
                }
                return@launch
            }

            var text: String? = null
            var truncated = false
            var docxDocument: DocxDocument? = null
            var docxFailure: FilePreviewFailure? = null
            when (kind) {
                FilePreviewKind.MARKDOWN, FilePreviewKind.TEXT -> {
                    val prefix = withContext(Dispatchers.IO) {
                        file.inputStream().use { input ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(16 * 1024)
                            var remaining = FilePreviewPolicy.MAX_TEXT_PREVIEW_BYTES
                            while (remaining > 0) {
                                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                remaining -= read
                            }
                            output.toByteArray()
                        }
                    }
                    text = String(prefix, Charsets.UTF_8)
                    truncated = source.byteSize > prefix.size
                }

                FilePreviewKind.DOCX -> {
                    when (val parsed = withContext(Dispatchers.IO) {
                        runCatching { DocxPreview.render(file) }.getOrNull()
                    }) {
                        is DocxPreviewResult.Document -> docxDocument = parsed.value
                        DocxPreviewResult.TooLarge -> docxFailure = FilePreviewFailure.TOO_LARGE
                        DocxPreviewResult.Invalid,
                        null,
                        -> docxFailure = FilePreviewFailure.DOCX
                    }
                }

                FilePreviewKind.IMAGE,
                FilePreviewKind.OTHER,
                FilePreviewKind.PDF,
                -> Unit
            }
            _state.update {
                if (it.filePreview.requestId == requestId) {
                    it.copy(
                        filePreview = it.filePreview.copy(
                            loading = false,
                            sourceFile = file,
                            byteSize = source.byteSize,
                            text = text,
                            docxDocument = docxDocument,
                            truncated = truncated,
                            unsupported = kind == FilePreviewKind.OTHER,
                            failure = docxFailure,
                        ),
                    )
                } else {
                    it
                }
            }
        }
    }

    fun retryFilePreview() {
        val preview = _state.value.filePreview
        if (preview.path.isNotBlank() && preview.name.isNotBlank()) {
            openFilePreview(preview.path, preview.name)
        }
    }

    fun closeFilePreview() {
        filePreviewGeneration += 1
        val source = _state.value.filePreview.sourceFile
        _state.update { it.copy(filePreview = FilePreviewUiState()) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                source?.parentFile?.deleteRecursively()
            }
        }
    }

    /**
     * Render one PDF page when its row reaches the viewport.
     *
     * The renderer and input descriptor are opened for this page only. At most a
     * small window of bitmaps is retained, and a stale request cannot publish over
     * another document.
     */
    fun loadPdfPage(pageIndex: Int) {
        val preview = _state.value.filePreview
        val file = preview.sourceFile ?: return
        if (!preview.open ||
            preview.kind != FilePreviewKind.PDF ||
            pageIndex !in 0 until preview.pdfPageCount ||
            pageIndex in preview.pdfPages ||
            pageIndex in preview.pdfLoadingPages ||
            pageIndex in preview.pdfFailedPages
        ) {
            return
        }
        val requestId = preview.requestId
        _state.update {
            if (it.filePreview.requestId == requestId) {
                it.copy(filePreview = it.filePreview.copy(pdfLoadingPages = it.filePreview.pdfLoadingPages + pageIndex))
            } else {
                it
            }
        }
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { renderPdfPage(file, pageIndex) }.onFailure {
                    note("pdf page $pageIndex failed: ${it.message}")
                }.getOrNull()
            }
            _state.update {
                if (it.filePreview.requestId != requestId) return@update it
                val current = it.filePreview
                val loading = current.pdfLoadingPages - pageIndex
                if (bitmap == null) {
                    it.copy(
                        filePreview = current.copy(
                            pdfLoadingPages = loading,
                            pdfFailedPages = current.pdfFailedPages + pageIndex,
                        ),
                    )
                } else {
                    val retained = (current.pdfPages + (pageIndex to bitmap))
                        .entries
                        .sortedBy { entry -> kotlin.math.abs(entry.key - pageIndex) }
                        .take(FilePreviewPolicy.MAX_PDF_LOADED_PAGES)
                        .associate { entry -> entry.key to entry.value }
                    it.copy(
                        filePreview = current.copy(
                            pdfLoadingPages = loading,
                            pdfPages = retained,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Materialize a fresh FileProvider-readable copy and return the system chooser.
     *
     * The permission-bearing intent is created here so the UI cannot accidentally
     * grant access to the private preview source. Each share gets a new directory
     * under the one FileProvider export root.
     */
    fun prepareFilePreviewShare(onReady: (Intent) -> Unit) {
        val preview = _state.value.filePreview
        val source = preview.sourceFile
        if (!preview.open || source == null || !source.isFile) {
            _state.update {
                it.copy(filePreview = it.filePreview.copy(sharing = false, shareFailure = true))
            }
            return
        }
        val requestId = preview.requestId
        _state.update {
            if (it.filePreview.requestId == requestId) {
                it.copy(filePreview = it.filePreview.copy(sharing = true, shareFailure = false))
            } else {
                it
            }
        }
        viewModelScope.launch {
            val intent = withContext(Dispatchers.IO) { createPreviewShareIntent(preview, source) }
            if (_state.value.filePreview.requestId != requestId) return@launch
            _state.update {
                it.copy(
                    filePreview = it.filePreview.copy(
                        sharing = false,
                        shareFailure = intent == null,
                    ),
                )
            }
            if (intent != null) onReady(intent)
        }
    }

    fun reportFilePreviewShareFailure() {
        _state.update {
            it.copy(filePreview = it.filePreview.copy(sharing = false, shareFailure = true))
        }
    }

    private var filePreviewGeneration = 0L

    private class DownloadedPreview(
        val file: File,
        val byteSize: Long,
        val failure: FilePreviewFailure? = null,
    )

    private suspend fun downloadFilePreview(
        socket: me.shirazu.mizar.kit.MizarConnection,
        epoch: Int,
        sessionId: String,
        path: String,
        name: String,
        requestId: Long,
    ): DownloadedPreview {
        val directory = File(getApplication<Application>().cacheDir, "file-previews/$requestId")
        val file = File(directory, FilePreviewPolicy.safeShareName(name))
        val prepared = withContext(Dispatchers.IO) { directory.exists() || directory.mkdirs() }
        if (!prepared) {
            return DownloadedPreview(file, 0, FilePreviewFailure.CACHE)
        }
        var offset = 0L
        var byteSize = 0L
        var output: java.io.OutputStream? = null
        try {
            output = withContext(Dispatchers.IO) { file.outputStream().buffered() }
            while (true) {
                if (!ownership.isCurrent(epoch) || ownership.current !== socket) {
                    throw IOException("preview connection changed")
                }
                val slice = socket.readFileSlice(sessionId, path, offset = offset)
                if (offset == 0L && slice.byteSize > FilePreviewPolicy.MAX_SOURCE_BYTES) {
                    withContext(Dispatchers.IO) { file.parentFile?.deleteRecursively() }
                    return DownloadedPreview(file, slice.byteSize, FilePreviewFailure.TOO_LARGE)
                }
                byteSize = slice.byteSize
                val bytes = slice.bytes()
                if (bytes.isEmpty() && !slice.eof) {
                    throw IOException("empty file slice")
                }
                if (offset + bytes.size > FilePreviewPolicy.MAX_SOURCE_BYTES) {
                    withContext(Dispatchers.IO) { file.parentFile?.deleteRecursively() }
                    return DownloadedPreview(file, byteSize, FilePreviewFailure.TOO_LARGE)
                }
                withContext(Dispatchers.IO) {
                    output!!.write(bytes)
                }
                offset += bytes.size
                if (slice.eof) break
            }
            withContext(Dispatchers.IO) { output?.close() }
            output = null
            return DownloadedPreview(file, byteSize)
        } catch (error: Throwable) {
            withContext(Dispatchers.IO) {
                runCatching { output?.close() }
                file.parentFile?.deleteRecursively()
            }
            throw error
        }
    }

    private fun pdfPageCount(file: File): Int? = runCatching {
        android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            android.graphics.pdf.PdfRenderer(descriptor).use { it.pageCount }
        }
    }.getOrNull()

    private fun renderPdfPage(file: File, pageIndex: Int): android.graphics.Bitmap? =
        android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            android.graphics.pdf.PdfRenderer(descriptor).use { renderer ->
                renderer.openPage(pageIndex).use { page ->
                    val basePixels = page.width.toLong() * page.height.toLong()
                    val scale = minOf(
                        2.0,
                        runCatching {
                            kotlin.math.sqrt(FilePreviewPolicy.MAX_PDF_PIXELS.toDouble() / basePixels.toDouble())
                        }.getOrDefault(1.0),
                    ).coerceAtLeast(0.1)
                    val width = (page.width * scale).toInt().coerceAtLeast(1)
                    val height = (page.height * scale).toInt().coerceAtLeast(1)
                    val bitmap = android.graphics.Bitmap.createBitmap(
                        width,
                        height,
                        android.graphics.Bitmap.Config.ARGB_8888,
                    )
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }

    private fun createPreviewShareIntent(preview: FilePreviewUiState, source: File): Intent? = runCatching {
        val exportRoot = File(getApplication<Application>().cacheDir, "exports/shares")
        exportRoot.mkdirs()
        val directory = File(exportRoot, UUID.randomUUID().toString()).apply { mkdirs() }
        val copy = File(directory, FilePreviewPolicy.safeShareName(preview.name.ifBlank { preview.path }))
        source.copyTo(copy, overwrite = false)
        val uri = FileProvider.getUriForFile(
            getApplication(),
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            copy,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = FilePreviewPolicy.mediaType(copy.name)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(getApplication<Application>().contentResolver, copy.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(send, getApplication<Application>().getString(R.string.file_preview_share)).apply {
            clipData = send.clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }.getOrNull()

    // ── password reset, sign-in, invite ──────────────────────────────────────

    fun openPasswordReset() = account.openReset()

    fun closePasswordReset() = account.closeReset()

    fun startPasswordReset(email: String) = account.startReset(email)

    fun completePasswordReset(code: String, password: String) = account.completeReset(code, password)

    fun clearAccountError() = account.clearError()

    fun loginAccount(identifier: String, password: String) = account.login(identifier, password)

    fun registerAccount(username: String, email: String, password: String) =
        account.register(username, email, password)

    fun completeRegistration(code: String) = account.completeRegistration(code)

    fun cancelRegistration() = account.cancelRegistration()

    fun beginGitHubSignIn(link: Boolean = false) = account.beginGitHubSignIn(link)

    fun handleAuthUri(uri: String) = account.handleAuthUri(uri)

    fun redeemGitHubHandoff(handoff: String) = account.redeemHandoff(handoff)

    fun openRedeem() = account.openRedeem()

    fun closeRedeem() = account.closeRedeem()

    fun redeemInvite(code: String) = account.redeemInvite(code)

    fun logoutAccount() = account.logout()

    fun deleteAccount() = account.delete()

    /** Whether the account store has finished reading the stored session. */
    private fun sessionDecided(): Boolean =
        _state.value.account.phase != AccountPhase.IDLE &&
            _state.value.account.phase != AccountPhase.LOADING

    /** Redial after a socket-level setting changes, such as the selected agent. */
    private fun reconnectForIdentity() {
        val host = _state.value.host ?: return
        viewModelScope.launch { connect(host) }
    }

    /**
     * What a changed account session means for the connection.
     *
     * Signing in redials with the new identity. Signing out is the gate closing: the
     * socket and the local kernel are stopped, because carrying either behind the
     * sign-in screen would be anonymous relay traffic — the exact thing the gate
     * exists to prevent. The host pairing is kept; signing back in redials it.
     */
    private fun onAccountIdentityChanged() {
        val session = _state.value.account.session
        if (session != null) {
            viewModelScope.launch {
                // A new account means a new namespace. Never adopt the previous
                // account's live socket or its visible host list.
                announcements.clear()
                surveys.close()
                clearAttachments()
                invalidateConnectionScope(unregisterPush = true, cancelVisibleScope = true)
                _state.update { it.withoutHostScope().copy(phase = Phase.CONNECTING) }
                val hosts = loadScopedHosts()
                val current = _state.value.host?.takeIf { host ->
                    hosts.any { it.storageKey == host.storageKey }
                }
                _state.update {
                    it.withoutHostScope().copy(
                        hosts = hosts,
                        host = current,
                        phase = if (current == null) Phase.UNPAIRED else Phase.CONNECTING,
                        selectedSessionId = null,
                        sessions = emptyList(),
                        groups = emptyList(),
                        titles = emptyMap(),
                        conversation = emptyList(),
                        turns = emptyList(),
                        stats = null,
                    )
                }
                if (current != null) connect(current)
            }
            return
        }
        viewModelScope.launch {
            if (_state.value.localAgentActive) leaveLocalAgent()
            invalidateConnectionScope(unregisterPush = true, cancelVisibleScope = true)
            liveTurn.hide()
            announcements.clear()
            clearAttachments()
            _state.update {
                it.withoutHostScope().copy(
                    phase = Phase.UNPAIRED,
                    problem = null,
                    host = null,
                    hosts = emptyList(),
                    selectedSessionId = null,
                    sessions = emptyList(),
                    conversation = emptyList(),
                    turns = emptyList(),
                    stats = null,
                )
            }
            composerInput.open(null)
        }
    }

    /** Open a URL, and say so when there is nothing to open it with. */
    private fun openBrowser(url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { getApplication<Application>().startActivity(intent) }.isSuccess
    }

    /** Redeem a scanned or typed pairing code. */
    fun pair(target: PairingTarget, deviceName: String) {
        // A pairing code is a credential for the relay; redeeming it before signing in
        // would make the first metered traffic anonymous, which is the one thing the
        // account gate exists to prevent. A deep link that arrives on the gate is
        // therefore ignored rather than queued -- the operator can scan again after
        // signing in.
        val selection = _state.value.serverSelection
        if (!selection.isSelfHosted && _state.value.account.session == null) {
            note("pairing ignored: sign in first")
            return
        }
        if (selection.isSelfHosted) {
            val configured = selection.normalizedOrigin
            val offered = target.baseUrl?.let(ServerScope::origin)
            if (configured == null || offered != configured) {
                _state.update {
                    it.copy(
                        phase = Phase.FAILED,
                        problem = "This pairing code belongs to a different relay. Choose that server in Settings first.",
                    )
                }
                return
            }
        }
        val accountId = _state.value.account.session?.profile?.id
        val generation = invalidateConnectionScope(unregisterPush = true)
        viewModelScope.launch {
            _state.update {
                it.withoutHostScope().copy(
                    phase = Phase.CONNECTING,
                    problem = null,
                    pairingStage = PairingStage.PAIRING,
                )
            }
            // Relay attempts carry the install's identity: pairing is the first
            // request a fresh install makes, and the one the relay meters. A
            // direct attempt gets none of this -- see PairingClient.
            val client = PairingClient(
                appVersion = appVersion,
                relayHeaders = if (selection.isSelfHosted) {
                    emptyMap()
                } else {
                    AccountIdentity.headers(
                        installId = accounts.installId,
                        token = _state.value.account.session?.token,
                        relayBaseUrl = target.baseUrl,
                        accountBaseUrl = BuildConfig.ACCOUNT_BASE_URL,
                    )
                },
            )
            try {
                // The QR carries a direct address and a relay; a phone that cannot
                // reach the first must still be able to pair through the second.
                val outcome = client.pairWithFallback(
                    code = target.code,
                    deviceName = deviceName.ifBlank { "Android" },
                    deviceModel = deviceModel,
                    authority = target.authority,
                    baseUrl = target.baseUrl,
                )
                if (ownership.currentEpoch != generation ||
                    _state.value.serverSelection != selection ||
                    _state.value.account.session?.profile?.id != accountId
                ) {
                    return@launch
                }
                val serverScope = selection.scope(accountId)
                val existing = ServerScope.manualPairing(
                    hosts = credentials.loadAll(),
                    serverScope = serverScope,
                    hostId = outcome.host.hostId,
                    deviceId = outcome.host.deviceId,
                )
                val paired = outcome.host.copy(
                    serverScope = serverScope,
                    pairedAtMillis = existing?.pairedAtMillis ?: outcome.host.pairedAtMillis,
                    pairingId = existing?.pairingId ?: UUID.randomUUID().toString(),
                    label = existing?.label ?: outcome.host.label,
                )
                note("paired over ${outcome.route.label}")
                credentials.save(paired)
                if (ownership.currentEpoch != generation ||
                    _state.value.serverSelection != selection ||
                    _state.value.account.session?.profile?.id != accountId
                ) {
                    return@launch
                }
                val hosts = loadScopedHosts()
                clearAttachments()
                _state.update {
                    it.withoutHostScope().copy(
                        hosts = hosts,
                        host = paired,
                        phase = Phase.CONNECTING,
                        pendingNameHostId = paired.hostId,
                        pairingStage = PairingStage.SYNCING,
                    )
                }
                // Start on the route that just answered, so the first connect does
                // not spend the other route's timeout before it.
                connect(paired, preferred = outcome.route, warm = true)
            } catch (error: Throwable) {
                // One line per route: "pairing failed" and "the relay refused the
                // code" are the same screen and different problems.
                if (error is PairingFailure) error.lines().forEach { note("pair route $it") }
                if (ownership.currentEpoch != generation ||
                    _state.value.serverSelection != selection ||
                    _state.value.account.session?.profile?.id != accountId
                ) {
                    return@launch
                }
                val cause = (error as? PairingFailure)?.finalError ?: error
                _state.update {
                    it.copy(
                        phase = Phase.FAILED,
                        problem = messageOf(cause, target.authority ?: target.baseUrl),
                        pairingStage = null,
                        syncProgress = null,
                    )
                }
            }
        }
    }

    private val routes = RouteRace(
        scope = viewModelScope,
        note = ::note,
        weight = { error, endpoint ->
            me.shirazu.mizar.kit.Diagnoses.weight(
                me.shirazu.mizar.kit.Diagnoses.of(
                    error,
                    addressOf(endpoint),
                    throughRelay = endpoint is MizarConnection.Endpoint.Relay,
                ),
            )
        },
    )

    /**
     * Invalidate every old dial and publication before closing its owner.
     *
     * Account/server/host transitions must not wait for a relay call. When requested,
     * `push.unregister` gets a short best-effort window on the detached socket and the
     * socket is closed in `finally` either way.
     */
    private fun invalidateConnectionScope(
        unregisterPush: Boolean,
        cancelReconnect: Boolean = true,
        cancelVisibleScope: Boolean = false,
    ): Int {
        if (cancelReconnect) reconnect.cancel()
        if (unregisterPush) {
            val identities = if (cancelVisibleScope) {
                _state.value.hosts + listOfNotNull(_state.value.host)
            } else {
                listOfNotNull(_state.value.host)
            }
            identities
                .distinctBy { it.storageKey }
                .forEach { host ->
                    AndroidPushNotifications.cancelScope(getApplication(), host.pushIdentity())
                }
        }
        val previous = ownership.current
        val generation = ownership.invalidate()
        stopWatchers()
        ownership.release(previous)
        hostTools.onDisconnected()
        if (previous != null) {
            if (unregisterPush) {
                viewModelScope.launch {
                    try {
                        withTimeoutOrNull(3_000L) {
                            runCatching { previous.call<AcceptanceResult>("push.unregister") }
                        }
                    } finally {
                        previous.disconnect()
                    }
                }
            } else {
                viewModelScope.launch { previous.disconnect() }
            }
        }
        return generation
    }

    private fun hostBelongsCurrentScope(host: PairedHost): Boolean = ServerScope.currentHosts(
        hosts = listOf(host),
        selection = _state.value.serverSelection,
        accountId = _state.value.account.session?.profile?.id,
    ).size == 1

    private suspend fun connect(host: PairedHost, preferred: PairingRoute? = null, warm: Boolean = false) {
        // A dial is for a computer. While the phone's own kernel is the host, a
        // reconnect that was already in flight must not take the screen back to the
        // computer the operator left; leaving local mode goes through
        // leaveLocalAgent(), which clears the flag before calling this.
        if (_state.value.localAgentActive) return
        // The account is a hard gate. Nothing may dial the relay as an anonymous
        // client, so every dial path (launch, reconnect, LAN switch, identity change)
        // asks this one question. The account store's own load decides; a phone whose
        // session is still being read is not "signed out", it is "not decided yet".
        if (!isSelfHosted && (!sessionDecided() || _state.value.account.session == null)) return
        val generation = invalidateConnectionScope(
            unregisterPush = false,
            cancelReconnect = false,
        )
        if (_state.value.host?.storageKey != host.storageKey) {
            clearAttachments()
            _state.update {
                it.withoutHostScope().copy(host = host, phase = Phase.CONNECTING)
            }
        }

        if (hostCacheScope != host.storageKey) {
            hostCacheScope = host.storageKey
            hostSessionRows = emptyList()
            _state.update {
                it.copy(
                    sessions = emptyList(),
                    titles = emptyMap(),
                    workspacePaths = emptySet(),
                    workspaces = emptyList(),
                    groups = emptyList(),
                    selectedSessionId = null,
                    conversation = emptyList(),
                    turns = emptyList(),
                    stats = null,
                )
            }
        }
        // The stored list first: a phone with no network still shows what it knows.
        index.restore(host.storageKey)
        hostSessionRows = _state.value.sessions
        // The route that just answered goes first; the other stays behind it.
        val endpoints = when (preferred) {
            is PairingRoute.Relay -> host.endpoints.sortedBy { it !is MizarConnection.Endpoint.Relay }
            is PairingRoute.Direct -> host.endpoints.sortedBy { it !is MizarConnection.Endpoint.Direct }
            null -> host.endpoints
        }
        // Every route is dialled at once, the first to answer wins and the rest are
        // cancelled; which failure to report when none answers is decided by weight,
        // not by who failed last. All of that lives in RouteRace.
        when (val outcome = routes.race(endpoints) { endpoint -> dial(host, endpoint) }) {
            is RouteOutcome.Won ->
                adoptConnection(
                    host = host,
                    endpoint = outcome.endpoint,
                    candidate = outcome.value.first,
                    welcome = outcome.value.second,
                    warm = warm,
                    generation = generation,
                )

            is RouteOutcome.Lost -> {
                val address = host.authority ?: host.baseUrl
                ownership.recordFailure(
                    outcome.failure,
                    outcome.endpoint ?: host.endpoints.lastOrNull(),
                )
                _state.update {
                    it.copy(
                        phase = Phase.FAILED,
                        problem = messageOf(
                            outcome.failure ?: IOException("no address answered"),
                            address,
                            throughRelay = ownership.lastEndpoint is MizarConnection.Endpoint.Relay,
                        ),
                        needsPairing = outcome.failure?.isRepairNeeded() == true,
                        pairingStage = null,
                    )
                }
                publishLinkFailure()
            }
        }
    }

    private suspend fun pullStash(host: PairedHost) {
        val known = hostSessionRows.mapTo(HashSet()) { it.sessionId }
        val result = stash.pull(host, known) ?: return
        when (result.deferred) {
            StashDeferredReason.CREDENTIAL_UNAVAILABLE ->
                note("stash: current pairing credential is unavailable; relay letters kept")

            StashDeferredReason.CRYPTO_UNAVAILABLE ->
                note("stash: ChaCha20-Poly1305 provider unavailable; capability was withheld")

            StashDeferredReason.PERSISTENCE_FAILURE ->
                note("stash: local commit failed; relay letters kept for retry")

            StashDeferredReason.NETWORK_TEMPORARY -> Unit
            null -> Unit
        }
        result.state?.let { state -> publishStashState(host.storageKey, state) }
        val selected = _state.value.selectedSessionId
        if (selected != null && _state.value.host?.storageKey == host.storageKey) {
            conversation.applyStashRestore(selected)
        }
    }

    private fun publishStashState(storageKey: String, state: StashCacheState) {
        if (_state.value.host?.storageKey != storageKey) return
        val rows = hostSessionRows.ifEmpty { _state.value.sessions }
        val inferredTitles = StashCache.overlays(state).associate { it.sessionId to it.title }
        _state.update {
            it.copy(
                sessions = StashCache.mergedSessions(rows, state),
                titles = it.titles + inferredTitles,
            )
        }
        index.regroup()
    }

    /**
     * One route's attempt: build the connection, complete the handshake.
     *
     * Disconnects its own candidate when the attempt fails or when the race is lost
     * mid-handshake, so a route that was cancelled after another one won does not
     * leave a socket open behind the connection the app is actually using.
     */
    private suspend fun dial(
        host: PairedHost,
        endpoint: MizarConnection.Endpoint,
    ): Pair<MizarConnection, ServerFrame.Welcome> {
        val identityHeaders = if (isSelfHosted) {
            emptyMap()
        } else {
            AccountIdentity.headers(
                installId = accounts.installId,
                token = _state.value.account.session?.token,
                relayBaseUrl = host.baseUrl,
                accountBaseUrl = BuildConfig.ACCOUNT_BASE_URL,
            )
        }
        val candidate = MizarConnection(
            host.configurationFor(
                endpoint,
                appVersion,
                deviceModel,
                identityHeaders,
                // The agent scope travels in the hello frame: a socket cannot change
                // which agent it is bound to after the handshake.
                engine = activity.agentEngine(),
            ),
            traffic,
        )
        try {
            val welcome = candidate.connect()
            if (!kotlinx.coroutines.currentCoroutineContext().isActive) {
                candidate.disconnect()
                throw kotlinx.coroutines.CancellationException("another route answered first")
            }
            return candidate to welcome
        } catch (error: Throwable) {
            candidate.disconnect()
            throw error
        }
    }

    /**
     * Take the route that answered: state, watchers, the first page, push.
     *
     * Split out of [connect] because the race decides *which* route, and everything
     * here is the same whichever one it was.
     */
    private suspend fun adoptConnection(
        host: PairedHost,
        endpoint: MizarConnection.Endpoint,
        candidate: MizarConnection,
        welcome: ServerFrame.Welcome,
        warm: Boolean,
        generation: Int,
        requireScope: Boolean = true,
    ) {
        if (!ownership.isCurrent(generation) ||
            (requireScope && (
                !hostBelongsCurrentScope(host) ||
                    _state.value.host?.storageKey != host.storageKey
                ))
        ) {
            candidate.disconnect()
            return
        }
        val boundHost = if (host.accountDesktopId != null) {
            if (welcome.hostId.isBlank() || welcome.deviceId.isNullOrBlank()) {
                candidate.disconnect()
                note("account desktop refused: welcome did not identify a host and device")
                return
            }
            host.copy(hostId = welcome.hostId, deviceId = welcome.deviceId)
        } else {
            host
        }
        if (requireScope && !hostBelongsCurrentScope(boundHost)) {
            candidate.disconnect()
            return
        }
        val hosts = if (requireScope) {
            credentials.save(boundHost)
            loadScopedHosts().filterNot { it.storageKey == boundHost.storageKey } + boundHost
        } else {
            _state.value.hosts
        }
        val plan = AdoptionPlan.of(
            warm = warm,
            relayed = endpoint !is MizarConnection.Endpoint.Direct,
            localNetworkFirst = _state.value.localNetworkFirst,
        )
        // The order is the point: the socket is live before anything reads it, the screen
        // is told before the index is read, and push is last because it is the only step
        // that waits on the account.
        if (!becomeLive(boundHost, endpoint, candidate, welcome, plan, generation, requireScope)) {
            candidate.disconnect()
            return
        }
        _state.update { it.copy(hosts = hosts.sortedBy(PairedHost::pairedAtMillis)) }
        if (requireScope) {
            runCatching { stash.restore(boundHost) }.getOrNull()?.let { state ->
                publishStashState(boundHost.storageKey, state)
            }
            viewModelScope.launch { pullStash(boundHost) }
        }
        // The notice says who we are talking to and how far away it is; the distance
        // arrives with the first poll, a second from now.
        publishLinkNotice(linkConnectedText(boundHost, _state.value.latencyMillis))
        startWatchers(candidate)
        startStateChannel(candidate)
        watchConnection(candidate, boundHost)
        note("connected to $endpoint")
        // What this computer serves, and the usage history the home page charts. Both
        // are best effort: an older host answers NOT_IMPLEMENTED and the screens hide
        // the sections rather than drawing zeroes.
        viewModelScope.launch { loadAgentCatalog(candidate) }
        viewModelScope.launch { loadUsageOverview(force = true) }
        // The host can be reconfigured while the phone is away, and a fresh socket is the
        // one moment it is worth asking again: a cached catalog would offer a model the
        // computer no longer has.
        loadCatalogs(force = true)
        if (plan.warmsTheIndex) warmTheIndex() else refreshSessions()
        if (!isSelfHosted) registerPush(candidate)
        // A relay socket is the fallback, not the goal: when the operator asked for
        // LAN-first, look for the computer's own addresses now that a socket exists to
        // ask `host.info` over.
        if (plan.looksForLan) maybeSwitchToLan(host, candidate, welcome)
        // A paid account's tunnel belongs on the account relay, and the host has no
        // account identity: the phone is the only side that knows the plan. Skipped by
        // hosts that predate relay tiers.
        if (!isSelfHosted && plan.syncsRelayTier) {
            viewModelScope.launch { syncRelayTier(candidate) }
        }
    }

    /** Make the new socket the live one, and put the screen where the plan says. */
    private fun becomeLive(
        host: PairedHost,
        endpoint: MizarConnection.Endpoint,
        candidate: MizarConnection,
        welcome: ServerFrame.Welcome,
        plan: AdoptionPlan,
        generation: Int,
        requireScope: Boolean,
    ): Boolean {
        if (!ownership.isCurrent(generation) ||
            (requireScope && (
                !hostBelongsCurrentScope(host) ||
                    _state.value.host?.storageKey != host.storageKey
                ))
        ) {
            return false
        }
        ownership.adopt(candidate)
        _state.update {
            it.copy(
                host = host,
                phase = plan.phase,
                welcome = welcome,
                problem = null,
                needsPairing = false,
                pairingStage = plan.pairingStage,
                offlineBrowser = false,
                seenAt = activity.seenAt(host.storageKey),
                isLocalNetwork = endpoint is MizarConnection.Endpoint.Direct,
                connectedAtMillis = System.currentTimeMillis(),
                latencyHistory = emptyList(),
            )
        }
        if (_state.value.localAgentActive) hostTools.onDisconnected() else hostTools.onConnected()
        return true
    }

    /**
     * The first page of a first pairing: the index, with progress on screen.
     *
     * `finally`: a host that goes away mid-warm must still land on the shell. Staying on
     * "reading sessions" for ever is the one failure mode of a progress screen.
     */
    private suspend fun warmTheIndex() {
        try {
            refreshSessionsNow()
            index.warmTitles()
        } finally {
            _state.update {
                it.copy(
                    phase = Phase.READY,
                    pairingStage = null,
                    syncProgress = null,
                    syncEtaMillis = null,
                )
            }
        }
    }

    /**
     * What the notice says while the link is up: who, and how far away.
     *
     * The latency is omitted rather than guessed on the first frame; a "0 ms" that is
     * really "not measured yet" is the kind of detail that makes a monitor untrustworthy.
     */
    private fun linkConnectedText(host: PairedHost, latencyMillis: Long?): String {
        val context = getApplication<Application>()
        val name = host.displayName
        return if (latencyMillis == null) {
            context.getString(R.string.link_connected, name)
        } else {
            context.getString(R.string.link_connected_latency, name, latencyMillis)
        }
    }

    /**
     * Which half of the link is down.
     *
     * The relay answers with a status when it is up and something behind it is not:
     * 404/410 is "that room has no tunnel", which is the computer being offline rather
     * than the server. Everything else -- a timeout, a refused connection, 429 or a
     * 5xx from the relay itself -- is the server's side of the trip not answering. A
     * direct endpoint has no server in the middle: if it fails, the host is offline.
     */
    private fun publishLinkFailure() {
        val context = getApplication<Application>()
        val endpoint = ownership.lastEndpoint
        val status = (ownership.lastFailure as? me.shirazu.mizar.kit.UpgradeRefused)?.status
        val text = when {
            endpoint is MizarConnection.Endpoint.Direct -> context.getString(R.string.link_host_offline)
            status == 404 || status == 410 -> context.getString(R.string.link_host_offline)
            else -> context.getString(R.string.link_server_unresponsive)
        }
        publishLinkNotice(text)
    }

    /** Write the notice once; the same sentence twice in a row is not news. */
    private fun publishLinkNotice(text: String) {
        if (text == lastLinkNotice) return
        lastLinkNotice = text
        ConnectionService.update(getApplication(), text)
        note("link notice: $text")
    }

    /**
     * Remember the round trip, and say it in the notice when it is news.
     *
     * A few milliseconds of jitter is not news: the notice is a monitor, not a
     * speedometer, so it is rewritten only when the number has moved by something a
     * person would notice, or when it was never measured before.
     */
    private fun recordLatency(millis: Long) {
        val rounded = millis.coerceIn(1, 9_999)
        val previous = _state.value.latencyMillis
        _state.update {
            it.copy(
                latencyMillis = rounded,
                latencyHistory = (it.latencyHistory + rounded).takeLast(30),
            )
        }
        val host = _state.value.host ?: return
        if (previous == null || kotlin.math.abs(rounded - previous) >= LATENCY_NOTICE_STEP_MILLIS) {
            publishLinkNotice(linkConnectedText(host, rounded))
        }
    }

    /**
     * Notice when the live connection dies, and reconnect.
     *
     * The connection layer already reports a close — `closeSocket` ends on
     * `State.Failed` — but nothing in this app ever watched that state. So a dropped
     * socket left the app looking connected: sessions still listed, every poll failing
     * silently, no error anywhere, and no way back except relaunching the app. That is
     * exactly what a host restart used to do to the phone.
     */
    /** Notice a close the connection layer already reports, and act on the live one only. */
    private fun watchConnection(socket: MizarConnection, host: PairedHost) {
        monitor.watchConnection(
            socket = SocketMonitor(socket),
            // A replaced socket failing later is old news, and two loops would fight.
            isLive = { ownership.owns(socket) },
            onFailed = { message ->
                hostTools.onDisconnected()
                beginReconnect(host, message)
            },
        )
    }

    // ── reconnecting ────────────────────────────────────────────────────────
    //
    // The loop lives in ReconnectCoordinator: it never gives up, it waits before
    // showing the banner, and it stops when the credential is refused. What stays here
    // is the dialling it asks for and the two things that follow a success.

    private val reconnect = ReconnectCoordinator(
        store = store,
        scope = viewModelScope,
        strings = strings,
        note = ::note,
        stopWatchers = ::stopWatchers,
        redial = { host -> connect(host) },
        afterReconnected = ::refreshAfterReconnect,
        announcePresence = { setPresence(foreground) },
        publishNotice = ::publishLinkNotice,
        connected = { ownership.current != null },
    )

    /** Retry a dropped connection; the loop and its rules live in the domain. */
    private fun beginReconnect(host: PairedHost, reason: String) {
        // The local kernel is not redialled: its synthetic host cannot be reached by
        // an ordinary dial, and the product promise is foreground-only. A reconnect
        // that slipped through here would also silently swap the screen back to the
        // computer the operator just left.
        if (_state.value.localAgentActive) {
            onLocalKernelLost(reason)
            return
        }
        reconnect.begin(host, reason)
    }

    // ── notifications ───────────────────────────────────────────────────────
    //
    // The rules live in NotificationCoordinator: a transition is what counts, only in
    // the background, and quiet hours never silence a blocked agent. What stays here
    // is the wiring: the transcript tail a notice describes itself from, and the one
    // call that actually posts.

    private val notifier = NotificationCoordinator(
        store = store,
        baseline = object : me.shirazu.dshmizar.domain.RunningBaseline {
            private fun key(): String? = _state.value.host?.storageKey

            override fun runningSession(hostId: String, sessionId: String): Boolean =
                key()?.let { activity.runningSession(it, sessionId) } == true

            override fun setRunningSession(hostId: String, sessionId: String, running: Boolean) {
                key()?.let { activity.setRunningSession(it, sessionId, running) }
            }
        },
        text = strings,
        note = ::note,
        quietHours = { activity.quietHours() },
        hourOfDay = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
        isForeground = { foreground },
        tail = { sessionId ->
            ownership.current?.let { socket ->
                runCatching {
                    socket.call<SessionMessagesResult>(
                        "session.messages",
                        payload(*pageAddress(sessionId), "maxMessages" to me.shirazu.mizar.kit.jsonInt(12)),
                    )
                }.getOrNull()
            }
        },
        postNotice = { title, body, sessionId, finished ->
            val app = getApplication<Application>()
            runCatching {
                // Its own range: a completion must not replace a waiting card.
                if (finished) {
                    Notifications.show(
                        app,
                        title,
                        body,
                        sessionId,
                        baseId = me.shirazu.dshmizar.push.Notifications.FINISHED_NOTIFICATION_BASE,
                    )
                } else {
                    Notifications.show(app, title, body, sessionId)
                }
            }.getOrDefault(false)
        },
    )

    /** Notify the sessions whose turn just ended, while the operator is elsewhere. */
    private suspend fun announceFinishedTurns(rows: List<SessionRow>) = notifier.announceFinished(rows)

    /** Try the stored host again, patiently. */
    fun retry() {
        reconnect.cancel()
        val host = _state.value.host
        if (host == null) {
            start()
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(phase = Phase.CONNECTING, problem = null, offlineBrowser = false) }
            connect(host)
        }
    }

    /**
     * Read the sessions the phone already knows while the host is away.
     *
     * The session list and the transcript cache are on disk; an unreachable computer
     * is not a reason to make them unreadable. Sending still fails, which is what the
     * shell's own error surfaces say.
     */
    fun browseOffline() {
        _state.update { it.copy(offlineBrowser = true) }
    }

    /**
     * Read the delegated children's own names, once per child.
     *
     * The session list carries the children but not their titles; iOS shows the
     * title from the child's usage frame, else its first prompt. Same sources here,
     * read only when the board is opened -- the app deliberately never syncs
     * subagent pages in bulk.
     */
    fun loadSubagentTitles() {
        val selected = _state.value.selectedSessionId ?: return
        if (_state.value.subagentLoading) return
        val children = _state.value.sessions.filter {
            it.isSubagent && it.parentSessionId == selected
        }
        val pending = children.map { it.sessionId }.filterNot { it in _state.value.subagentTitles }.take(20)
        if (pending.isEmpty()) return
        val socket = ownership.current ?: return
        _state.update { it.copy(subagentLoading = true) }
        viewModelScope.launch {
            try {
                for (childId in pending) {
                    val title = readSubagentTitle(socket, childId)
                    if (title != null) {
                        _state.update { it.copy(subagentTitles = it.subagentTitles + (childId to title)) }
                    }
                }
            } finally {
                _state.update { it.copy(subagentLoading = false) }
            }
        }
    }

    /** The child's usage-frame title, else the first line of its first prompt. */
    private suspend fun readSubagentTitle(socket: MizarConnection, childId: String): String? {
        val fromStats = runCatching {
            socket.call<SessionStatsResult>("session.stats", payload("sessionId" to jsonString(childId)))
        }.getOrNull()?.stats?.title?.takeIf { it.isNotBlank() }
        if (fromStats != null) {
            note("subagent title $childId -> stats")
            return fromStats
        }
        val title = runCatching {
            // The tail of a short delegated session usually contains its whole log;
            // 200 records is the same page size the conversation asks for and enough
            // to reach the prompt the child was given.
            val page = socket.call<SessionMessagesResult>(
                "session.messages",
                payload(*pageAddress(childId), "maxMessages" to me.shirazu.mizar.kit.jsonInt(200)),
            )
            Conversation.items(page)
                .filterIsInstance<ConversationItem.Message>()
                .firstOrNull { it.role == ConversationItem.Role.USER }
                ?.text
                ?.lineSequence()
                ?.map { it.trim() }
                ?.firstOrNull { it.isNotEmpty() }
                ?.take(80)
        }.getOrNull()
        note("subagent title $childId -> ${title ?: "miss"}")
        return title
    }

    /**
     * Open another Mac that is already paired.
     *
     * The session list and the open conversation are cleared first: they belong to
     * the previous host, and leaving them on screen while the new one connects shows
     * one machine's conversations under another machine's name.
     */
    fun openHost(hostId: String) {
        invalidateConnectionScope(unregisterPush = true)
        viewModelScope.launch {
            val host = credentials.loadAll().firstOrNull { it.storageKey == hostId } ?: return@launch
            _state.update {
                it.withoutHostScope().copy(
                    host = host,
                    phase = Phase.CONNECTING,
                )
            }
            composerInput.open(null)
            connect(host)
        }
    }

    /**
     * Give a paired computer a label of the operator's own, or take one away.
     * An empty label means "use the machine's own name" (`PairedHost.renamed`).
     */
    fun renameHost(hostId: String, label: String?) {
        viewModelScope.launch {
            val current = credentials.loadAll().firstOrNull { it.storageKey == hostId } ?: return@launch
            val renamed = current.renamed(to = label)
            credentials.save(renamed)
            val hosts = loadScopedHosts()
            _state.update {
                it.copy(
                    hosts = hosts,
                    host = if (it.host?.storageKey == hostId) renamed else it.host,
                    pendingNameHostId = if (it.pendingNameHostId == current.hostId) null else it.pendingNameHostId,
                )
            }
        }
    }

    /** The naming prompt was declined: naming is optional, and "skip" is final. */
    fun dismissNaming() {
        _state.update { it.copy(pendingNameHostId = null) }
    }

    /**
     * Go to the pairing screen without forgetting anything.
     *
     * The connection is dropped while pairing, because a code is redeemed by a phone
     * that is not yet a client of anything.
     */
    fun startPairing() {
        invalidateConnectionScope(unregisterPush = true)
        viewModelScope.launch {
            clearAttachments()
            hostTools.onDisconnected()
            _state.update {
                it.withoutHostScope()
            }
            composerInput.open(null)
        }
    }

    /** Forget one Mac, here and at the relay. */
    fun forget(hostId: String) {
        viewModelScope.launch {
            val target = credentials.loadAll().firstOrNull { it.storageKey == hostId }
            val wasOpen = _state.value.host?.storageKey == hostId
            if (wasOpen) {
                invalidateConnectionScope(unregisterPush = true)
            } else if (target != null) {
                AndroidPushNotifications.cancelScope(getApplication(), target.pushIdentity())
            }
            credentials.remove(hostId)
            indexStore.remove(hostId)
            stash.remove(hostId)
            hostTools.forgetHost(hostId)
            val hosts = loadScopedHosts()
            if (wasOpen) {
                _state.update {
                    it.withoutHostScope().copy(
                        phase = if (hosts.isEmpty()) Phase.UNPAIRED else Phase.CONNECTING,
                        hosts = hosts,
                    )
                }
                composerInput.open(null)
                hosts.lastOrNull()?.let { connect(it) }
            } else {
                _state.update { it.copy(hosts = hosts) }
            }
        }
    }

    // ── sessions ────────────────────────────────────────────────────────────

    fun refreshSessions() {
        // A manual refresh is also a natural moment to look for the LAN again: the
        // operator pulled because something looked stale, often after moving onto the
        // same Wi-Fi as the computer.
        val host = _state.value.host
        val socket = ownership.current
        val welcome = _state.value.welcome
        if (host != null && socket != null && welcome != null) maybeSwitchToLan(host, socket, welcome)
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                refreshSessionsNow()
                lastRefreshAt = System.currentTimeMillis()
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    private suspend fun refreshSessionsNow() {
        val socket = ownership.current ?: return
        val list = try {
            socket.call<SessionListResult>("session.list")
        } catch (error: Throwable) {
            _state.update { it.copy(problem = messageOf(error, addressOf())) }
            return
        }

        // Best effort, and an empty answer is treated as no answer: a host that
        // genuinely has no workspaces is a host with no sessions, and clearing the
        // set here would empty the list it is used to filter.
        val workspaces = runCatching {
            socket.call<WorkspaceListResult>("workspace.list").items
        }.getOrNull()

        // A connection is scoped to one agent on a computer that fronts several:
        // the host's list may describe all of them, but this screen may only draw
        // the ones the open scope owns. A row naming no engine is kept -- an older
        // host, or a single-agent one, has no markers to filter on.
        val engine = _state.value.agentCatalog.current?.engine
        val scoped = AgentScoping.sessions(list.items, engine)
        val scopedWorkspaces = workspaces?.let { rows -> AgentScoping.workspaces(rows, engine) }
        hostSessionRows = scoped
        val stashState = _state.value.host
            ?.let { host ->
                runCatching {
                    stash.pruneIndex(host, scoped.mapTo(HashSet()) { it.sessionId })
                }.getOrNull()
            }

        _state.update { current ->
            current.copy(
                sessions = stashState?.let { StashCache.mergedSessions(scoped, it) } ?: scoped,
                workspaces = if (scopedWorkspaces == null) current.workspaces else scopedWorkspaces,
                workspacePaths = if (scopedWorkspaces.isNullOrEmpty()) current.workspacePaths else scopedWorkspaces.map { it.path }.toSet(),
                problem = null,
            )
        }
        index.regroup()
        index.persist()
        // The host's list is the authority on whether the selected turn is still
        // running. If the open conversation still thinks it is, that copy is stale --
        // a host that does not broadcast `turn.settled` (an older plugin) would
        // otherwise leave the row running for ever.
        val selected = _state.value.selectedSessionId
        if (selected != null) {
            val rowRunning = list.items.firstOrNull { it.sessionId == selected }?.running == true
            val lastInFlight = _state.value.turns.lastOrNull()?.let { it.isRunning || it.isPending } == true
            if (!rowRunning && lastInFlight) refreshConversationQuietly()
            // The transcript becomes the settled turn's owner as soon as the host says
            // the turn is over; keeping the live copy too would draw the answer twice.
            if (!rowRunning) dropCaughtUpLiveTurn(selected)
        }
        announceFinishedTurns(list.items)
        liveTurn.sync(list.items)
        // The screen opens on what was last read, once: after that the operator is in
        // control of where they are.
        index.restoreLastSession()
        prefetchRecentConversations(socket, scoped)
    }

    /**
     * Warm the cache for the next few sessions with one `session.sync` batch.
     *
     * Best effort by design: a host that predates the method is remembered for the
     * connection's lifetime, a failure is dropped (the on-demand read still works),
     * and the batch is bounded in sessions, messages and bytes so a metered relay is
     * not asked to carry a second copy of everything.
     */
    private fun prefetchRecentConversations(socket: MizarConnection, sessions: List<SessionRow>) {
        if (syncUnsupported) return
        val host = _state.value.host ?: return
        if (_state.value.localAgentActive) return
        val now = System.currentTimeMillis()
        if (now - prefetchedAtMillis < PREFETCH_INTERVAL_MILLIS) return
        if (prefetchJob?.isActive == true) return
        val candidates = ConversationPrefetch.candidates(sessions, _state.value.selectedSessionId)
        if (candidates.isEmpty()) return
        prefetchedAtMillis = now
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            val requests = candidates.map { row ->
                val cached = runCatching { conversationCache.load(host.storageKey, row.sessionId) }.getOrNull()
                val lastSeq = cached?.messages?.records?.lastOrNull()?.let(::seqOf)
                // A cache that holds records covers up to its own write instant; claiming
                // the row's timestamp instead would ask "is my row newer than my row".
                SessionSyncRequest(
                    sessionId = row.sessionId,
                    cursor = lastSeq?.let { SessionMessagesCursor.After(it) } ?: SessionMessagesCursor.Empty,
                    updatedAt = if (lastSeq == null) null else cached?.updatedAtMillis?.toDouble(),
                    maxMessages = PREFETCH_MESSAGES,
                )
            }
            val outcome = runCatching {
                socket.syncSessions(requests, maxBytes = PREFETCH_MAX_BYTES, maxItems = requests.size)
            }.onFailure {
                // Prefetch is an optimisation: never let its failure look like a broken
                // connection, but keep one line so "why is the cache cold?" is answerable.
                note("prefetch failed: ${it.message}")
            }.getOrNull() ?: return@launch
            when (outcome) {
                SessionSyncOutcome.Unsupported -> {
                    syncUnsupported = true
                    note("prefetch: host predates session.sync")
                }

                is SessionSyncOutcome.Answered -> {
                    var warmed = 0
                    for (item in outcome.result.items) {
                        if (item.error != null || item.unchanged == true) continue
                        val page = item.messages ?: continue
                        if (!ownership.owns(socket)) return@launch
                        conversationCache.record(host.storageKey, item.sessionId, page)
                        warmed += 1
                    }
                    note("prefetch: warmed $warmed of ${requests.size} session(s)")
                }
            }
        }
    }

    /** The log position inside a cached record, wrapped or bare. */
    private fun seqOf(record: JsonElement): Int? {
        val obj = record as? JsonObject ?: return null
        val seq = (obj["event"] as? JsonObject)?.get("seq") ?: obj["seq"]
        return (seq as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    }

    // ── catalog change bursts ───────────────────────────────────────────────
    //
    // A computer that is working creates, renames and settles sessions in bursts.
    // One `session.list` per event would be one round trip per event over a metered
    // relay, so many events become one read: 250 ms of quiet, and never more often
    // than once every two seconds.

    private var catalogRefreshJob: Job? = null
    private var catalogRefreshedAt = 0L

    private fun scheduleCatalogRefresh() {
        catalogRefreshJob?.cancel()
        catalogRefreshJob = viewModelScope.launch {
            delay(CATALOG_MERGE_MILLIS)
            val since = System.currentTimeMillis() - catalogRefreshedAt
            if (since in 0 until CATALOG_SILENCE_MILLIS) {
                delay(CATALOG_SILENCE_MILLIS - since)
            }
            runCatching { refreshSessionsNow() }
            // If the open conversation belongs to a session the host just changed, its
            // last page is stale in the same way a settled turn leaves it stale.
            if (_state.value.selectedSessionId != null) refreshConversationQuietly()
            catalogRefreshedAt = System.currentTimeMillis()
        }
    }

    /**
     * Throw the local copy of the session data away and read it again.
     *
     * The settings screen's 「完全刷新本地会话数据」: it clears the transcript cache
     * (not the index of what exists), drops the in-memory page, then re-reads the
     * list and the open conversation. Useful when a phone has been away long enough
     * that merging a delta would keep a half-page the host no longer agrees with.
     *
     * [onDone] reports how many sessions the host listed and whether it answered at
     * all, so the guide's refresh step can say what happened instead of guessing.
     */
    fun clearSessionDataAndReload(onDone: (sessions: Int, reached: Boolean) -> Unit = { _, _ -> }) {
        if (_state.value.refreshing || _state.value.cacheRebuild.running) {
            onDone(_state.value.sessions.size, false)
            return
        }
        _state.update {
            it.copy(
                refreshing = true,
                cacheRebuild = CacheRebuildUiState(running = true),
            )
        }
        viewModelScope.launch {
            try {
                val socket = ownership.current
                val host = _state.value.host
                if (socket == null || host == null) {
                    _state.update {
                        it.copy(
                            cacheRebuild = it.cacheRebuild.copy(
                                running = false,
                                error = getApplication<Application>().getString(R.string.cache_rebuild_offline),
                            ),
                        )
                    }
                    onDone(_state.value.sessions.size, false)
                    return@launch
                }

                // Confirmation precedes every destructive step. If this read
                // fails, no old host row, transcript or stash row is touched.
                val list = runCatching { socket.call<SessionListResult>("session.list") }.getOrElse {
                    _state.update { current ->
                        current.copy(
                            cacheRebuild = current.cacheRebuild.copy(
                                running = false,
                                error = messageOf(it, addressOf()),
                            ),
                        )
                    }
                    onDone(_state.value.sessions.size, false)
                    return@launch
                }
                val engine = _state.value.agentCatalog.current?.engine
                val confirmed = AgentScoping.sessions(list.items, engine)
                hostSessionRows = confirmed
                val workspaces = runCatching {
                    socket.call<WorkspaceListResult>("workspace.list").items
                }.getOrNull()
                val scopedWorkspaces = workspaces?.let { rows -> AgentScoping.workspaces(rows, engine) }
                val stashState = runCatching {
                    stash.pruneIndex(
                        host,
                        confirmed.mapTo(HashSet()) { it.sessionId },
                    )
                }.getOrNull()
                _state.update {
                    it.copy(
                        sessions = stashState?.let { state ->
                            StashCache.mergedSessions(confirmed, state)
                        } ?: confirmed,
                        workspaces = if (scopedWorkspaces == null) it.workspaces else scopedWorkspaces,
                        workspacePaths = if (scopedWorkspaces.isNullOrEmpty()) {
                            it.workspacePaths
                        } else {
                            scopedWorkspaces.map { row -> row.path }.toSet()
                        },
                        cacheRebuild = CacheRebuildUiState(
                            running = true,
                            total = confirmed.size,
                        ),
                    )
                }
                index.regroup()
                index.persist()

                var done = 0
                for (row in confirmed) {
                    _state.update {
                        it.copy(
                            cacheRebuild = it.cacheRebuild.copy(
                                running = true,
                                currentSessionId = row.sessionId,
                                failedSessionId = null,
                                error = null,
                            ),
                        )
                    }
                    val page = try {
                        socket.call<SessionMessagesResult>(
                            "session.messages",
                            payload(
                                *pageAddress(row.sessionId),
                                "maxMessages" to me.shirazu.mizar.kit.jsonInt(FULL_PAGE),
                                "afterSeq" to kotlinx.serialization.json.JsonNull,
                            ),
                        )
                    } catch (error: Throwable) {
                        // Previous sessions were replaced one at a time. This
                        // session keeps its old file because replace() was not
                        // reached. Retry starts with the same confirmed host.
                        _state.update {
                            it.copy(
                                cacheRebuild = it.cacheRebuild.copy(
                                    running = false,
                                    done = done,
                                    failedSessionId = row.sessionId,
                                    error = messageOf(error, addressOf()),
                                ),
                            )
                        }
                        onDone(confirmed.size, true)
                        return@launch
                    }
                    conversationCache.replace(host.storageKey, row.sessionId, page)
                    runCatching {
                        socket.call<SessionStatsResult>(
                            "session.stats",
                            payload("sessionId" to jsonString(row.sessionId)),
                        )
                    }.getOrNull()?.let { stats ->
                        runCatching {
                            conversationCache.recordStats(host.storageKey, row.sessionId, stats)
                        }
                    }
                    done += 1
                    _state.update {
                        it.copy(
                            cacheRebuild = it.cacheRebuild.copy(
                                done = done,
                                currentSessionId = null,
                            ),
                        )
                    }
                }

                // The host list is now confirmed and every listed session has
                // a fresh file. Only now may stale host-local transcript files
                // be removed.
                conversationCache.retainSessions(
                    host.storageKey,
                    confirmed.mapTo(HashSet()) { it.sessionId },
                )
                val selected = _state.value.selectedSessionId
                if (selected != null && confirmed.any { it.sessionId == selected }) {
                    conversationCache.load(host.storageKey, selected)?.let { cached ->
                        conversation.show(cached.messages, forSession = selected)
                        cached.stats?.let { stats -> applyStats(stats.stats) }
                    }
                    conversation.applyStashRestore(selected)
                    reload(tail = FULL_PAGE)
                    openLiveStream(selected)
                }
                _state.update {
                    it.copy(
                        cacheRebuild = it.cacheRebuild.copy(
                            running = false,
                            done = confirmed.size,
                            currentSessionId = null,
                            failedSessionId = null,
                            error = null,
                            completed = true,
                        ),
                    )
                }
                lastRefreshAt = System.currentTimeMillis()
                onDone(confirmed.size, true)
            } catch (error: Throwable) {
                _state.update {
                    if (!it.cacheRebuild.running) {
                        it
                    } else {
                        it.copy(
                            cacheRebuild = it.cacheRebuild.copy(
                                running = false,
                                failedSessionId = it.cacheRebuild.currentSessionId,
                                error = messageOf(error, addressOf()),
                            ),
                        )
                    }
                }
                onDone(_state.value.sessions.size, true)
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    fun dismissCacheRebuild() {
        if (_state.value.cacheRebuild.running) return
        _state.update { it.copy(cacheRebuild = CacheRebuildUiState()) }
    }

    /**
     * Re-read the session list, as the guide's refresh step does.
     *
     * Unlike [clearSessionDataAndReload] this keeps the cached transcripts: it is the
     * "refresh what the computer has" step, not "throw my copy away".
     */
    fun refreshSessionMetadata(onDone: (sessions: Int, reached: Boolean) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            val reached = runCatching { refreshSessionsNow() }.isSuccess
            onDone(_state.value.sessions.size, reached)
        }
    }

    // ── the state channel: the running turn, live ───────────────────────────
    //
    // The host pushes one small binary frame per state change and one heartbeat
    // every five seconds; `protocol/state-channel-v1.md` is the contract. The
    // reducer lives in mizarkit (`TurnStream`, ported from iOS); the app maps its
    // snapshot onto the screen and, when a turn ends, refreshes the transcript.

    private val stream = TurnStream()
    private var streamSession: String? = null
    private var streamJob: Job? = null
    private var lastStreamFrameAtMillis: Long? = null

    private fun startStateChannel(socket: MizarConnection) {
        streamJob?.cancel()
        note("state channel listening")
        streamJob = viewModelScope.launch {
            socket.stateFrames.collect { delivered ->
                if (!ownership.owns(socket)) return@collect
                onStateFrame(delivered)
            }
        }
    }

    private fun onStateFrame(delivered: DeliveredStateFrame) {
        val selected = _state.value.selectedSessionId ?: return
        if (delivered.sessionId != selected) return
        if (streamSession != selected) {
            streamSession = selected
            stream.beginTurn(null)
        }
        lastStreamFrameAtMillis = System.currentTimeMillis()
        val changed = stream.apply(delivered.frame)
        // A heartbeat renews an interval without changing anything the screen draws;
        // republishing it would rebuild the conversation once every five seconds.
        if (changed) publishLiveTurn()
    }

    /**
     * Start the live turn for [sessionId], replaying what the host kept for it.
     *
     * The journal replay is the only way to see a turn that started while the phone
     * was away: state frames are forward-only and heartbeats carry no text. A host
     * that answers `NOT_IMPLEMENTED` simply has no replay — the live frames still
     * work, and an empty snapshot draws nothing until they arrive.
     */
    private fun openLiveStream(sessionId: String?) {
        if (sessionId == null) {
            streamSession = null
            lastStreamFrameAtMillis = null
            _state.update { it.copy(liveTurn = null) }
            return
        }
        streamSession = sessionId
        stream.beginTurn(null)
        lastStreamFrameAtMillis = null
        publishLiveTurn()
        viewModelScope.launch {
            val replay = runCatching { ownership.current?.streamSession(sessionId) }.getOrNull()
                ?: return@launch
            if (_state.value.selectedSessionId != sessionId) return@launch
            stream.replace(replay)
            publishLiveTurn()
        }
    }

    private fun publishLiveTurn() {
        val selected = _state.value.selectedSessionId
        if (selected == null || streamSession != selected) {
            _state.update { it.copy(liveTurn = null) }
            return
        }
        val snapshot = stream.snapshot()
        val last = _state.value.turns.lastOrNull()
        // The stream itself is the witness that a turn is running: a prompt that the
        // host has opened but the transcript has not caught up with yet has no
        // history row, and trusting the history alone drew it as already settled.
        val streamRunning = !snapshot.finished &&
            (snapshot.current != null || snapshot.blocks.isNotEmpty())
        val running = streamRunning || last?.isRunning == true
        val view = snapshot.toUi(
            sessionId = selected,
            running = running,
            // Times only mean something when the history row really is this turn; a
            // live stream that arrived before its row would otherwise borrow the
            // previous turn's clock and show a made-up duration.
            startedAtMillis = last?.takeIf { it.isRunning }?.startedAtMillis,
            endedAtMillis = if (running) null else last?.takeIf { !it.isRunning }?.endedAtMillis,
            lastFrameAtMillis = lastStreamFrameAtMillis,
        )
        _state.update { it.copy(liveTurn = view) }
    }

    /**
     * Drop a settled live copy once the transcript has the same ending.
     *
     * The session list is the first place that says a turn is over; the conversation
     * refresh follows within a round trip. Clearing only when both agree keeps the
     * stream's answer visible until the history can draw it, and stops a duplicate
     * "completed" block afterwards.
     */
    private fun dropCaughtUpLiveTurn(sessionId: String) {
        if (streamSession != sessionId) return
        val view = _state.value.liveTurn ?: return
        if (!view.settled || view.stream.blocks.isEmpty()) return
        val last = _state.value.turns.lastOrNull() ?: return
        if (last.isRunning || last.isPending) return
        stream.beginTurn(null)
        streamSession = null
        lastStreamFrameAtMillis = null
        _state.update { it.copy(liveTurn = null) }
    }

    // ── usage, agents, the guide ────────────────────────────────────────────

    /**
     * Read the home page's usage history.
     *
     * A host without the method (an older AGI Mizar) answers `NOT_IMPLEMENTED`; the
     * null result keeps the section hidden rather than drawing zeroes.
     */
    fun loadUsageOverview(force: Boolean = false) {
        if (_state.value.usageLoading) return
        if (!force && _state.value.usageOverview != null) return
        val socket = ownership.current ?: return
        _state.update { it.copy(usageLoading = true) }
        viewModelScope.launch {
            val answered = runCatching { socket.usageOverview() }.getOrNull()
            _state.update {
                it.copy(
                    usageLoading = false,
                    usageOverview = answered?.toAppHistory() ?: it.usageOverview,
                    usageUpdatedAtMillis = if (answered != null) System.currentTimeMillis() else it.usageUpdatedAtMillis,
                )
            }
        }
    }

    // ── inline pictures ─────────────────────────────────────────────────────
    //
    // The store lives once per process so scrolling back does not re-read the
    // computer; the bridge is the only place that knows the socket, and the gate is
    // read from the same `advancedFeaturesUnlocked` the file preview uses. A locked
    // link never asks: the presenter returns `Locked` before any call is made.

    private val images = ConversationImagePresenter(
        object : ConversationImageBridge {
            override val isUnlocked: Boolean
                get() = _state.value.advancedFeaturesUnlocked
            override val isLocalAgent: Boolean
                get() = false

            override suspend fun stat(sessionId: String, path: String): PictureFacts? {
                val socket = ownership.current ?: return null
                val stat = socket.fileStat(sessionId, path) ?: return null
                return PictureFacts(
                    path = stat.path.ifEmpty { path },
                    name = stat.name,
                    byteSize = stat.byteSize,
                    mediaType = stat.mediaType,
                    modifiedAt = stat.modifiedAt,
                )
            }

            override suspend fun read(
                sessionId: String,
                path: String,
                expectedBytes: Long,
            ): ByteArray? {
                val socket = ownership.current ?: return null
                val out = java.io.ByteArrayOutputStream()
                var offset = 0L
                // A file that claims more than the picture budget is refused by the
                // policy before this runs; the bound here is a loop guard, not a rule.
                while (offset < expectedBytes) {
                    val slice = socket.readFileSlice(
                        sessionId,
                        path,
                        offset = offset,
                        length = minOf(expectedBytes - offset, FileSlice.MAX_SLICE_BYTES.toLong()).toInt(),
                    )
                    val bytes = slice.bytes()
                    out.write(bytes)
                    offset += bytes.size
                    if (slice.eof || bytes.isEmpty()) break
                }
                return out.toByteArray().takeIf { it.isNotEmpty() }
            }
        },
    )

    /** The one inline-picture store the conversation and its history share. */
    val conversationImages: ConversationImagePresenter get() = images

    /**
     * What the app's local caches hold, for the settings file page.
     *
     * Counted on the caller's thread because the page opens rarely and the trees are
     * small; walking them on every recomposition would not be. The counts are facts
     * about this phone, never about the computer.
     */
    fun fileCacheFacts(): SettingsFileCache {
        val app = getApplication<Application>()
        val roots = listOf(
            java.io.File(app.filesDir, "conversation-cache"),
            java.io.File(app.cacheDir, "attachments"),
            java.io.File(app.cacheDir, "exports"),
            java.io.File(app.cacheDir, "file-previews"),
        )
        var files = 0
        var bytes = 0L
        for (root in roots) {
            if (!root.exists()) continue
            if (root.isFile) {
                files += 1
                bytes += root.length()
                continue
            }
            runCatching {
                root.walkTopDown().forEach { entry ->
                    if (entry.isFile) {
                        files += 1
                        bytes += entry.length()
                    }
                }
            }
        }
        return SettingsFileCache(files = files, bytes = bytes)
    }

    /** Drop the local caches the file page owns; conversations re-read from the host. */
    fun clearFileCache() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            conversationCache.clearAll()
            withContext(Dispatchers.IO) {
                runCatching { java.io.File(app.cacheDir, "attachments").deleteRecursively() }
                runCatching { java.io.File(app.cacheDir, "exports").deleteRecursively() }
                runCatching { java.io.File(app.cacheDir, "file-previews").deleteRecursively() }
                runCatching { java.io.File(app.cacheDir, "preview.pdf").delete() }
            }
            filePreviewGeneration += 1
            _state.update { it.copy(filePreview = FilePreviewUiState()) }
        }
    }

    /**
     * Read what this computer serves and which agent this phone is scoped to.
     *
     * `host.info` is the authority: it names every engine the computer hosts, which
     * are connected, and which one this connection belongs to. A host that predates
     * the field simply has no picker.
     */
    private suspend fun loadAgentCatalog(socket: MizarConnection) {
        val info = runCatching { socket.call<HostInfo>("host.info") }.getOrNull() ?: return
        val served = info.engines.orEmpty().mapNotNull { engine ->
            val parsed = AgentEngine.fromWire(engine.id) ?: return@mapNotNull null
            HostAgent(
                engine = parsed,
                label = engine.label.ifEmpty { null },
                connected = engine.connected,
                detail = engine.detail,
            )
        }
        val catalog = AgentCatalog.from(served, info.engine, activity.agentSurface())
        _state.update { it.copy(agentCatalog = catalog) }
    }

    /** Switch the conversation scope to another agent on the same computer. */
    fun chooseAgent(target: AgentTarget) {
        activity.setAgentSurface(target.surface)
        activity.setAgentEngine(target.engine)
        _state.update { it.copy(agentCatalog = it.agentCatalog.copy(current = target)) }
        // The scope travels in the hello frame, so a live socket cannot adopt it:
        // the same rule as signing in or out.
        reconnectForIdentity()
    }

    // ── the local agent ─────────────────────────────────────────────────────
    //
    // The on-device kernel is a host like any other: the same MizarConnection, the
    // same adoption, the same screens. Only the transport differs, and that is one
    // constructor argument. Nothing is stored as a paired host — the kernel has no
    // pairing, and clearing the app's data is what forgetting it means.

    private val localAgent: me.shirazu.dshmizar.localagent.LocalAgentHost by lazy {
        me.shirazu.dshmizar.localagent.LocalAgentHost(getApplication(), appVersion, deviceModel)
    }

    /** Open a short-lived settings connection to the local model configuration. */
    fun newLocalModelSettingsSession(): me.shirazu.dshmizar.localagent.LocalModelSettingsSession =
        me.shirazu.dshmizar.localagent.LocalModelSettingsSession(localAgent)

    /**
     * Create a folder in the local kernel, refresh the existing workspace list,
     * and return its path so the composer can select it immediately.
     */
    fun createLocalWorkspace(
        name: String,
        onFinished: (Result<String>) -> Unit,
    ) {
        viewModelScope.launch {
            val socket = ownership.current
            if (!_state.value.localAgentActive || socket == null) {
                onFinished(Result.failure(IllegalStateException("the local agent is not connected")))
                return@launch
            }
            val result = runCatching {
                val answer = socket.request(
                    "workspace.create",
                    me.shirazu.dshmizar.localagent.LocalWorkspaceProtocol.createPayload(name),
                )
                val path = me.shirazu.dshmizar.localagent.LocalWorkspaceProtocol.createdPath(answer)
                    ?: throw IllegalStateException("workspace.create answered without a path")
                refreshSessionsNow()
                path
            }
            withContext(Dispatchers.Main) { onFinished(result) }
        }
    }

    /** Read the on-device agent's status for the picker, the settings page and the guide. */
    fun refreshLocalAgentStatus() {
        viewModelScope.launch {
            val status = runCatching { localAgent.status() }.getOrNull()
            _state.update { it.copy(localAgentStatus = status) }
        }
    }

    /** Run conversations on this phone instead of on a computer. */
    fun useLocalAgent() {
        if (_state.value.localAgentActive) return
        val generation = invalidateConnectionScope(unregisterPush = true)
        viewModelScope.launch {
            _state.update {
                it.withoutHostScope().copy(
                    phase = Phase.CONNECTING,
                    problem = null,
                    pairingStage = null,
                    hosts = it.hosts,
                )
            }
            val report = runCatching { localAgent.ensureBooted() }.getOrNull()
            if (ownership.currentEpoch != generation) return@launch
            if (report?.ready != true) {
                _state.update {
                    it.copy(
                        phase = Phase.UNPAIRED,
                        problem = report?.bootError
                            ?: getApplication<Application>().getString(R.string.localagent_switch_unavailable),
                    )
                }
                return@launch
            }
            val host = PairedHost(
                hostId = LOCAL_HOST_ID,
                // The kernel's own host name is the emulator's model string; the row
                // above the sessions should say what the operator chose, not the
                // hardware id.
                hostName = getApplication<Application>().getString(R.string.localagent_switch_title),
                authority = me.shirazu.dshmizar.localagent.LocalAgentHost.AUTHORITY,
                deviceId = LOCAL_HOST_ID,
                deviceToken = me.shirazu.dshmizar.localagent.LocalAgentHost.LOCAL_TOKEN,
            )
            val socket = MizarConnection(
                localAgent.configuration(),
                traffic,
                makeTransport = { localAgent.openTransport() },
            )
            try {
                val welcome = socket.connect()
                adoptConnection(
                    host,
                    MizarConnection.Endpoint.Direct(me.shirazu.dshmizar.localagent.LocalAgentHost.AUTHORITY),
                    socket,
                    welcome,
                    warm = false,
                    generation = generation,
                    requireScope = false,
                )
                if (!ownership.owns(socket)) return@launch
                _state.update { it.copy(localAgentActive = true) }
                // A reconnect that was arming while the kernel booted would dial the
                // old computer a moment from now; stop it once the local socket owns
                // the screen.
                reconnect.cancel()
                refreshInteractionsNow()
                note("local agent connected")
            } catch (error: Throwable) {
                socket.disconnect()
                if (ownership.currentEpoch != generation) return@launch
                _state.update {
                    it.copy(
                        phase = Phase.FAILED,
                        localAgentActive = false,
                        pending = null,
                        problem = messageOf(
                            error,
                            me.shirazu.dshmizar.localagent.LocalAgentHost.AUTHORITY,
                        ),
                    )
                }
            }
            refreshLocalAgentStatus()
        }
    }

    /** Leave the phone's kernel and go back to the computer this phone is paired with. */
    fun leaveLocalAgent() {
        if (!_state.value.localAgentActive) return
        val host = _state.value.host
            ?.takeIf { it.deviceToken != me.shirazu.dshmizar.localagent.LocalAgentHost.LOCAL_TOKEN }
            ?: _state.value.hosts.lastOrNull()
        viewModelScope.launch {
            val generation = invalidateConnectionScope(unregisterPush = true)
            withContext(Dispatchers.IO) { localAgent.close() }
            if (ownership.currentEpoch != generation) return@launch
            _state.update {
                it.copy(
                    localAgentActive = false,
                    pending = null,
                    selectedSessionId = null,
                    sessions = emptyList(),
                    groups = emptyList(),
                    conversation = emptyList(),
                    turns = emptyList(),
                    stats = null,
                    phase = Phase.CONNECTING,
                )
            }
            if (host != null) {
                connect(host)
            } else {
                _state.update { it.copy(phase = Phase.UNPAIRED) }
            }
        }
    }

    /** Forget what the on-device kernel stored, then report the new size. */
    fun clearLocalAgentData(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            val wasActive = _state.value.localAgentActive
            val remoteHost = _state.value.hosts
                .lastOrNull { it.deviceToken != me.shirazu.dshmizar.localagent.LocalAgentHost.LOCAL_TOKEN }
            if (wasActive) closeLocalAgentConnection()
            val status = runCatching {
                withContext(Dispatchers.IO) {
                    localAgent.clearData()
                    localAgent.status().also { localAgent.close() }
                }
            }.getOrNull()
            _state.update { it.copy(localAgentStatus = status) }
            if (wasActive) {
                _state.update {
                    it.copy(
                        selectedSessionId = null,
                        sessions = emptyList(),
                        groups = emptyList(),
                        conversation = emptyList(),
                        turns = emptyList(),
                        stats = null,
                        phase = if (remoteHost == null) Phase.UNPAIRED else Phase.CONNECTING,
                    )
                }
                if (remoteHost != null) connect(remoteHost)
            }
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    /**
     * Stop everything that can answer for a local kernel before its engine goes
     * away. The pending set belongs to that socket, so it is cleared here rather
     * than left as an answerable card whose request no longer exists.
     */
    private suspend fun closeLocalAgentConnection() {
        monitor.stopConnectionWatch()
        stopWatchers()
        streamJob?.cancel()
        streamJob = null
        streamSession = null
        lastStreamFrameAtMillis = null
        stream.beginTurn(null)
        liveTurn.hide()
        val socket = ownership.release()
        runCatching { socket?.disconnect() }
        _state.update {
            it.copy(
                localAgentActive = false,
                pending = null,
                reconnecting = false,
                disconnectReason = null,
            )
        }
    }

    private fun onLocalKernelLost(reason: String) {
        if (!_state.value.localAgentActive) return
        viewModelScope.launch {
            closeLocalAgentConnection()
            withContext(Dispatchers.IO) { localAgent.close() }
            _state.update {
                it.copy(
                    phase = Phase.FAILED,
                    problem = reason,
                    pending = null,
                    liveTurn = null,
                    localAgentStatus = me.shirazu.dshmizar.localagent.LocalAgentStatus(
                        available = false,
                        bootError = reason,
                    ),
                )
            }
        }
    }

    // ── the first-run guide ─────────────────────────────────────────────────

    /** Open the guide; [replay] starts it from the top even when it was finished. */
    fun startOnboarding(replay: Boolean = false) {
        if (replay) {
            activity.setOnboardingStarted(true)
            activity.setOnboardingDone(false)
        }
        _state.update { it.copy(onboardingOpen = true, onboardingUpdate = false) }
    }

    /** The guide finished: remember it for this build and close it. */
    fun finishOnboarding() {
        activity.setOnboardingDone(true)
        activity.setOnboardingVersion(OnboardingVersion.REQUIRED)
        _state.update { it.copy(onboardingOpen = false, onboardingUpdate = false) }
    }

    private fun onboardingShouldOpen(): Pair<Boolean, Boolean> {
        val done = activity.onboardingDone()
        val stored = activity.onboardingVersion()
        return when {
            !done -> true to false
            OnboardingVersion.isUpdate(done, stored) -> true to true
            else -> false to false
        }
    }

    // ── the lock screen's card ──────────────────────────────────────────────
    //
    // The rules live in LiveTurnCoordinator: one card, rewritten only when it would
    // read differently, with a clock that starts at the first moment this phone could
    // see the turn running. What stays here is the one call that touches the system.

    private val liveTurn = LiveTurnCoordinator(
        store = store,
        now = { System.currentTimeMillis() },
        showCard = { sessionId, title, since ->
            LiveTurn.show(getApplication(), sessionId, title, since)
        },
        hideCard = { LiveTurn.hide(getApplication()) },
    )

    // ── the session list's index ────────────────────────────────────────────
    //
    // Grouping, what is remembered across launches, and the names behind the rows all
    // live in SessionIndexCoordinator. What stays here is the one navigation call it
    // cannot make itself: opening a session.

    private val index = SessionIndexCoordinator(
        store = store,
        scope = viewModelScope,
        note = ::note,
        indexStore = indexStore,
        link = { ownership.current?.let { socket -> SocketTitlesLink(socket) } },
        lastSession = { hostId -> activity.lastSession(hostId) },
        openSession = { sessionId -> selectSession(sessionId) },
    )

    /** Load titles for rows about to be drawn, one request per session, once each. */
    fun loadTitles(sessionIds: List<String>) = index.loadTitles(sessionIds)
    /**
     * Open a session, and remember it.
     *
     * "Where was I" is the one piece of navigation state worth persisting: a phone is
     * put down and picked up constantly, and re-walking list → workspace → row each
     * time is the cost of not having it.
     */
    fun selectSession(sessionId: String?) {
        val hostKey = _state.value.host?.storageKey
        if (hostKey != null) {
            activity.rememberLastSession(hostKey, sessionId)
            if (sessionId != null) {
                val now = System.currentTimeMillis()
                activity.markSeen(hostKey, sessionId, now)
                _state.update { it.copy(seenAt = it.seenAt + (sessionId to now)) }
            }
        }
        _state.update {
            it.copy(
                selectedSessionId = sessionId,
                conversation = emptyList(),
                turns = emptyList(),
                stats = null,
                oldestSeq = null,
                hasMore = false,
                exhausted = false,
                conversationError = null,
                statsError = null,
                pending = null,
                newestSeq = null,
                activity = null,
                activityExpanded = false,
                activityLoading = false,
                activityLoadingOlder = false,
                activityError = null,
            )
        }
        composerInput.open(composerScope())
        hostTools.sessionChanged()
        activityPanel.cancel()
        clearAttachments()
        // The state channel belongs to the open session: switching away drops the
        // live turn, switching to one replays whatever the host kept for it.
        openLiveStream(sessionId)
        if (sessionId == null) return
        viewModelScope.launch {
            // What was on screen last time, before the first round trip: opening a
            // session offline shows its conversation rather than an empty card.
            val activeHost = _state.value.host?.storageKey ?: return@launch
            if (activeHost.isNotEmpty()) {
                conversationCache.load(activeHost, sessionId)?.let { cached ->
                    if (_state.value.selectedSessionId == sessionId) {
                        conversation.show(cached.messages, forSession = sessionId)
                        cached.stats?.let { stats -> applyStats(stats.stats) }
                    }
                }
                conversation.applyStashRestore(sessionId)
            }
            reload()
            refreshInteractions()
        }
    }

    /** Create a session whose first prompt is already typed: create, then send. */
    fun createSessionWithPrompt(cwd: String, prompt: String) {
        viewModelScope.launch {
            val socket = ownership.current ?: return@launch
            _state.update { it.copy(busy = true) }
            try {
                val created = socket.call<CreateSessionResult>(
                    "session.create",
                    buildJsonObject { put("cwd", cwd) },
                )
                applyNewSessionModel(socket, created.sessionId)
                refreshSessionsNow()
                selectSession(created.sessionId)
                sendPrompt(prompt)
            } catch (error: Throwable) {
                _state.update { it.copy(problem = messageOf(error, addressOf())) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** Create a session in a directory, which the host turns into a workspace. */
    fun createSession(cwd: String) {
        viewModelScope.launch {
            val socket = ownership.current ?: return@launch
            _state.update { it.copy(busy = true) }
            try {
                // Only `cwd`. The host resolves it to a workspace and creates one when
                // DSH has none; sending `workspaceId` as well is refused outright, and
                // a session that belongs to no workspace is one the Mac never lists.
                val created = socket.call<CreateSessionResult>(
                    "session.create",
                    buildJsonObject { put("cwd", cwd) },
                )
                applyNewSessionModel(socket, created.sessionId)
                // Workspaces too, or the new session's directory is not in the set the
                // list filters by and the session would vanish from this screen.
                refreshSessionsNow()
                selectSession(created.sessionId)
            } catch (error: Throwable) {
                _state.update { it.copy(problem = messageOf(error, addressOf())) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    // ── the open conversation ───────────────────────────────────────────────
    //
    // The latch that keeps two reads from overlapping, the epoch check that drops a
    // page from a replaced socket, the paging cursors and the cache write all live in
    // ConversationCoordinator. These keep the names the screens already call, and hand
    // the socket over as a link so the domain never sees one.

    private val conversation = ConversationCoordinator(
        store = store,
        scope = viewModelScope,
        note = ::note,
        describe = { error -> messageOf(error, addressOf()) },
        epoch = { ownership.currentEpoch },
        link = { ownership.current?.let { socket -> SocketConversationLink(socket) } },
        // A lambda, not a method reference: the settings coordinator is built further
        // down this class, and a bound reference would capture it before it exists.
        applyStats = { frame -> settings.applyStats(frame) },
        recordPage = { storageKey, sessionId, page ->
            conversationCache.record(storageKey, sessionId, page)
        },
        recordStats = { storageKey, sessionId, stats ->
            conversationCache.recordStats(storageKey, sessionId, stats)
        },
        stashProjection = { storageKey, sessionId, existingTurns ->
            stash.state(storageKey)?.let { state ->
                StashCache.projection(state, sessionId, existingTurns)
            }
        },
    )

    /** Load the open session: latch, epoch guard and the one retry live in the domain. */
    suspend fun reload(tail: Int = FULL_PAGE, afterSeq: Int? = null) = conversation.reload(tail, afterSeq)

    /** One page of records, then the figures. */
    private suspend fun loadOnce(tail: Int = FULL_PAGE, afterSeq: Int? = null) =
        conversation.readOnce(tail, afterSeq)

    /** One round trip for the whole screen, when the host implements it. */
    private suspend fun loadBundle(tail: Int, afterSeq: Int?): Boolean =
        conversation.refreshBundle(tail, afterSeq)

    suspend fun loadOlder(): Int? = conversation.loadOlder()

    fun loadTurnDetail(turn: Int) = conversation.loadTurnDetail(turn)

    /** The complete identity a draft belongs to; no session id is treated as global. */
    private fun composerScope(): ComposerScope? {
        val current = _state.value
        val host = current.host ?: return null
        val sessionId = current.selectedSessionId ?: return null
        val accountId = current.account.session?.profile?.id
        val serverId = when {
            current.localAgentActive -> "local"
            current.isSelfHosted -> current.serverSelection.scope(null)
            accountId != null -> current.serverSelection.scope(accountId)
            else -> return null
        }
        return ComposerScope(
            serverId = serverId,
            accountId = accountId ?: if (current.localAgentActive) "local" else "selfhost",
            hostId = host.storageKey,
            sessionId = sessionId,
        )
    }


    fun sendPrompt(text: String) {
        hostTools.cancelEnhancement()
        prompts.send(text, steer = shouldSteer())
    }

    /** Submit the open field, keeping text on the phone while a turn is running. */
    fun submitComposer(running: Boolean) {
        hostTools.cancelEnhancement()
        composerInput.submit(
            running = running,
            steerByDefault = _state.value.steerByDefault,
            hasAttachments = _state.value.attachments.any { it.readyId != null },
        )
    }

    /** Send the one held prompt now. A running turn receives it as steer. */
    fun sendPendingComposer(running: Boolean) {
        hostTools.cancelEnhancement()
        composerInput.sendPending(running)
    }

    fun returnPendingComposer() = composerInput.returnPending()

    fun deletePendingComposer() = composerInput.deletePending()

    fun dismissComposerNotice() = composerInput.dismissNotice()

    fun composerDictationSupported(): Boolean =
        ComposerDictation.isSupported(getApplication())

    fun showComposerNotice(notice: ComposerNotice) = composerInput.showNotice(notice)

    fun beginComposerDictation() {
        val composer = _state.value.composer
        dictation.begin(composer.selectionStart, composer.selectionEnd)
    }

    fun endComposerDictation() = dictation.finish()

    /** Whether this submission should guide the running turn instead of queueing. */
    private fun shouldSteer(): Boolean =
        _state.value.steerByDefault && _state.value.turns.lastOrNull()?.isRunning == true

    /**
     * Run the computer's own context compaction on the open session.
     *
     * The answer is only an acknowledgement: the effect on screen arrives through
     * the state channel (`compacting`, then a terminal state), not from this result.
     */
    fun compactSession() {
        val sessionId = _state.value.selectedSessionId ?: return
        val socket = ownership.current ?: return
        viewModelScope.launch {
            runCatching { socket.compactSession(sessionId) }
                .onSuccess { result ->
                    if (result == null) {
                        _state.update { it.copy(problem = getApplication<Application>().getString(R.string.host_too_old)) }
                    }
                }
                .onFailure { error -> _state.update { it.copy(problem = messageOf(error, addressOf())) } }
        }
    }

    /**
     * Branch the open conversation at one finished turn's boundary.
     *
     * @param atSeq the turn's true inclusive `turn/end.seq`, never a turn number:
     *   the host validates that the boundary exists and is complete.
     */
    fun forkSession(atSeq: Int) {
        val sessionId = _state.value.selectedSessionId ?: return
        val socket = ownership.current ?: return
        viewModelScope.launch {
            runCatching { socket.forkSession(sessionId, atSeq) }
                .onSuccess { fork ->
                    if (fork == null) {
                        _state.update { it.copy(problem = getApplication<Application>().getString(R.string.host_too_old)) }
                        return@onSuccess
                    }
                    refreshSessionsNow()
                    selectSession(fork.sessionId)
                }
                .onFailure { error -> _state.update { it.copy(problem = messageOf(error, addressOf())) } }
        }
    }

    // ── attachments ─────────────────────────────────────────────────────────
    //
    // The domain lives in AttachmentCoordinator; these keep the names the composer
    // already calls. The upload is handed over as a provider, so the coordinator
    // never sees a socket and its own tests need no server.

    private val attachments = AttachmentCoordinator(
        store = store,
        scope = viewModelScope,
        io = Dispatchers.IO,
        text = strings,
        note = ::note,
        transport = { ownership.current?.let { socket -> AttachmentUploader(socket.attachmentRpc()) } },
    )

    fun addAttachment(file: File, name: String, kind: String, mediaType: String?) =
        attachments.add(file, name, kind, mediaType)

    /** Drop one staged attachment, and its local copy. */
    fun removeAttachment(key: String) = attachments.remove(key)

    /** Drop every staged attachment after a send, or when the session changes. */
    fun clearAttachments() = attachments.clear()

    // ── sending and stopping ────────────────────────────────────────────────
    //
    // The domain lives in SendCoordinator: what may be sent, the fresh request id per
    // submission, the bounded re-read that waits for the log, and the stop that takes
    // the card down without waiting for the host.

    private val prompts = SendCoordinator(
        store = store,
        scope = viewModelScope,
        strings = strings,
        describe = { error -> messageOf(error, addressOf()) },
        link = { ownership.current?.let { socket -> SocketSendLink(socket) } },
        reload = { conversation.reload() },
        readOnce = { conversation.readOnce() },
        clearAttachments = { attachments.clear() },
        hideCard = { liveTurn.hide() },
    )

    private val composerInput = ComposerInputCoordinator(
        store = store,
        drafts = composerDrafts,
        send = { text, steer, onResult -> prompts.send(text, steer, onResult) },
    )

    private val dictation = ComposerDictation(
        context = getApplication(),
        onPhase = composerInput::setDictationPhase,
        onEdit = { edit -> applyComposerEdit(edit) },
        onNotice = composerInput::showNotice,
    )

    private val localEnhancementModel: ComposerLocalModel = MlKitComposerLocalModel()

    fun cancelTurn() = prompts.cancelTurn()

    /** Cancel one session's turn, from the screen or from the live update's stop button. */
    fun cancelSession(sessionId: String) = prompts.cancel(sessionId)

    // ── the running turn's activity ─────────────────────────────────────────
    //
    // The panel lives in ActivityCoordinator: it owns the poll and its lifetime, so
    // switching sessions stops it from one place instead of from three hundred
    // lines away.

    private val activityPanel = ActivityCoordinator(
        store = store,
        scope = viewModelScope,
        pollDispatcher = Dispatchers.Default,
        describe = { error -> messageOf(error, addressOf()) },
        link = { ownership.current?.let { socket -> SocketActivityLink(socket) } },
    )

    /**
     * Open or close the running turn's detail.
     *
     * The detail is a paid feature on iOS; this client accepts the same two keys:
     * a paying account, or any account on the LAN. On a relay socket with a free
     * account the control is not drawn and the host is never asked.
     */
    fun toggleActivity() = activityPanel.toggle()

    /** Fetch the page before the oldest activity line on screen. */
    fun loadOlderActivity() = activityPanel.loadOlder()

    // ── interactions ────────────────────────────────────────────────────────

    /**
     * Re-read the open conversation from the host, on demand.
     *
     * The screen already follows pushed events, but "I typed something on the computer
     * and the phone has not caught up" is a real state -- a dropped socket, a frozen
     * process, a host that restarted -- and the only cure the operator has is a button.
     * It refreshes the transcript, the figures and the pending cards together, because
     * those are the three things the screen draws.
     */
    fun refreshConversation() {
        if (_state.value.selectedSessionId == null) return
        // Claimed before the launch so two taps -- or a tap racing the automatic refresh
        // after a reconnect -- cannot start two round trips.
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                // A tail, not a page: the merge keeps the history, so a refresh only has
                // to fetch what happened since. 200 messages over a tunnel is the reason
                // refreshing felt slow.
                val bundle = loadBundle(REFRESH_PAGE, _state.value.newestSeq)
                if (!bundle) {
                    // An older host: three calls, as before.
                    reload(tail = REFRESH_PAGE, afterSeq = _state.value.newestSeq)
                    refreshInteractionsNow()
                }
                lastRefreshAt = System.currentTimeMillis()
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    /**
     * Bring the open conversation back after the socket was away.
     *
     * A delta refresh is right when the screen already held a transcript: the merge
     * keeps it and only the missing tail arrives. It is the wrong call when the last
     * read failed while the socket was half-alive -- the screen is showing an error,
     * not a transcript, and a delta has nothing to merge into. That case asks for a
     * full page again, which is what clears the error instead of leaving it up until
     * the next manual pull.
     */
    private fun refreshAfterReconnect() {
        val current = _state.value
        // The state channel restarts from an empty interval after a reconnect; the
        // journal replay is what puts the running turn back on screen.
        openLiveStream(current.selectedSessionId)
        if (current.selectedSessionId == null) {
            refreshConversation()
            return
        }
        val needsFullPage = current.conversation.isEmpty() ||
            current.conversationError != null ||
            current.statsError != null
        if (!needsFullPage) {
            refreshConversation()
            return
        }
        // A refresh from before the drop may still be holding the latch; it can never
        // finish on a socket that is gone, so clear it for this recovery read.
        if (current.refreshing) _state.update { it.copy(refreshing = false) }
        viewModelScope.launch {
            note("reconnected: full page for ${current.selectedSessionId}")
            reload(FULL_PAGE, afterSeq = null)
            if (_state.value.conversationError != null && ownership.current != null) {
                // A socket that just came back can lose the first race with the old
                // one's teardown; one quiet retry is enough to make recovery invisible.
                delay(900)
                note("reconnected: retrying the recovery read")
                reload(FULL_PAGE, afterSeq = null)
            }
            refreshInteractionsNow()
            lastRefreshAt = System.currentTimeMillis()
        }
    }
    fun refreshInteractions() = interactions.refresh()

    /**
     * Re-read the open conversation after something made it stale, without the pull
     * spinner.
     *
     * A turn that has ended leaves the last row saying it is still running, and the
     * status line under the title derives "running" from that row -- so without this
     * the screen sat on "深度求索中~" until the operator sent something else, which is
     * exactly what made the completion look like it never happened. The read is a
     * tail, not a page: the merge keeps the history and only what arrived is fetched.
     */
    private fun refreshConversationQuietly() {
        if (quietRefreshJob?.isActive == true) return
        quietRefreshJob = viewModelScope.launch {
            val sessionId = _state.value.selectedSessionId ?: return@launch
            runCatching {
                if (!loadBundle(REFRESH_PAGE, _state.value.newestSeq)) {
                    reload(tail = REFRESH_PAGE, afterSeq = _state.value.newestSeq)
                }
                refreshSessionsNow()
            }.onFailure { note("quiet refresh failed: ${it.message}") }
            if (_state.value.selectedSessionId == sessionId) lastRefreshAt = System.currentTimeMillis()
        }
    }

    /**
     * A settled turn makes the transcript stale even when the operator is looking at
     * it: there is nothing to announce, but the last row still reads "running".
     */
    private fun afterTurnSettled(sessionId: String) {
        val current = _state.value
        if (current.selectedSessionId == sessionId) {
            hostTools.refreshGoalPlan()
            hostTools.refreshWorkspaceGit()
            refreshConversationQuietly()
        } else {
            // Not on screen: the list is what shows it, and the badge is about to stop.
            viewModelScope.launch { runCatching { refreshSessionsNow() } }
        }
    }

    // ── interactions ────────────────────────────────────────────────────────
    //
    // The cards and their poll live in InteractionsCoordinator. What stays here is
    // the wiring: the live socket, and the notifier that decides whether a batch
    // nobody is looking at is worth a buzz.

    private val interactions = InteractionsCoordinator(
        store = store,
        scope = viewModelScope,
        describe = { error -> messageOf(error, addressOf()) },
        announcePending = notifier::announcePending,
        link = { ownership.current?.let { socket -> SocketInteractionsLink(socket) } },
    )

    /**
     * Read the pending interactions, and say whether the host answered at all.
     *
     * @returns whether the host answered, or `true` when there is no connection to
     *   judge (a reconnect already owns that case).
     */
    private suspend fun refreshInteractionsNow(): Boolean = interactions.refreshNow()

    fun answerApproval(requestId: String, outcome: ApprovalOutcome) =
        interactions.answerApproval(requestId, outcome)

    fun answerQuestions(callId: String, answers: List<QuestionAnswer>) =
        interactions.answerQuestions(callId, answers)

    // ── host tools ──────────────────────────────────────────────────────────
    //
    // Goal, plan, Git, skills and host-model rewrites share one coordinator. It
    // stamps every request with the host, session and connection generation so a
    // late answer cannot cross a session switch or a replaced socket.

    private val hostTools = HostToolsCoordinator(
        store = store,
        scope = viewModelScope,
        epoch = { ownership.currentEpoch },
        link = { ownership.current?.let { socket -> SocketHostToolsLink(socket) } },
        skillStore = skillCache,
    )

    /** Probe the actual AICore feature state without treating an unknown as support. */
    fun probeComposerEnhancement() {
        val scope = composerScope() ?: return
        if (_state.value.composer.scope != scope) return
        val revision = ++localEnhancementProbeRevision
        localEnhancementProbeJob?.cancel()
        _state.update {
            it.copy(
                composer = it.composer.copy(
                    localEnhancementAvailability = LocalEnhancementAvailability.CHECKING,
                ),
            )
        }
        localEnhancementProbeJob = viewModelScope.launch {
            val status = localEnhancementModel.status()
            if (revision == localEnhancementProbeRevision) {
                composerInput.localEnhancementStatus(scope, status)
            }
        }
    }

    /** Download the model only after the operator asks. */
    fun downloadComposerEnhancement() {
        val scope = composerScope() ?: return
        if (_state.value.composer.localEnhancementAvailability !=
            LocalEnhancementAvailability.DOWNLOADABLE
        ) {
            return
        }
        composerInput.localEnhancementStatus(scope, LocalEnhancementAvailability.DOWNLOADING)
        viewModelScope.launch {
            val completed = localEnhancementModel.download()
            val status = if (completed) localEnhancementModel.status()
            else LocalEnhancementAvailability.DOWNLOADABLE
            composerInput.localEnhancementStatus(scope, status)
        }
    }

    /** Run one rewrite through the source the operator chose. */
    fun enhancePrompt(
        draft: String,
        intent: HostPromptEnhanceIntent,
        source: ComposerEnhancementSource,
    ) {
        if (source == ComposerEnhancementSource.HOST) {
            hostTools.enhancePrompt(draft, intent)
            return
        }
        enhanceOnDevice(draft, intent)
    }

    private fun enhanceOnDevice(draft: String, intent: HostPromptEnhanceIntent) {
        val current = _state.value
        val scope = current.composer.scope ?: return
        if (draft.isBlank() ||
            current.composer.localEnhancementAvailability != LocalEnhancementAvailability.AVAILABLE
        ) {
            composerInput.showNotice(ComposerNotice.ENHANCEMENT_UNAVAILABLE)
            return
        }
        val revision = ++localEnhancementRevision
        localEnhancementJob?.cancel()
        _state.update {
            if (it.composer.scope != scope || it.composer.draft != draft) return@update it
            it.copy(
                composer = it.composer.copy(
                    enhancementPhase = ComposerEnhancementPhase.RUNNING,
                    enhancementSource = ComposerEnhancementSource.ON_DEVICE,
                    notice = null,
                ),
            )
        }
        localEnhancementJob = viewModelScope.launch {
            try {
                val answer = localEnhancementModel.rewrite(draft, intent)
                val validation = HostPromptEnhancement.validate(draft, answer)
                val stillCurrent = checkLocalEnhancement(scope, revision, draft)
                if (!stillCurrent) return@launch
                when (validation) {
                    HostPromptEnhancement.Validation.OK -> {
                        composerInput.apply(
                            ComposerEdit(0, draft.length, answer.trim()),
                            focus = true,
                        )
                    }

                    HostPromptEnhancement.Validation.UNCHANGED -> Unit
                    else -> composerInput.showNotice(ComposerNotice.ENHANCEMENT_FAILED_KEPT)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                if (checkLocalEnhancement(scope, revision, draft)) {
                    composerInput.showNotice(ComposerNotice.ENHANCEMENT_FAILED_KEPT)
                }
            } finally {
                _state.update {
                    if (it.composer.scope != scope ||
                        it.composer.enhancementSource != ComposerEnhancementSource.ON_DEVICE
                    ) {
                        return@update it
                    }
                    it.copy(
                        composer = it.composer.copy(
                            enhancementPhase = ComposerEnhancementPhase.IDLE,
                            enhancementSource = null,
                        ),
                    )
                }
            }
        }
    }

    private fun checkLocalEnhancement(
        scope: ComposerScope,
        revision: Long,
        draft: String,
    ): Boolean {
        val current = _state.value.composer
        return revision == localEnhancementRevision &&
            current.scope == scope &&
            current.draft == draft
    }

    private fun cancelLocalEnhancement() {
        ++localEnhancementRevision
        localEnhancementJob?.cancel()
        localEnhancementJob = null
        _state.update {
            if (it.composer.enhancementSource != ComposerEnhancementSource.ON_DEVICE) return@update it
            it.copy(
                composer = it.composer.copy(
                    enhancementPhase = ComposerEnhancementPhase.IDLE,
                    enhancementSource = null,
                ),
            )
        }
    }

    /**
     * Persist the field and cancel an answer computed for its previous text.
     *
     * Selection is explicit so dictation can replace the caret range and the field
     * can restore the cursor after a conversation switch.
     */
    fun onComposerDraftChanged(
        draft: String,
        selectionStart: Int = draft.length,
        selectionEnd: Int = selectionStart,
    ) {
        val previous = _state.value.composer.draft
        composerInput.setDraft(draft, selectionStart, selectionEnd)
        if (previous != draft) cancelLocalEnhancement()
        hostTools.onDraftChanged(draft)
    }

    /** Edit a message back into the field, place the caret at the end and focus it. */
    fun replaceComposerDraft(draft: String) {
        cancelLocalEnhancement()
        composerInput.replace(draft)
        hostTools.onDraftChanged(draft)
    }

    /** Apply one range edit from dictation or a validated local rewrite. */
    fun applyComposerEdit(edit: ComposerEdit, focus: Boolean = true): Boolean {
        cancelLocalEnhancement()
        val applied = composerInput.apply(edit, focus)
        if (applied) hostTools.onDraftChanged(_state.value.composer.draft)
        return applied
    }

    /** Stop either rewrite route without touching the field. */
    fun cancelComposerEnhancement() {
        cancelLocalEnhancement()
        hostTools.cancelEnhancement()
    }

    /** Clear a suggestion after the field has accepted it. */
    fun consumeHostPromptSuggestion() = hostTools.consumeSuggestion()

    // ── catalogs, model, permissions ────────────────────────────────────────
    //
    // The domain lives in SettingsCoordinator. What stays here is the wiring: the
    // live socket as a link, the connection epoch, and the diagnostics sentence a
    // failure shows.

    private val settings = SettingsCoordinator(
        store = store,
        scope = viewModelScope,
        note = ::note,
        describe = { error -> messageOf(error, addressOf()) },
        epoch = { ownership.currentEpoch },
        link = { ownership.current?.let { socket -> SocketSettingsLink(socket) } },
    )

    /**
     * Read the catalogs, once unless asked again.
     *
     * The host's list of models changes when it is reconfigured, and a phone that
     * cached the old one for the life of the process would offer a model that no
     * longer exists. `force` is what the reconnect path passes.
     */
    fun loadCatalogs(force: Boolean = false) = settings.loadCatalogs(force)

    /**
     * Fold a stats frame into what is on screen.
     *
     * The conversation's own loads carry a frame too; what a frame *means* belongs
     * to the settings the screen shows, so the merge lives with them.
     */
    private fun applyStats(fresh: SessionStatsFrame?) = settings.applyStats(fresh)

    /** Choose the model for the session on screen. */
    fun setModel(selection: ModelSelection) = settings.setModel(selection)

    fun setHomeModel(selection: ModelSelection) = settings.setHomeModel(selection)

    /** Apply the model chosen on the home screen to the session that just started. */
    private suspend fun applyNewSessionModel(socket: MizarConnection, sessionId: String) =
        settings.applyToNewSession(SocketSettingsLink(socket), sessionId)

    /** Change the session's permission preset. */
    fun setPermission(preset: String) = settings.setPermission(preset)

    // ── push ────────────────────────────────────────────────────────────────

    /** Tell the host this device's push token, and that it is on screen. */
    fun registerPush(candidate: MizarConnection? = ownership.current) {
        viewModelScope.launch {
            val socket = candidate ?: return@launch
            val context = getApplication<Application>()
            // The stored copy first (written by the token callback), and a fresh
            // request only when there is none: a build with no Firebase project
            // answers `null` and nothing else changes.
            val token = PushTokens.current(context) ?: PushTokens.refresh(context)
            if (token != null) {
                runCatching {
                    socket.call<JsonObject>(
                        "push.register",
                        buildJsonObject {
                            put("token", token)
                            // Android has no APNs environment, and the relay routes on
                            // this field: without it the token would be sent to Apple.
                            put("platform", "android")
                            put("locale", java.util.Locale.getDefault().toLanguageTag())
                            put("androidPushVersion", 1)
                        },
                    )
                }
            }
            runCatching {
                socket.call<AcceptanceResult>("push.presence", buildJsonObject { put("foreground", foreground) })
            }
        }
    }

    /**
     * Locate an app-rendered notification using its complete paired identity.
     *
     * The selected host is changed only after the local pairing record matches the
     * server/host/device triple. A notification naming an old or foreign pairing
     * cannot move the current screen to another computer.
     */
    fun openPushSession(
        identity: PushPairIdentity,
        sessionId: String?,
        onAccepted: suspend () -> Boolean = { true },
    ) {
        reconnect.cancel()
        viewModelScope.launch {
            val host = loadScopedHosts().singleOrNull { it.pushIdentity() == identity } ?: return@launch
            if (!onAccepted()) return@launch
            val alreadyLive = _state.value.host?.storageKey == host.storageKey &&
                ownership.current != null &&
                _state.value.welcome?.deviceId == identity.deviceId
            if (!alreadyLive) {
                _state.update {
                    it.copy(
                        host = host,
                        phase = Phase.CONNECTING,
                        selectedSessionId = null,
                        sessions = emptyList(),
                        groups = emptyList(),
                        titles = emptyMap(),
                        conversation = emptyList(),
                        turns = emptyList(),
                        stats = null,
                        problem = null,
                        pendingNameHostId = null,
                    )
                }
                connect(host)
            }
            val welcome = _state.value.welcome
            if (_state.value.host?.storageKey != host.storageKey || welcome?.deviceId != identity.deviceId) {
                return@launch
            }
            if (sessionId != null) selectSession(sessionId)
            interactions.refresh()
        }
    }

    // ── preferences ─────────────────────────────────────────────────────────
    //
    // One line each: the switch is stored and shown together, and both halves live
    // in PreferencesCoordinator. The view model stays the name the screens call.

    /** Remember the theme across launches. */
    fun setTheme(mode: ThemeMode) = preferences.setTheme(mode)

    /** Remember the quiet-hours switch; the announcer reads the store directly. */
    fun setQuietHours(on: Boolean) = preferences.setQuietHours(on)

    fun setNotifyCompleted(on: Boolean) = preferences.setNotifyCompleted(on)

    fun setNotifyInterrupted(on: Boolean) = preferences.setNotifyInterrupted(on)

    fun setNotifyQuestions(on: Boolean) = preferences.setNotifyQuestions(on)

    fun setNotifyApprovals(on: Boolean) = preferences.setNotifyApprovals(on)

    fun setHapticsEnabled(on: Boolean) = preferences.setHapticsEnabled(on)

    fun setSlowTypewriter(on: Boolean) = preferences.setSlowTypewriter(on)

    /** Whether a message typed mid-turn should steer instead of waiting for the end. */
    fun setSteerByDefault(on: Boolean) = preferences.setSteerByDefault(on)

    /**
     * Prefer the local network over the relay, like iOS 0.9.4's transfer setting.
     *
     * Off by default. Turning it on while on a relay socket starts a scan at once,
     * because the operator's intent is the current session, not the next one.
     */
    fun setLocalNetworkFirst(on: Boolean) {
        activity.setLocalNetworkFirst(on)
        _state.update { it.copy(localNetworkFirst = on) }
        if (!on) return
        val host = _state.value.host ?: return
        val socket = ownership.current ?: return
        val welcome = _state.value.welcome ?: return
        maybeSwitchToLan(host, socket, welcome)
    }

    /**
     * Ask the host where it is reachable, and move to a direct socket if one answers.
     *
     * The relay cannot tell a phone its LAN address, so `host.info` is asked over the
     * relay socket that is already up. Each candidate is confirmed with the same
     * unauthenticated `hello` the pairing screen uses: the id must equal the host the
     * phone is already talking to, or a stranger on the network would be adopted.
     */
    // ── relay tier ───────────────────────────────────────────────────────────

    /**
     * Ask the host to put its tunnel on the relay this account's tier pays for.
     *
     * The host has no account identity, so it cannot know whether the phone's plan
     * is paid; the phone asks (`relay.set`) and the host decides — it owns the
     * two-relay allowlist, remembers the choice, and redials its tunnel. The token
     * does not change, so the room does not change: moving relays is a redial, not
     * a re-pairing.
     *
     * Everything here is best effort. A host from before relay tiers answers
     * `NOT_IMPLEMENTED` and is left alone; anything else is a connection failure
     * the next request will surface, and must not take the screen down.
     */
    private suspend fun syncRelayTier(socket: MizarConnection) {
        if (isSelfHosted) return
        val info = runCatching { socket.call<HostInfo>("host.info") }.getOrNull() ?: return
        val relay = info.relay ?: return
        val desired = RelayTier.baseUrl(_state.value.account.isPaid)
        if (RelayTier.canonicalOrigin(relay.url) == desired) {
            // The host is already where it belongs. The phone's stored base URL can
            // still be stale — a fallback may have landed on the alternate relay —
            // so repair that from the host's own answer.
            note("relay: host already on $desired")
            relay.baseUrl?.let { rememberRelayBaseUrl(it) }
            return
        }
        val result = try {
            socket.call<RelaySetResult>("relay.set", payload("url" to jsonString(desired)))
        } catch (error: Throwable) {
            val known = (error as? me.shirazu.mizar.kit.MizarError)?.known
            if (known == me.shirazu.mizar.kit.MizarErrorCode.NOT_IMPLEMENTED) {
                note("relay: host does not implement relay.set")
            } else {
                note("relay: could not move the host to $desired — ${error.message}")
            }
            return
        }
        val baseUrl = result.baseUrl
            ?: _state.value.host?.baseUrl?.let { RelayTier.rebased(it, result.url) }
        note("relay: host moved to ${result.url}")
        baseUrl?.let { rememberRelayBaseUrl(it) }
        scheduleRelayReconnect(baseUrl)
    }

    /** Persist the relay base URL the host reported or promised. */
    private suspend fun rememberRelayBaseUrl(baseUrl: String) {
        val current = _state.value.host ?: return
        if (current.baseUrl == baseUrl) return
        val moved = current.copy(baseUrl = baseUrl)
        runCatching { credentials.save(moved) }
        _state.update { state ->
            state.copy(
                host = moved,
                hosts = state.hosts.map { if (it.hostId == moved.hostId) moved else it },
            )
        }
    }

    /**
     * Redial once the host has had time to move its tunnel.
     *
     * The answer travelled over the tunnel the host is about to replace, and the
     * host waits a beat before moving — dialling too early would reconnect to the
     * relay it is leaving. Only a relayed socket redials: on the LAN the tunnel's
     * relay is irrelevant to this phone.
     */
    private fun scheduleRelayReconnect(baseUrl: String?) {
        if (baseUrl.isNullOrBlank() || _state.value.isLocalNetwork) return
        relaySwitchJob?.cancel()
        relaySwitchJob = viewModelScope.launch {
            delay(RELAY_SWITCH_DELAY_MILLIS)
            // One dial at a time. The host cutting its tunnel usually starts the
            // patient reconnect loop, and two loops racing for the socket would
            // leave whichever finished last as the live one.
            reconnect.cancel()
            val host = _state.value.host ?: return@launch
            note("relay: redialling $baseUrl")
            connect(host, preferred = PairingRoute.Relay(baseUrl))
        }
    }

    /** A `relay.changed` event: another device moved the tunnel this phone stores. */
    private fun applyRelayChanged(data: kotlinx.serialization.json.JsonElement) {
        val changed = runCatching {
            me.shirazu.mizar.kit.WIRE_JSON.decodeFromJsonElement(HostRelay.serializer(), data)
        }.getOrNull() ?: return
        note("relay: another device moved the host to ${changed.url}")
        viewModelScope.launch {
            val baseUrl = changed.baseUrl
                ?: _state.value.host?.baseUrl?.let { RelayTier.rebased(it, changed.url) }
            baseUrl?.let { rememberRelayBaseUrl(it) }
            scheduleRelayReconnect(baseUrl)
        }
    }

    private fun maybeSwitchToLan(
        host: PairedHost,
        socket: MizarConnection,
        welcome: me.shirazu.mizar.kit.ServerFrame.Welcome,
    ) {
        if (!_state.value.localNetworkFirst || _state.value.isLocalNetwork) return
        if (lanSwitchJob?.isActive == true) return
        lanSwitchJob = viewModelScope.launch {
            _state.update { it.copy(lanScanning = true) }
            try {
                val info = runCatching {
                    socket.call<HostInfo>("host.info", timeoutMillis = LAN_PROBE_TIMEOUT_MILLIS)
                }.getOrNull() ?: return@launch
                val addresses = info.addresses ?: return@launch
                for (address in addresses.distinct()) {
                    if (address.isBlank()) continue
                    if (address.startsWith("127.") || address.startsWith("localhost") || address.startsWith("[::1]")) continue
                    if (address == host.authority) continue
                    val probed = probeHostId(address, LAN_PROBE_TIMEOUT_MILLIS)
                    if (probed != welcome.hostId) continue
                    val updated = host.copy(authority = address)
                    val candidateWelcome = runCatching {
                        val candidate = MizarConnection(
                            updated.configurationFor(MizarConnection.Endpoint.Direct(address), appVersion, deviceModel),
                        )
                        val hello = candidate.connect()
                        if (hello.hostId != welcome.hostId) {
                            runCatching { candidate.disconnect() }
                            null
                        } else {
                            candidate
                        }
                    }.getOrNull() ?: continue
                    // Replace the connection before closing the old socket: a failed
                    // state on a socket that is no longer `connection` must not start a
                    // reconnect loop for the relay we just left.
                    stopWatchers()
                    monitor.stopConnectionWatch()
                    ownership.adopt(candidateWelcome)
                    runCatching { socket.disconnect() }
                    credentials.save(updated)
                    _state.update { current ->
                        current.copy(
                            host = updated,
                            hosts = current.hosts.map { if (it.hostId == updated.hostId) updated else it },
                            welcome = candidateWelcome.welcome,
                            phase = Phase.READY,
                            isLocalNetwork = true,
                            problem = null,
                            connectedAtMillis = System.currentTimeMillis(),
                        )
                    }
                    publishLinkNotice(linkConnectedText(updated, _state.value.latencyMillis))
                    startWatchers(candidateWelcome)
                    watchConnection(candidateWelcome, updated)
                    refreshSessions()
                    if (!isSelfHosted) registerPush(candidateWelcome)
                    // The host forgets which client is on screen when a socket goes
                    // away; the new socket has to say it again.
                    setPresence(foreground)
                    note("switched to LAN at $address")
                    return@launch
                }
                note("LAN scan found no address for ${welcome.hostId}")
            } finally {
                _state.update { it.copy(lanScanning = false) }
            }
        }
    }

    fun setPresence(foreground: Boolean) {
        // Remembered, because a reconnect has to re-assert it: the host forgets which
        // client is on screen the moment the socket drops, and a phone that looks
        // backgrounded gets notifications instead of the inline cards.
        this.foreground = foreground
        // Coming back to the screen is the most common reason the transcript is stale:
        // the process may have been frozen, or the socket paused in the background. One
        // quiet refresh, throttled so a quick app switch does not cost a round trip.
        if (foreground && System.currentTimeMillis() - lastRefreshAt > STALE_MILLIS) {
            refreshConversation()
        }
        if (foreground) {
            val host = _state.value.host
            if (host != null) viewModelScope.launch { pullStash(host) }
            val socket = ownership.current
            val welcome = _state.value.welcome
            if (host != null && socket != null && welcome != null) maybeSwitchToLan(host, socket, welcome)
        }
        viewModelScope.launch {
            val socket = ownership.current ?: return@launch
            runCatching {
                socket.call<AcceptanceResult>("push.presence", buildJsonObject { put("foreground", foreground) })
            }
        }
    }

    // ── internals ───────────────────────────────────────────────────────────

    // ── the monitor ─────────────────────────────────────────────────────────
    //
    // The rules live in ConnectionMonitor: the poll is the heartbeat, two silent polls
    // mean the socket is dead, and only the socket on screen may start a reconnect.
    // What stays here is what each of those facts does to the rest of the app.

    private val monitor = ConnectionMonitor(
        store = store,
        scope = viewModelScope,
        note = ::note,
        dispatcher = Dispatchers.Default,
        pollInteractions = ::refreshInteractionsNow,
        recordLatency = ::recordLatency,
        pollSessions = { refreshSessionsNow() },
        onEvent = { frame ->
            if (frame.name in INTERACTION_EVENTS) refreshInteractionsNow()
            // The host knows when a turn ends; a connected client should be told, not
            // left to infer it from a list refresh.
            if (frame.name == "turn.settled") onTurnSettled(frame.data)
            // The catalog changed on the computer (a session was created, renamed,
            // archived or settled elsewhere). iOS merges bursts with a 200 ms debounce
            // and a 2 s silence window; doing the same here keeps a busy computer from
            // turning into one `session.list` per event.
            if (frame.name == "session.changed") scheduleCatalogRefresh()
            // Another device asked the host to move its tunnel; the base URL this phone
            // stores has to follow, or the next reconnect dials a relay the host left.
            if (frame.name == "relay.changed") applyRelayChanged(frame.data)
        },
        onSilent = { reason ->
            val host = _state.value.host
            // The host is no longer renewing the interval: keep the state on screen
            // (a failure already happened) but stop pretending it is current.
            stream.markDisconnected()
            publishLiveTurn()
            if (host != null) beginReconnect(host, reason) else ownership.current?.disconnect()
        },
        anythingRunning = {
            notifier.anyRunning() ||
                _state.value.host?.storageKey?.let { activity.hasRunningSessions(it) } == true
        },
        isForeground = { foreground },
    )

    private fun startWatchers(socket: MizarConnection) {
        monitor.start(SocketMonitor(socket), isLive = { ownership.owns(socket) })
    }

    private fun stopWatchers() {
        monitor.stop()
        // A different socket may speak a different host: forget what this one said about
        // session.sync, and the throttle that belonged to it.
        prefetchJob?.cancel()
        syncUnsupported = false
        prefetchedAtMillis = 0L
    }

    /**
     * One line on the device log, under a tag an operator can filter on.
     *
     * The notification path is invisible by construction -- it fires while the app is
     * off screen, so nothing on the display can say whether it ran -- and `logcat -s
     * mizar-notify` is the only way to tell "the host never sent it" from "the app
     * decided not to". Cheap enough to keep, and the alternative is guessing.
     */
    private fun note(message: String) {
        android.util.Log.i("mizar-notify", message)
        val line = "${SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())}  $message"
        recentNotes.addLast(line)
        while (recentNotes.size > 800) recentNotes.removeFirst()
    }

    /**
     * Write the diagnostics zip and hand it to the caller on the main thread.
     *
     * Built off the UI thread: it reads the whole session list and writes a zip, and
     * a settings button that freezes the screen for that looks broken.
     */
    fun exportLogs(onReady: (File?) -> Unit) {
        val snapshot = _state.value
        val notes = recentNotes.toList()
        val requests = traffic.jsonLines()
        viewModelScope.launch(Dispatchers.IO) {
            val file = runCatching { LogArchive.build(getApplication(), snapshot, notes, requests) }.getOrNull()
            withContext(Dispatchers.Main) { onReady(file) }
        }
    }


    /**
     * Archive a session on the computer, and take it off this phone's list.
     *
     * The host archives without stopping work, so a running session is refused; the
     * refusal is shown in the problem line rather than silently removed. On success
     * the row leaves immediately and the list is re-read, so the workspace counts,
     * the pending set and the stored index agree with the host.
     */
    fun archiveSession(sessionId: String) {
        viewModelScope.launch {
            val socket = ownership.current ?: return@launch
            runCatching {
                socket.call<ArchiveSessionResult>(
                    "session.archive",
                    payload("sessionId" to jsonString(sessionId)),
                )
            }.onSuccess {
                if (_state.value.selectedSessionId == sessionId) selectSession(null)
                _state.update { current ->
                    current.copy(
                        sessions = current.sessions.filterNot { it.sessionId == sessionId },
                        titles = current.titles - sessionId,
                        modelChoice = current.modelChoice - sessionId,
                    )
                }
                index.regroup()
                index.persist()
                refreshSessionsNow()
            }.onFailure { error ->
                _state.update { it.copy(problem = messageOf(error, addressOf())) }
            }
        }
    }

    /**
     * A turn ended, pushed by the host.
     *
     * This is the signal the polling version was approximating. The host knows exactly
     * when a turn ends, so a connected client is told instead of left to notice a
     * transition on a list refresh -- which is how a completion that happened during a
     * dropped socket was lost. The polling path stays as a fallback for a client that was
     * away when the event fired; both record when they post, so a turn is announced once.
     */
    private suspend fun onTurnSettled(data: kotlinx.serialization.json.JsonElement) {
        val sessionId = (data["sessionId"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
            ?: run { note("settled: no sessionId in the frame"); return }
        // The turn this card reports on is over: take it down before anything else,
        // so a slow refresh below cannot leave it up on the lock screen.
        liveTurn.forget(sessionId)
        // Before any decision about the notice: the transcript is stale the moment the
        // turn ends, in the foreground as much as in the background. A refresh that
        // only happened off screen is what left the row saying "running" while the
        // operator watched it finish.
        afterTurnSettled(sessionId)
        notifier.announceSettled(sessionId)
    }

    private fun addressOf(): String? = _state.value.host?.let { it.authority ?: it.baseUrl }

    private fun messageOf(error: Throwable, address: String?, throughRelay: Boolean = false): String {
        // A refused credential gets the phrasing that names the action (pair again),
        // not the host's terse "unknown or revoked token", which reads like a bug.
        if (error.isRepairNeeded()) {
            return diagnosisText(Diagnoses.of(error, address, throughRelay = throughRelay))
        }
        val mizar = error as? me.shirazu.mizar.kit.MizarError
        if (mizar != null) return mizar.message
        return diagnosisText(Diagnoses.of(error, address, throughRelay = throughRelay))
    }

    /** The address an endpoint dials, for a diagnosis that names it. */
    private fun addressOf(endpoint: MizarConnection.Endpoint): String = when (endpoint) {
        is MizarConnection.Endpoint.Direct -> endpoint.authority
        is MizarConnection.Endpoint.Relay -> endpoint.baseUrl
    }

    /**
     * The diagnosis in the operator's language.
     *
     * The kit phrases an English one for callers that have no resources. This app does,
     * and the single message shown when nothing works is the worst place in the app for
     * a second language -- it was the one screen still reading English on a Chinese
     * phone. Kept here rather than in `mizarkit` because the kit has no resources and
     * is shared with a platform that phrases its own.
     */
    private fun diagnosisText(diagnosis: Diagnosis): String {
        val context = getApplication<Application>()
        return when (diagnosis) {
            is Diagnosis.OutsideTailnet ->
                context.getString(R.string.diagnosis_outside_tailnet, diagnosis.authority)

            is Diagnosis.TailnetPeerSilent ->
                context.getString(R.string.diagnosis_tailnet_silent, diagnosis.authority)

            is Diagnosis.RelayRoomEmpty ->
                context.getString(R.string.diagnosis_relay_room_empty)

            is Diagnosis.Silent ->
                context.getString(R.string.diagnosis_silent, diagnosis.authority)

            Diagnosis.Offline -> context.getString(R.string.diagnosis_offline)

            is Diagnosis.RequiresRepairing ->
                if (diagnosis.authority.isEmpty()) {
                    context.getString(R.string.diagnosis_repair_no_address)
                } else {
                    context.getString(R.string.diagnosis_repair, diagnosis.authority)
                }

            is Diagnosis.UnknownHost ->
                context.getString(R.string.diagnosis_unknown_host, diagnosis.authority)

            is Diagnosis.Other -> diagnosis.detail
        }
    }

    /** The host answered and refused this phone: retrying cannot fix that. */
    private fun Throwable.isRepairNeeded(): Boolean =
        this is me.shirazu.mizar.kit.MizarError && requiresRepairing

    private fun payload(vararg members: Pair<String, kotlinx.serialization.json.JsonElement>): JsonObject =
        buildJsonObject { for ((key, value) in members) put(key, value) }

    /**
     * The address every page read starts with.
     *
     * A delegated child is not addressable as a session: the host answers
     * `session/agent-busy` before it touches the log, so the parent has to travel
     * with the request (plugin 0.8.9 rebuilds the subagent address from it). A fork
     * carries a parent and is not a child -- see [me.shirazu.mizar.kit.SessionLineage].
     */
    private fun pageAddress(sessionId: String): Array<Pair<String, kotlinx.serialization.json.JsonElement>> =
        buildList {
            add("sessionId" to jsonString(sessionId))
            me.shirazu.mizar.kit.SessionLineage.parentOf(_state.value.sessions, sessionId)
                ?.let { add("parentSessionId" to jsonString(it)) }
        }.toTypedArray()

    fun dismissProblem() {
        _state.update { it.copy(problem = null) }
    }

    // ── announcements and surveys ───────────────────────────────────────────
    //
    // Both are account features served by the relay, not by the computer: the
    // announcement socket is its own WebSocket and the survey list is HTTP. They are
    // built last in the class so every field they read already exists.

    private val announcementClient = AnnouncementClient(
        accountBaseUrl = BuildConfig.ACCOUNT_BASE_URL,
        pollFallback = accountClient::announcements,
    )

    private val announcements = AnnouncementCoordinator(
        seen = AnnouncementPreferenceStore(getApplication<Application>()),
        scope = viewModelScope,
        feed = AnnouncementFeed { token -> announcementClient.events(token) },
        poll = { token -> announcementClient.poll(token) },
    )

    /** The banner on screen and what waits behind it. */
    val announcementBanner: StateFlow<AnnouncementBannerState> = announcements.state

    private var foregroundForAnnouncements = false

    /**
     * MainActivity tells the announcements whether a person is looking.
     *
     * A socket held while the app is in the background is a socket the system will
     * kill anyway; stopping it here is what makes the reconnect-on-resume path the
     * one that catches a banner created while the phone was away.
     */
    fun announcementsForeground(active: Boolean) {
        foregroundForAnnouncements = active
        announcements.update(_state.value.account.session?.token, active)
    }

    fun dismissAnnouncement() = announcements.dismiss()

    /** A banner's button, routed to the screen it names. */
    fun handleAnnouncementAction(action: AnnouncementAction) {
        when (action) {
            is AnnouncementAction.Settings ->
                openSettingsTopic(runCatching { SettingsTopic.valueOf(action.shelf.name) }.getOrNull())
            AnnouncementAction.Account -> openAccountScreen()
            is AnnouncementAction.External -> openBrowser(action.url)
        }
    }

    // The settings window lives in the sidebar's own state; a banner needs a way to
    // ask it to open on one page. A one-shot flow keeps the side effect out of the
    // banner and leaves the sidebar the owner of what is on screen.
    private val _settingsTopic = MutableStateFlow<SettingsTopic?>(null)
    val settingsTopic: StateFlow<SettingsTopic?> = _settingsTopic.asStateFlow()

    fun openSettingsTopic(topic: SettingsTopic?) {
        _settingsTopic.value = topic
    }

    fun consumeSettingsTopic() {
        _settingsTopic.value = null
    }

    private val surveys = SurveyCoordinator(
        api = accountClient,
        scope = viewModelScope,
        text = strings,
        token = { _state.value.account.session?.token },
        // Paid days change the plan: the profile on screen is re-read, never patched.
        onPlanChanged = { refreshAccount() },
    )

    /** The surveys sheet's own state. */
    val surveyState: StateFlow<SurveysUiState> = surveys.state

    fun openSurveys() = surveys.open()
    fun closeSurveys() = surveys.close()

    /** The sheet body needs the coordinator itself (list, detail, submit). */
    internal val surveysCoordinator: SurveyCoordinator get() = surveys

    private companion object {
        /** The synthetic host id the on-device agent reports as. */
        const val LOCAL_HOST_ID = "local-agent"

        /** The five names that all mean "the pending set changed": refresh it. */
        val INTERACTION_EVENTS = setOf(
            "interactions.changed",
            "approval.request",
            "approval.resolved",
            "question.request",
            "question.resolved",
        )

        /** How long one LAN probe gets before the next address is tried. */
        const val LAN_PROBE_TIMEOUT_MILLIS = 4_000L

        /** Events in a burst become one catalog read after this much quiet. */
        const val CATALOG_MERGE_MILLIS = 250L

        /** ...and no more than one catalog read per this window, however long the burst. */
        const val CATALOG_SILENCE_MILLIS = 2_000L

        /**
         * How long the host gets to move its tunnel before this phone redials.
         *
         * The `relay.set` answer travels over the tunnel being replaced, and the
         * host waits 250 ms before cutting it; a little more than that, and the new
         * relay is already listening for this room.
         */
        const val RELAY_SWITCH_DELAY_MILLIS = 700L

        /** The transcript page an open session starts with. */
        const val FULL_PAGE = CONVERSATION_FULL_PAGE

        /**
         * What a refresh asks for.
         *
         * A refresh is a delta, not a reload: the merge keeps everything already held, so
         * asking for the last few dozen messages is enough -- and over a tunnel it is the
         * difference between a refresh that feels immediate and one that feels broken.
         */
        const val REFRESH_PAGE = CONVERSATION_REFRESH_PAGE

        /** How stale the screen may get before returning to it triggers a refresh. */
        const val STALE_MILLIS = 15_000L

        /** How many messages one prefetched page carries. */
        const val PREFETCH_MESSAGES = 24

        /** Byte ceiling for the whole prefetch batch; the host clamps it to 16 KiB..800 KiB. */
        const val PREFETCH_MAX_BYTES = 512 * 1024

        /** At most one prefetch batch per this interval, whichever refresh triggered it. */
        const val PREFETCH_INTERVAL_MILLIS = 60_000L

        /** How much the round trip has to move before the notice is worth rewriting. */
        const val LATENCY_NOTICE_STEP_MILLIS = 20L

    }
}
