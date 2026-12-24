package ru.bookvoice.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Lightweight frosted-glass surface used by the native-view UI.
 * Keeps the original tinted palette while adding layered translucency,
 * a specular top edge and a restrained inner highlight.
 */
internal class GlassSurfaceDrawable(
    baseColor: Int,
    private val cornerRadius: Float,
    strokeColor: Int
) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = strokeColor
    }
    private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x22FFFFFF
    }
    private val boundsRect = RectF()
    private val innerRect = RectF()
    private val sheenPath = Path()
    private val topColor = Color.argb(118, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
    private val middleColor = Color.argb(78, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
    private val bottomColor = Color.argb(104, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        boundsRect.set(bounds)
        innerRect.set(boundsRect.left + 1f, boundsRect.top + 1f, boundsRect.right - 1f, boundsRect.bottom - 1f)
        fillPaint.shader = LinearGradient(
            0f, boundsRect.top, 0f, boundsRect.bottom,
            intArrayOf(topColor, middleColor, bottomColor), null, Shader.TileMode.CLAMP
        )
        sheenPaint.shader = LinearGradient(
            0f, boundsRect.top, 0f, boundsRect.top + boundsRect.height() * 0.48f,
            intArrayOf(0x20FFFFFF, 0x08FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP
        )
        sheenPath.reset()
        sheenPath.moveTo(boundsRect.left + cornerRadius, boundsRect.top + 1f)
        sheenPath.lineTo(boundsRect.right - cornerRadius, boundsRect.top + 1f)
        sheenPath.lineTo(boundsRect.right - cornerRadius * 0.55f, boundsRect.top + boundsRect.height() * 0.42f)
        sheenPath.quadTo(boundsRect.centerX(), boundsRect.top + boundsRect.height() * 0.55f,
            boundsRect.left + cornerRadius * 0.55f, boundsRect.top + boundsRect.height() * 0.42f)
        sheenPath.close()
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRoundRect(boundsRect, cornerRadius, cornerRadius, fillPaint)
        canvas.drawPath(sheenPath, sheenPaint)
        canvas.drawRoundRect(boundsRect, cornerRadius, cornerRadius, strokePaint)
        canvas.drawRoundRect(innerRect, (cornerRadius - 1f).coerceAtLeast(0f),
            (cornerRadius - 1f).coerceAtLeast(0f), innerPaint)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        sheenPaint.alpha = alpha
        strokePaint.alpha = alpha
        innerPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Android graphics API")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
