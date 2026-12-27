package ru.bookvoice.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.io.File

class BookWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val prefs = context.getSharedPreferences(PlaybackService.PREFS, Context.MODE_PRIVATE)
        val playing = prefs.getBoolean(PlaybackService.KEY_PLAYING, false)
        val stopped = prefs.getBoolean(PlaybackService.KEY_STOPPED, false)
        val bookId = prefs.getString(PlaybackService.KEY_BOOK_ID, "").orEmpty()
        val book = BookLibrary.all(context).firstOrNull { it.id == bookId }
        val savedChars = if (bookId.isNotBlank()) prefs.getInt("position_chars_$bookId", 0) else 0
        val totalChars = book?.let { candidate ->
            File(context.filesDir, candidate.textFile).takeIf { it.isFile }?.let(::countChars)
        } ?: 0L
        val progress = if (totalChars > 0L) {
            ((savedChars.coerceAtLeast(0).toLong().coerceAtMost(totalChars) * 100L) / totalChars).toInt()
        } else 0

        ids.forEach { id ->
            val options = manager.getAppWidgetOptions(id)
            val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            val compact = minWidth < 180 && minHeight < 100
            val layout = if (compact) R.layout.book_widget_compact else R.layout.book_widget
            val views = RemoteViews(context.packageName, layout)
            val coverBitmap = book?.coverFile?.let { fileName ->
                val file = File(context.filesDir, fileName)
                if (file.exists()) runCatching {
                    decodeWidgetCover(file)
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

            if (!compact) {
                views.setTextViewText(R.id.widget_book_title, book?.title ?: "BOOKVOICE")
                views.setTextViewText(R.id.widget_book_author, book?.author ?: "Выберите книгу")
                views.setTextViewText(R.id.widget_play_status, when {
                    playing -> "СЕЙЧАС ЧИТАЕТ"
                    stopped -> "ВОСПРОИЗВЕДЕНИЕ ОСТАНОВЛЕНО"
                    book != null -> "ГОТОВО К ЧТЕНИЮ"
                    else -> "ВАША БИБЛИОТЕКА"
                })
                views.setProgressBar(R.id.widget_progress, 100, progress, false)
                views.setTextViewText(R.id.widget_progress_text, if (totalChars > 0) "$progress%" else "—")
            }
            views.setTextViewText(R.id.widget_state_icon, when { stopped -> "■"; playing -> "Ⅱ"; else -> "▶" })
            views.setViewVisibility(R.id.widget_playing_spinner, if (playing) android.view.View.VISIBLE else android.view.View.GONE)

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

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        onUpdate(context, manager, intArrayOf(appWidgetId))
    }

    companion object {
        private fun decodeWidgetCover(file: File): android.graphics.Bitmap? {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
                sample *= 2
            }
            val options = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            }
            return android.graphics.BitmapFactory.decodeFile(file.absolutePath, options)
        }

        private fun countChars(file: File): Long {
            return file.reader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8192)
                var total = 0L
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    total += count
                }
                total
            }
        }

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, BookWidget::class.java))
            if (ids.isNotEmpty()) BookWidget().onUpdate(context, manager, ids)
        }
    }
}
