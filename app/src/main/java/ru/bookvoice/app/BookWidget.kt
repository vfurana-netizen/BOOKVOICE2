package ru.bookvoice.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlin.math.roundToInt

class BookWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val prefs = context.getSharedPreferences(PlaybackService.PREFS, Context.MODE_PRIVATE)
        val playing = prefs.getBoolean(PlaybackService.KEY_PLAYING, false)
        val bookId = prefs.getString(PlaybackService.KEY_BOOK_ID, "").orEmpty()
        val book = BookLibrary.all(context).firstOrNull { it.id == bookId }
        val title = book?.title ?: prefs.getString("current_book_title", null) ?: "Выберите книгу"

        val progress = if (book != null) {
            val totalChars = runCatching { BookLibrary.loadText(context, book).length }.getOrDefault(0)
            val currentChars = prefs.getInt("position_chars_$bookId", 0)
            if (totalChars > 0) (currentChars.toFloat() / totalChars * 100f).roundToInt().coerceIn(0, 100) else 0
        } else 0

        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.book_widget)
            val coverBitmap = book?.coverFile?.let { fileName ->
                val file = java.io.File(context.filesDir, fileName)
                if (file.exists()) runCatching { android.graphics.BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() else null
            }
            if (coverBitmap != null) {
                views.setImageViewBitmap(R.id.widget_cover_image, coverBitmap)
                views.setViewVisibility(R.id.widget_cover_image, android.view.View.VISIBLE)
                views.setViewVisibility(R.id.widget_cover_fallback, android.view.View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_cover_image, android.view.View.GONE)
                views.setViewVisibility(R.id.widget_cover_fallback, android.view.View.VISIBLE)
            }

            views.setTextViewText(R.id.widget_title, title)
            views.setTextViewText(
                R.id.widget_state,
                when {
                    playing -> "ЧИТАЕТ · $progress%"
                    book == null -> "ГОТОВ К ЧТЕНИЮ"
                    else -> "ПАУЗА · $progress%"
                }
            )
            views.setTextViewText(R.id.widget_button, if (playing) "Ⅱ" else "▶")
            views.setViewVisibility(R.id.widget_activity, if (playing) android.view.View.VISIBLE else android.view.View.INVISIBLE)
            views.setViewVisibility(R.id.widget_wave, if (playing) android.view.View.VISIBLE else android.view.View.INVISIBLE)
            views.setProgressBar(R.id.widget_progress, 100, progress, false)

            val action = Intent(context, PlaybackService::class.java).setAction(PlaybackService.ACTION_TOGGLE)
            val pending = PendingIntent.getService(
                context, id, action,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_button, pending)
            views.setOnClickPendingIntent(R.id.widget_play_surface, pending)
            val open = PendingIntent.getActivity(
                context, id + 10000, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_open, open)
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
