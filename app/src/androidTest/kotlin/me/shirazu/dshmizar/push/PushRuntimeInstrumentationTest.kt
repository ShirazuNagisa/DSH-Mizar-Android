package me.shirazu.dshmizar.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import me.shirazu.dshmizar.domain.InteractionsLink
import me.shirazu.mizar.kit.AcceptanceResult
import me.shirazu.mizar.kit.ApprovalOutcome
import me.shirazu.mizar.kit.InMemoryCredentialStore
import me.shirazu.mizar.kit.MizarConnection
import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.PendingApproval
import me.shirazu.mizar.kit.PendingInteractions
import me.shirazu.mizar.kit.ServerFrame
import me.shirazu.mizar.kit.ServerMode
import me.shirazu.mizar.kit.ServerSelection
import me.shirazu.mizar.kit.account.InMemoryAccountStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Executes the production Android push path without Firebase configuration.
 *
 * The test calls the same decoder, router, notification renderers, and approval
 * executor used by FCM. It declares no broadcast receiver and exposes no debug-only
 * intent component.
 */
@RunWith(AndroidJUnit4::class)
class PushRuntimeInstrumentationTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val pairing = PairedHost(
        hostId = "push-test-host",
        hostName = "Push Test AVD",
        authority = "push-test.local:19390",
        deviceId = "push-test-device",
        deviceToken = "test-only-pairing-token",
        serverScope = "selfhost:https://push-test.local:19390",
    )
    private val identity = pairing.pushIdentity()
    private val now = 1_800_000_000_000L

    @Before
    fun grantNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
    }

    @After
    fun clearNotifications() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
    }

    @Test
    fun alertRouterPostsAppRenderedActionsAndDeduplicatesTheEvent() = runBlocking {
        val router = router()
        val data = approvalData(eventId = "alert-event")

        assertEquals(PushRoutingResult.ShowAlert(posted = true), router.receive(data))
        val posted = awaitNotification(AndroidPushNotifications.alertTag(identity, "alert-event"))
        assertNotNull(posted)
        assertEquals(2, posted!!.notification.actions.size)
        assertEquals(context.packageName, posted.notification.contentIntent.creatorPackage)
        assertEquals(PushRoutingResult.Duplicate, router.receive(data))
    }

    @Test
    fun activityProjectionIsStatusOnlyAndIdleUsesANewerAuthoritativeTimestamp() = runBlocking {
        val router = router()

        assertEquals(
            PushRoutingResult.Projection(changed = true),
            router.receive(activityData(eventId = "active-high-revision", revision = 20, sentAt = now)),
        )
        val active = awaitNotification(identity.activityTag)
        assertNotNull(active)
        assertTrue(active!!.isOngoing)
        assertEquals(Notification.CATEGORY_PROGRESS, active.notification.category)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            assertTrue(active.notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        }

        assertEquals(
            PushRoutingResult.Projection(changed = true),
            router.receive(
                activityData(
                    eventId = "idle-after-host-restart",
                    revision = 0,
                    sentAt = now + 1,
                    state = "idle",
                ),
            ),
        )
        assertNull(awaitNotification(identity.activityTag, present = false))
    }

    @Test
    fun twoRoutersDedupeAcrossFreshInstancesAndStoreRestart() = runBlocking {
        val stateFile = File(context.cacheDir, "push-instrumentation-${UUID.randomUUID()}.json")
        val first = router(PushStateStore(stateFile))
        val second = router(PushStateStore(stateFile))
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val accepted = AtomicInteger(0)

        listOf(first, second).forEach { router ->
            pool.submit {
                ready.countDown()
                start.await()
                val result = runBlocking {
                    router.receive(approvalData(eventId = "race-event"))
                }
                if (result is PushRoutingResult.ShowAlert) accepted.incrementAndGet()
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))

        assertEquals(1, accepted.get())
        assertTrue(File(stateFile.parentFile, "${stateFile.name}.lock").isFile)
    }

    @Test
    fun approvalExecutorUsesPendingVerificationBeforeClaimingSubmission() = runBlocking {
        val state = PushStateStore(File(context.cacheDir, "approval-${UUID.randomUUID()}.json"))
        val link = object : InteractionsLink {
            override suspend fun pending() = PendingInteractions(
                approvals = listOf(
                    PendingApproval(
                        requestId = "request-1",
                        sessionId = "session-1",
                        toolName = "shell",
                    ),
                ),
            )

            override suspend fun answerApproval(payload: JsonObject) = AcceptanceResult(accepted = false)
            override suspend fun answerQuestions(payload: JsonObject) = AcceptanceResult()
        }
        val executor = PushApprovalExecutor(
            credentials = InMemoryCredentialStore(listOf(pairing)),
            accounts = InMemoryAccountStore(),
            stateStore = state,
            connector = object : PushApprovalConnector {
                override suspend fun connect(
                    host: PairedHost,
                    endpoint: MizarConnection.Endpoint,
                    headers: Map<String, String>,
                ): PushApprovalConnection = object : PushApprovalConnection {
                    override val welcome = ServerFrame.Welcome(
                        hostId = pairing.hostId,
                        hostName = pairing.hostName,
                        protocolVersion = 1,
                        home = "/workspace",
                        deviceId = pairing.deviceId,
                    )
                    override val interactions: InteractionsLink = link
                    override suspend fun close() = Unit
                }
            },
            selection = { selfHostedSelection },
        )

        assertEquals(PushApprovalResult.NotPending, executor.execute(approvalTarget()))
        assertTrue("an explicit non-acceptance releases the submission claim", state.claimAction(identity, "alert-event"))
    }

    @Test
    fun unknownSchemaAndForeignIdentityStayIgnoredWithoutRendering() = runBlocking {
        val router = router()

        assertEquals(
            PushRoutingResult.Ignored,
            router.receive(activityData().plus("schema" to "android-push-v2")),
        )
        assertEquals(
            PushRoutingResult.Unmatched,
            router.receive(activityData().plus("deviceId" to "not-this-phone")),
        )
        assertNull(awaitNotification(identity.activityTag))
    }

    private fun router(
        state: PushStateStore = PushStateStore(
            File(context.cacheDir, "push-${UUID.randomUUID()}.json"),
        ),
    ) = AndroidPushRouter(
        context = context,
        credentials = InMemoryCredentialStore(listOf(pairing)),
        stateStore = state,
        now = { now },
        selection = { selfHostedSelection },
    )

    private val selfHostedSelection = ServerSelection(
        mode = ServerMode.SELF_HOSTED,
        origin = "https://push-test.local:19390",
    )

    private fun approvalTarget() = PushApprovalTarget(
        identity = identity,
        eventId = "alert-event",
        sessionId = "session-1",
        requestId = "request-1",
        outcome = ApprovalOutcome.ALLOWED_ONCE,
    )

    private fun approvalData(eventId: String) = activityBase(
        type = "alert",
        eventId = eventId,
        sentAt = now,
    ) + mapOf(
        "kind" to "approval",
        "title" to "Approval needed",
        "body" to "Run the command?",
        "sessionId" to "session-1",
        "requestId" to "request-1",
    )

    private fun activityData(
        eventId: String = "activity-event",
        revision: Long = 1,
        sentAt: Long = now,
        state: String = "active",
    ) = activityBase(
        type = "activity",
        eventId = eventId,
        sentAt = sentAt,
    ) + mapOf(
        "revision" to revision.toString(),
        "state" to state,
        "title" to "Running tests",
        "startedAt" to (now - 1_000).toString(),
        "sessionId" to "session-1",
    )

    private fun activityBase(
        type: String,
        eventId: String,
        sentAt: Long,
    ) = mapOf(
        "schema" to ANDROID_PUSH_SCHEMA,
        "type" to type,
        "hostId" to identity.hostId,
        "deviceId" to identity.deviceId,
        "eventId" to eventId,
        "sentAt" to sentAt.toString(),
    )

    private fun awaitNotification(
        tag: String,
        present: Boolean = true,
    ): android.service.notification.StatusBarNotification? {
        val manager = context.getSystemService(NotificationManager::class.java)
        val deadline = SystemClock.elapsedRealtime() + 3_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val observed = manager.activeNotifications.firstOrNull { it.tag == tag }
            if (present && observed != null) return observed
            if (!present && observed == null) return null
            Thread.sleep(50)
        }
        return manager.activeNotifications.firstOrNull { it.tag == tag }
    }
}
