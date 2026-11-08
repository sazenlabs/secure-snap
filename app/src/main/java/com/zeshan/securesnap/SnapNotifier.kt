package com.zeshan.securesnap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * Shows the "screenshot taken" pop-up. The notification never carries the image itself: a
 * notification listener could read it, and the lock screen would render it before unlock.
 * Failures are posted as expandable notifications instead of a long toast.
 */
object SnapNotifier {
    private const val CHANNEL_ID = "snap_result"
    private const val FAILURE_CHANNEL_ID = "snap_failure"
    private const val NOTIFICATION_ID = 4
    const val ACTION_DELETE = "com.zeshan.securesnap.DELETE_SNAP"

    fun show(context: Context, result: SnapClient.SnapResult) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val uri = result.uri
        if (uri == null) {
            if (nm.areNotificationsEnabled()) {
                showFailure(context, nm, result.message)
            } else {
                Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            }
            return
        }
        if (!nm.areNotificationsEnabled()) {
            Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            return
        }

        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_result), NotificationManager.IMPORTANCE_DEFAULT),
        )

        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "image/png")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .apply { clipData = ClipData.newRawUri(null, uri) }
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val share = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val delete = Intent(context, DeleteReceiver::class.java).setAction(ACTION_DELETE).setData(uri)

        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_snap)
            .setContentTitle(context.getString(R.string.notification_taken_title))
            .setContentText(context.getString(R.string.notification_taken_text, CaptureStore.locationLabel(context)))
            .setStyle(Notification.BigTextStyle().bigText(result.message))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setContentIntent(PendingIntent.getActivity(context, 0, view, flags))
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.action_share), PendingIntent.getActivity(context, 1, share, flags)).build())
            .addAction(Notification.Action.Builder(null, context.getString(R.string.action_delete), PendingIntent.getBroadcast(context, 2, delete, flags)).build())
        nm.notify(NOTIFICATION_ID, builder.build())
    }

    private fun showFailure(context: Context, nm: NotificationManager, message: String) {
        nm.createNotificationChannel(
            NotificationChannel(FAILURE_CHANNEL_ID, context.getString(R.string.channel_failure), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(context, FAILURE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_snap)
            .setContentTitle(context.getString(R.string.notification_failed_title))
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
    }

    class DeleteReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val uri: Uri = intent.data ?: return
            val message = if (CaptureStore.delete(context, uri)) {
                context.getString(R.string.screenshot_deleted)
            } else {
                context.getString(R.string.screenshot_delete_failed)
            }
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
