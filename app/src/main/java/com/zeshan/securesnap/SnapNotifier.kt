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
import android.util.Size
import android.widget.Toast

/** Shows the "screenshot taken" pop-up (heads-up notification with a thumbnail) or an error toast. */
object SnapNotifier {
    private const val CHANNEL_ID = "snap_result"
    private const val NOTIFICATION_ID = 4
    const val ACTION_DELETE = "com.zeshan.securesnap.DELETE_SNAP"

    fun show(context: Context, result: SnapClient.SnapResult) {
        val uri = result.uri
        if (uri == null) {
            Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            return
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Screenshot taken", NotificationManager.IMPORTANCE_HIGH),
        )

        val thumbnail = runCatching { context.contentResolver.loadThumbnail(uri, Size(900, 1800), null) }.getOrNull()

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
            .setContentTitle("Screenshot taken")
            .setContentText("Saved to Pictures/Screenshots. Tap to view.")
            .setContentIntent(PendingIntent.getActivity(context, 0, view, flags))
            .setAutoCancel(true)
            .setTimeoutAfter(10_000)
            .addAction(Notification.Action.Builder(null, "Share", PendingIntent.getActivity(context, 1, share, flags)).build())
            .addAction(Notification.Action.Builder(null, "Delete", PendingIntent.getBroadcast(context, 2, delete, flags)).build())
        if (thumbnail != null) {
            builder.setLargeIcon(thumbnail)
            builder.setStyle(Notification.BigPictureStyle().bigPicture(thumbnail).bigLargeIcon(null as android.graphics.Bitmap?))
        }
        nm.notify(NOTIFICATION_ID, builder.build())
    }

    class DeleteReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val uri: Uri = intent.data ?: return
            val message = if (runCatching { context.contentResolver.delete(uri, null, null) }.getOrDefault(0) > 0) {
                "Screenshot deleted"
            } else {
                "Could not delete the screenshot"
            }
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
