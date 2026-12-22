package ru.bookvoice.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class BookWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val prefs = context.getSharedPreferences(PlaybackService.PREFS, Context.MODE_PRIVATE)
        val playing = prefs.getBoolean(PlaybackService.KEY_PLAYING, false)
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.book_widget)
            views.setTextViewText(R.id.widget_button, if (playing) "Ⅱ" else "▶")
            val action = Intent(context, PlaybackService::class.java).setAction(PlaybackService.ACTION_TOGGLE)
            val pending = PendingIntent.getService(context, id, action,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_button, pending)
            manager.updateAppWidget(id, views)
        }
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, BookWidget::class.java))
            BookWidget().onUpdate(context, manager, ids)
        }
    }
}