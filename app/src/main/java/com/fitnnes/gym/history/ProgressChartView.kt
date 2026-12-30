package com.fitnnes.gym.history

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.fitnnes.gym.R

data class ChartPoint(
    val label: String,
    val value: Float
)

/**
 * Gráfico de línea nativo para visualizar la evolución de peso, 1RM estimado o volumen.
 */
class ProgressChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var points: List<ChartPoint> = emptyList()
    private var unitSuffix: String = "kg"

    private val primaryColor = ContextCompat.getColor(context, R.color.primary)
    private val textColor = ContextCompat.getColor(context, R.color.text_secondary)
    private val gridColor = 0x33888888

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryColor
        strokeWidth = 5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryColor
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = gridColor
        strokeWidth = 2f
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = 26f
        textAlign = Paint.Align.CENTER
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryColor
        textSize = 26f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = 32f
        textAlign = Paint.Align.CENTER
    }

    fun setData(data: List<ChartPoint>, unit: String = "kg") {
        points = data
        unitSuffix = unit
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (points.isEmpty()) {
            canvas.drawText("Registra series para ver tu gráfico", w / 2f, h / 2f, emptyPaint)
            return
        }

        val padLeft = 48f
        val padRight = 48f
        val padTop = 44f
        val padBottom = 48f
        val chartW = (w - padLeft - padRight).coerceAtLeast(1f)
        val chartH = (h - padTop - padBottom).coerceAtLeast(1f)

        // Líneas de guía horizontales
        for (i in 0..2) {
            val y = padTop + chartH * (i / 2f)
            canvas.drawLine(padLeft, y, w - padRight, y, gridPaint)
        }

        val minVal = points.minOf { it.value }
        val maxVal = points.maxOf { it.value }
        val range = (maxVal - minVal).takeIf { it > 0.01f } ?: 1f

        val coords = points.mapIndexed { idx, pt ->
            val x = if (points.size == 1) padLeft + chartW / 2f
            else padLeft + (idx.toFloat() / (points.size - 1)) * chartW
            val norm = if (maxVal == minVal) 0.5f else (pt.value - minVal) / range
            val y = padTop + chartH * (1f - norm)
            x to y
        }

        if (coords.size > 1) {
            val path = Path()
            coords.forEachIndexed { idx, (x, y) ->
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, linePaint)
        }

        val stepLabel = (points.size / 4).coerceAtLeast(1)
        coords.forEachIndexed { idx, (x, y) ->
            canvas.drawCircle(x, y, 8f, dotPaint)
            val valStr = if (points[idx].value % 1f == 0f) {
                "${points[idx].value.toInt()}$unitSuffix"
            } else {
                String.format("%.1f%s", points[idx].value, unitSuffix)
            }
            if (idx == 0 || idx == coords.lastIndex || idx % stepLabel == 0) {
                canvas.drawText(valStr, x, (y - 14f).coerceAtLeast(24f), valuePaint)
                canvas.drawText(points[idx].label, x, h - 12f, labelPaint)
            }
        }
    }
}
