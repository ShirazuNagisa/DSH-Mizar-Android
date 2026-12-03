package me.shirazu.dshmizar.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import me.shirazu.dshmizar.MainActivity
import me.shirazu.dshmizar.R

object PushNotificationExtras {
    const val SCHEMA = "me.shirazu.dshmizar.push.schema"
    const val SERVER = "me.shirazu.dshmizar.push.server"
    const val HOST_ID = "me.shirazu.dshmizar.push.hostId"
    const val DEVICE_ID = "me.shirazu.dshmizar.push.deviceId"
    const val EVENT_ID = "me.shirazu.dshmizar.push.eventId"
    const val SESSION_ID = "me.shirazu.dshmizar.push.sessionId"
    const val REQUEST_ID = "me.shirazu.dshmizar.push.requestId"
    const val APPROVAL_OUTCOME = "me.shirazu.dshmizar.push.approvalOutcome"
    const val REVIEW_ONLY = "me.shirazu.dshmizar.push.reviewOnly"
}

data class PushNavigationTarget(
    val identity: PushPairIdentity,
    val eventId: String,
    val sessionId: String?,
    val requestId: String?,
)

/**
 * App-rendered alert notifications.
 *
 * Notification ids are tags, so two computers cannot overwrite one another and an
 * event id is never used as a collapse id.
 */
object AndroidPushNotifications {
    private const val NOTIFICATION_ID = 1_100

    fun show(context: Context, identity: PushPairIdentity, event: AndroidPushEvent.AlertEvent): Boolean {
        if (!notificationsAllowed(context)) return false
        Notifications.ensureChannel(context)

        val target = PushNavigationTarget(
            identity = identity,
            eventId = event.eventId,
            sessionId = event.sessionId,
            requestId = event.requestId,
        )
        val content = Intent(context, MainActivity::class.java)
            .putPushTarget(target)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val contentIntent = PendingIntent.getActivity(
            context,
            requestCode(identity, event.eventId, "open"),
            content,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, MIZAR_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(event.title)
            .setContentText(event.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(event.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(
                if (event.kind == AndroidPushEvent.Alert.Kind.APPROVAL) {
                    Notification.CATEGORY_CALL
                } else {
                    Notification.CATEGORY_MESSAGE
                },
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)

        if (event.kind == AndroidPushEvent.Alert.Kind.APPROVAL && event.requestId != null) {
            builder.addAction(
                approvalAction(context, target, "rejected", R.string.reject),
            )
            builder.addAction(
                approvalAction(context, target, "allowed-once", R.string.allow_once),
            )
        }

        return notify(
            context = context,
            tag = alertTag(identity, event.eventId),
            id = NOTIFICATION_ID,
            notification = builder.build(),
        )
    }

    internal fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    internal fun notify(
        context: Context,
        tag: String,
        id: Int,
        notification: Notification,
    ): Boolean = try {
        NotificationManagerCompat.from(context).notify(tag, id, notification)
        true
    } catch (_: SecurityException) {
        false
    }

    internal fun alertTag(identity: PushPairIdentity, eventId: String): String =
        "mizar-push-alert:${identity.key}\u0000$eventId"

    /** Cancel only v1 notifications belonging to one host/device/server identity. */
    fun cancelScope(context: Context, identity: PushPairIdentity) {
        val prefix = "mizar-push-alert:${identity.key}\u0000"
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.activeNotifications
            ?.filter { status ->
                status.tag?.startsWith(prefix) == true ||
                    status.tag == identity.activityTag
            }
            ?.forEach { status -> manager.cancel(status.tag, status.id) }
        PushActivityNotification.cancel(context, identity)
    }

    private fun approvalAction(
        context: Context,
        target: PushNavigationTarget,
        outcome: String,
        label: Int,
    ): NotificationCompat.Action {
        val intent = Intent(context, MainActivity::class.java)
            .putPushTarget(target)
            .putExtra(PushNotificationExtras.APPROVAL_OUTCOME, outcome)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context,
            requestCode(target.identity, target.eventId, outcome),
            intent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
        )
        val icon = IconCompat.createWithResource(context, R.drawable.ic_mizar_notification)
        return NotificationCompat.Action.Builder(icon, context.getString(label), pending).build()
    }

    private fun requestCode(identity: PushPairIdentity, eventId: String, action: String): Int =
        "${identity.key}\u0000$eventId\u0000$action".hashCode() and Int.MAX_VALUE
}

/**
 * A status projection is separate from alert preference switches. API 36 gets the
 * platform progress style; older releases and devices that cannot promote it still
 * receive an ordinary ongoing status notification.
 */
object PushActivityNotification {
    private const val NOTIFICATION_ID = 2

    fun render(context: Context, identity: PushPairIdentity, projection: StoredActivity) {
        if (!projection.isActive) {
            cancel(context, identity)
            return
        }
        if (!AndroidPushNotifications.notificationsAllowed(context)) return
        LiveTurn.ensureChannel(context)

        val title = projection.title ?: context.getString(R.string.push_activity_title)
        val startedAt = projection.startedAtMillis ?: projection.sentAtMillis
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            liveUpdate(context, identity, projection, title, startedAt)
        } else {
            ordinary(context, identity, projection, title, startedAt)
        }
        AndroidPushNotifications.notify(
            context = context,
            tag = identity.activityTag,
            id = NOTIFICATION_ID,
            notification = notification,
        )
    }

    fun cancel(context: Context, identity: PushPairIdentity) {
        context.getSystemService(NotificationManager::class.java)
            ?.cancel(identity.activityTag, NOTIFICATION_ID)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun liveUpdate(
        context: Context,
        identity: PushPairIdentity,
        projection: StoredActivity,
        title: String,
        startedAt: Long,
    ): Notification {
        val style = Notification.ProgressStyle()
            .setProgressIndeterminate(true)
            .setProgressTrackerIcon(Icon.createWithResource(context, R.drawable.ic_mizar_notification))
        return Notification.Builder(context, LiveTurn.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mizar_notification)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.push_activity_active))
            .setContentIntent(contentIntent(context, identity, projection))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setWhen(startedAt)
            .setUsesChronometer(true)
            .setShortCriticalText(context.getString(R.string.push_activity_chip))
            .setStyle(style)
            .build()
    }

    private fun ordinary(
        context: Context,
        identity: PushPairIdentity,
        projection: StoredActivity,
        title: String,
        startedAt: Long,
    ): Notification =
        NotificationCompat.Builder(context, LiveTurn.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mizar_notification)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.push_activity_active))
            .setContentIntent(contentIntent(context, identity, projection))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setWhen(startedAt)
            .setUsesChronometer(true)
            .build()

    private fun contentIntent(
        context: Context,
        identity: PushPairIdentity,
        projection: StoredActivity,
    ): PendingIntent {
        val target = PushNavigationTarget(
            identity = identity,
            eventId = projection.eventId,
            sessionId = projection.sessionId,
            requestId = null,
        )
        val intent = Intent(context, MainActivity::class.java)
            .putPushTarget(target)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            "${identity.key}\u0000${projection.eventId}\u0000live".hashCode() and Int.MAX_VALUE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

private fun Intent.putPushTarget(target: PushNavigationTarget): Intent = apply {
    putExtra(PushNotificationExtras.SCHEMA, ANDROID_PUSH_SCHEMA)
    putExtra(PushNotificationExtras.SERVER, target.identity.server)
    putExtra(PushNotificationExtras.HOST_ID, target.identity.hostId)
    putExtra(PushNotificationExtras.DEVICE_ID, target.identity.deviceId)
    putExtra(PushNotificationExtras.EVENT_ID, target.eventId)
    target.sessionId?.let { putExtra(PushNotificationExtras.SESSION_ID, it) }
    target.requestId?.let { putExtra(PushNotificationExtras.REQUEST_ID, it) }
}
