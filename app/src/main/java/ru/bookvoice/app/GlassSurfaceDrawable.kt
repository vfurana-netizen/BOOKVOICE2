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
 * Frosted-glass surface for BOOKVOICE.
 *
 * Uses translucent layered gradients, a soft specular reflection and fine
 * inner/outer borders. The host view supplies elevation and touch ripple.
 */
internal class GlassSurfaceDrawable(
    baseColor: Int,
    private val cornerRadius: Float,
    strokeColor: Int
) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val reflectionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lowerShadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.15f
        color = strokeColor
    }
    private val innerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x25FFFFFF
    }
    private val boundsRect = RectF()
    private val innerRect = RectF()
    private val reflectionPath = Path()
    private val lowerPath = Path()
    private val red = Color.red(baseColor)
    private val green = Color.green(baseColor)
    private val blue = Color.blue(baseColor)

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        boundsRect.set(bounds)
        innerRect.set(boundsRect.left + 1.2f, boundsRect.top + 1.2f,
            boundsRect.right - 1.2f, boundsRect.bottom - 1.2f)

        fillPaint.shader = LinearGradient(
            0f, boundsRect.top, 0f, boundsRect.bottom,
            intArrayOf(
                Color.argb(104, red, green, blue),
                Color.argb(72, red, green, blue),
                Color.argb(88, red, green, blue)
            ), null, Shader.TileMode.CLAMP
        )
        reflectionPaint.shader = LinearGradient(
            0f, boundsRect.top, 0f, boundsRect.top + boundsRect.height() * 0.58f,
            intArrayOf(0x35FFFFFF, 0x13FFFFFF, 0x00FFFFFF),
            null, Shader.TileMode.CLAMP
        )
        lowerShadePaint.shader = LinearGradient(
            0f, boundsRect.centerY(), 0f, boundsRect.bottom,
            intArrayOf(0x00000000, 0x18000000, 0x26000000),
            null, Shader.TileMode.CLAMP
        )

        reflectionPath.reset()
        reflectionPath.moveTo(boundsRect.left + cornerRadius, boundsRect.top + 1f)
        reflectionPath.lineTo(boundsRect.right - cornerRadius, boundsRect.top + 1f)
        reflectionPath.lineTo(boundsRect.right - cornerRadius * 0.5f,
            boundsRect.top + boundsRect.height() * 0.36f)
        reflectionPath.quadTo(boundsRect.centerX(),
            boundsRect.top + boundsRect.height() * 0.52f,
            boundsRect.left + cornerRadius * 0.5f,
            boundsRect.top + boundsRect.height() * 0.36f)
        reflectionPath.close()

        lowerPath.reset()
        lowerPath.moveTo(boundsRect.left, boundsRect.centerY())
        lowerPath.lineTo(boundsRect.right, boundsRect.centerY())
        lowerPath.lineTo(boundsRect.right, boundsRect.bottom)
        lowerPath.lineTo(boundsRect.left, boundsRect.bottom)
        lowerPath.close()
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRoundRect(boundsRect, cornerRadius, cornerRadius, fillPaint)
        canvas.save()
        canvas.clipPath(roundRectPath())
        canvas.drawPath(reflectionPath, reflectionPaint)
        canvas.drawPath(lowerPath, lowerShadePaint)
        canvas.restore()
        canvas.drawRoundRect(boundsRect, cornerRadius, cornerRadius, borderPaint)
        canvas.drawRoundRect(innerRect, (cornerRadius - 1.2f).coerceAtLeast(0f),
            (cornerRadius - 1.2f).coerceAtLeast(0f), innerBorderPaint)
    }

    private fun roundRectPath() = Path().apply {
        addRoundRect(boundsRect, cornerRadius, cornerRadius, Path.Direction.CW)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        reflectionPaint.alpha = alpha
        lowerShadePaint.alpha = alpha
        borderPaint.alpha = alpha
        innerBorderPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        reflectionPaint.colorFilter = colorFilter
        lowerShadePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Android graphics API")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
