package com.zeshan.securesnap

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home-screen widget: shows the watcher's status; tapping it turns the watcher on or off. */
class WatcherWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = push(context, manager, ids)

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, WatcherWidget::class.java))
            if (ids.isNotEmpty()) push(context, manager, ids)
        }

        private fun push(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val enabled = LogcatWatcher.isEnabled(context)
            val label = watcherLabel(context)
            val tap = PendingIntent.getActivity(
                context, 0,
                Intent(context, WatcherToggleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val views = RemoteViews(context.packageName, R.layout.widget_watcher).apply {
                setInt(R.id.widget_root, "setBackgroundResource", if (enabled) R.drawable.widget_bg_on else R.drawable.widget_bg)
                setTextViewText(R.id.widget_status, label)
                setContentDescription(R.id.widget_root, "Secure Snap watcher: $label. Tap to turn ${if (enabled) "off" else "on"}.")
                setOnClickPendingIntent(R.id.widget_root, tap)
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
