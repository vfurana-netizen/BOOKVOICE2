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
        val stopped = prefs.getBoolean(PlaybackService.KEY_STOPPED, false)
        val bookId = prefs.getString(PlaybackService.KEY_BOOK_ID, "").orEmpty()
        val book = BookLibrary.all(context).firstOrNull { it.id == bookId }

        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.book_widget)
            val coverBitmap = book?.coverFile?.let { fileName ->
                val file = java.io.File(context.filesDir, fileName)
                if (file.exists()) runCatching {
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                }.getOrNull() else null
            }
            if (coverBitmap != null) {
                views.setImageViewBitmap(R.id.widget_cover_image, coverBitmap)
                views.setViewVisibility(R.id.widget_cover_image, android.view.View.VISIBLE)
                views.setViewVisibility(R.id.widget_cover_fallback, android.view.View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_cover_image, android.view.View.GONE)
                views.setViewVisibility(R.id.widget_cover_fallback, android.view.View.VISIBLE)
            }

            val symbol = when {
                playing -> "Ⅱ"
                stopped -> "■"
                else -> "▶"
            }
            views.setTextViewText(R.id.widget_state_icon, symbol)
            val action = Intent(context, PlaybackService::class.java).setAction(
                if (playing) PlaybackService.ACTION_PAUSE else PlaybackService.ACTION_PLAY
            )
            val pending = PendingIntent.getService(
                context, id, action,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_play_surface, pending)
            views.setOnClickPendingIntent(R.id.widget_open, PendingIntent.getActivity(
                context, id + 10000, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ))
            manager.updateAppWidget(id, views)
        }
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, BookWidget::class.java))
            if (ids.isNotEmpty()) BookWidget().onUpdate(context, manager, ids)
        }
    }
}
