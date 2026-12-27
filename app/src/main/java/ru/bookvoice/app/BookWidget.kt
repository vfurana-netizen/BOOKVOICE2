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
            val views = RemoteViews(context.packageName, R.layout.book_widget)
            val coverBitmap = book?.coverFile?.let { fileName ->
                val file = File(context.filesDir, fileName)
                if (file.exists()) runCatching {
                    // Decode a bounded thumbnail: RemoteViews crosses Binder and must
                    // never carry an original multi-megabyte book cover bitmap.
                    val bounds = android.graphics.BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
                    val maxSide = (160 * context.resources.displayMetrics.density).toInt().coerceAtLeast(160)
                    var sample = 1
                    while (bounds.outWidth / sample > maxSide * 2 ||
                        bounds.outHeight / sample > maxSide * 2) sample *= 2
                    val options = android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, options)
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
            views.setTextViewText(R.id.widget_state_icon, if (playing) "Ⅱ" else "▶")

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