package com.dreamlens.finder.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.dreamlens.finder.render.fitRect

/** Cadres lumineux, repère de mesure et avertissements, par-dessus l'image. */
class OverlayView(context: Context) : View(context) {
    data class Content(
        val aspect: Float = 1.5f,
        /** Cadre de l'objectif en fraction de la vue ; null en mode rendu photo. */
        val frameWidth: Float? = null,
        val frameHeight: Float = 0f,
        val patchHalfWidth: Float = 0f,
        val patchHalfHeight: Float = 0f,
        val message: String = "",
    )

    var content = Content()
        set(value) {
            field = value
            invalidate()
        }

    /** Point de mesure en coordonnées 0..1 de la vue (origine en haut à gauche) ; null = centre. */
    var measurePoint: Pair<Float, Float>? = null
        set(value) {
            field = value
            invalidate()
        }

    var onTapView: (Float, Float) -> Unit = { _, _ -> }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(canvas: Canvas) {
        val (x, y, w, h) = fitRect(width, height, content.aspect)
        val cx = x + w / 2f
        val cy = y + h / 2f

        content.frameWidth?.let { frameWidth ->
            val halfW = w * frameWidth / 2
            val halfH = h * content.frameHeight / 2
            paint.color = Color.rgb(255, 246, 214)
            paint.strokeWidth = 2 * density
            // Quatre coins, comme les cadres du viseur.
            val length = minOf(halfW, halfH) * 0.35f
            for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
                val px = cx + sx * halfW
                val py = cy + sy * halfH
                canvas.drawLine(px, py, px - sx * length, py, paint)
                canvas.drawLine(px, py, px, py - sy * length, paint)
            }
            if (content.patchHalfWidth > 0) {
                paint.color = Color.argb(130, 255, 220, 120)
                paint.strokeWidth = density
                canvas.drawRect(
                    cx - w * content.patchHalfWidth, cy - h * content.patchHalfHeight,
                    cx + w * content.patchHalfWidth, cy + h * content.patchHalfHeight, paint,
                )
            }
        }

        measurePoint?.let { (u, v) ->
            paint.color = Color.rgb(90, 200, 120)
            paint.strokeWidth = 2 * density
            canvas.drawCircle(x + u * w, y + v * h, 16 * density, paint)
        }

        if (content.message.isNotEmpty()) {
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(255, 190, 90)
                textSize = 13 * density
                textAlign = Paint.Align.CENTER
                setShadowLayer(4 * density, 0f, 0f, Color.BLACK)
            }
            canvas.drawText(content.message, cx, y + 20 * density, text)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val (x, y, w, h) = fitRect(width, height, content.aspect)
            val u = (event.x - x) / w
            val v = (event.y - y) / h
            if (u in 0f..1f && v in 0f..1f) onTapView(u, v)
        }
        return true
    }
}
