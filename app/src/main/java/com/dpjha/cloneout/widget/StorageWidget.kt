package com.dpjha.cloneout.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.dpjha.cloneout.MainActivity
import com.dpjha.cloneout.R
import com.dpjha.cloneout.data.StorageInfo
import com.dpjha.cloneout.formatSize

/** Home-screen widget: free space at a glance; a tap opens the app. */
class StorageWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
    }

    companion object {
        /** Redraws every placed widget (cheap: one system call). Safe to call when none is placed. */
        fun updateAll(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(context, StorageWidget::class.java))
                if (ids.isNotEmpty()) render(context, manager, ids)
            } catch (e: Exception) {
                // No widget host on this device.
            }
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val info = StorageInfo.read()
            val open = PendingIntent.getActivity(
                context, 2,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val views = RemoteViews(context.packageName, R.layout.widget_storage).apply {
                if (info != null) {
                    setTextViewText(R.id.widget_free, "${formatSize(info.free)} free")
                    setTextViewText(
                        R.id.widget_detail,
                        if (info.isLow) "Almost full · tap to clean up"
                        else "${formatSize(info.used)} of ${formatSize(info.total)} used"
                    )
                    setProgressBar(R.id.widget_bar, 1000, (info.usedFraction * 1000).toInt(), false)
                } else {
                    setTextViewText(R.id.widget_free, "Cloneout")
                    setTextViewText(R.id.widget_detail, "Tap to clean up")
                }
                setOnClickPendingIntent(R.id.widget_root, open)
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
