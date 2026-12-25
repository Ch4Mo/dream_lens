package com.dreamlens.finder.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.dreamlens.finder.core.Optics

/**
 * Bague de mise au point. Comme sur l'hélicoïde, la course est linéaire en inverse de distance :
 * la distance minimale à gauche, l'infini à droite. On la tourne en glissant le doigt.
 */
class FocusRingView(context: Context) : View(context) {
    var minFocusM = 1.0
        set(value) {
            field = value
            disparity = disparity.coerceIn(0.0, 1.0 / value)
            invalidate()
        }
    var disparity = 0.5
        set(value) {
            field = value
            invalidate()
        }
    var depthOfField = Optics.DepthOfField(2.0, 2.0)
        set(value) {
            field = value
            invalidate()
        }
    var subjectDisparity: Double? = null
        set(value) {
            field = value
            invalidate()
        }
    var onChange: (Double) -> Unit = {}

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var lastX = 0f

    private val margin get() = 24 * density
    private fun xFor(value: Double): Float {
        val fraction = 1.0 - value * minFocusM
        return (margin + fraction.coerceIn(0.0, 1.0) * (width - 2 * margin)).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.rgb(28, 28, 28))
        val middle = height * 0.45f

        // Zone de netteté.
        paint.color = Color.argb(110, 217, 164, 65)
        val farDisparity = if (depthOfField.farM.isInfinite()) 0.0 else 1.0 / depthOfField.farM
        val left = xFor(1.0 / depthOfField.nearM)
        val right = maxOf(xFor(farDisparity), left + 2 * density)
        canvas.drawRect(left, middle - 9 * density, right, middle + 9 * density, paint)

        paint.textSize = 12 * density
        paint.strokeWidth = density
        var lastLabel = Float.NEGATIVE_INFINITY
        for (meters in MARKS) {
            if (meters < minFocusM) continue
            val x = xFor(1.0 / meters)
            paint.color = Color.rgb(150, 150, 150)
            canvas.drawLine(x, middle - 9 * density, x, middle + 9 * density, paint)
            if (x - lastLabel > 28 * density) {
                paint.color = Color.rgb(230, 225, 210)
                val label = if (meters.isInfinite()) "∞" else meters.toString().removeSuffix(".0").replace('.', ',')
                canvas.drawText(label, x, height - 6 * density, paint)
                lastLabel = x
            }
        }

        // Sujet mesuré : la cible à atteindre.
        subjectDisparity?.let {
            paint.color = Color.rgb(90, 200, 120)
            canvas.drawCircle(xFor(it), 7 * density, 5 * density, paint)
        }

        paint.color = Color.rgb(235, 80, 60)
        paint.strokeWidth = 3 * density
        val x = xFor(disparity)
        canvas.drawLine(x, 0f, x, middle + 13 * density, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                lastX = event.x
            }
            MotionEvent.ACTION_MOVE -> {
                val delta = (event.x - lastX) / (width - 2 * margin) / minFocusM
                lastX = event.x
                disparity = (disparity - delta).coerceIn(0.0, 1.0 / minFocusM)
                onChange(disparity)
            }
        }
        return true
    }

    private companion object {
        val MARKS = listOf(1.0, 1.2, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 7.0, 10.0, 20.0, Double.POSITIVE_INFINITY)
    }
}
