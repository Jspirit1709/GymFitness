package com.fitnnes.gym.warmup

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark
import kotlin.math.max

/**
 * Dibuja el esqueleto (líneas y puntos) encima de la vista previa de la cámara.
 * Las coordenadas de ML Kit vienen en la imagen ya girada; aquí se escalan igual
 * que PreviewView (FILL_CENTER) y se espejan si es la cámara frontal.
 */
class PoseOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var pose: Pose? = null
    private var imageW = 0
    private var imageH = 0
    private var mirror = false

    private val density = resources.displayMetrics.density

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9B7BFF")
        strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9B7BFF")
        strokeWidth = 2.5f * density
        style = Paint.Style.STROKE
    }

    private val connections = listOf(
        PoseLandmark.LEFT_SHOULDER to PoseLandmark.RIGHT_SHOULDER,
        PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_ELBOW,
        PoseLandmark.LEFT_ELBOW to PoseLandmark.LEFT_WRIST,
        PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_ELBOW,
        PoseLandmark.RIGHT_ELBOW to PoseLandmark.RIGHT_WRIST,
        PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_HIP,
        PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_HIP,
        PoseLandmark.LEFT_HIP to PoseLandmark.RIGHT_HIP,
        PoseLandmark.LEFT_HIP to PoseLandmark.LEFT_KNEE,
        PoseLandmark.LEFT_KNEE to PoseLandmark.LEFT_ANKLE,
        PoseLandmark.RIGHT_HIP to PoseLandmark.RIGHT_KNEE,
        PoseLandmark.RIGHT_KNEE to PoseLandmark.RIGHT_ANKLE
    )

    private val dotTypes = listOf(
        PoseLandmark.NOSE,
        PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER,
        PoseLandmark.LEFT_ELBOW, PoseLandmark.RIGHT_ELBOW,
        PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST,
        PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP,
        PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE,
        PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE
    )

    /** [imageWidth] x [imageHeight] = tamaño de la imagen analizada, ya girada. */
    fun setPose(pose: Pose?, imageWidth: Int, imageHeight: Int, mirror: Boolean) {
        this.pose = pose
        this.imageW = imageWidth
        this.imageH = imageHeight
        this.mirror = mirror
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = pose ?: return
        if (imageW <= 0 || imageH <= 0 || width == 0 || height == 0) return

        val scale = max(width.toFloat() / imageW, height.toFloat() / imageH)
        val offsetX = (width - imageW * scale) / 2f
        val offsetY = (height - imageH * scale) / 2f

        fun mapX(x: Float): Float {
            val v = offsetX + x * scale
            return if (mirror) width - v else v
        }
        fun mapY(y: Float): Float = offsetY + y * scale

        for ((a, b) in connections) {
            val la = p.getPoseLandmark(a) ?: continue
            val lb = p.getPoseLandmark(b) ?: continue
            if (la.inFrameLikelihood < MIN_LIKELIHOOD || lb.inFrameLikelihood < MIN_LIKELIHOOD) continue
            canvas.drawLine(
                mapX(la.position.x), mapY(la.position.y),
                mapX(lb.position.x), mapY(lb.position.y),
                linePaint
            )
        }
        for (type in dotTypes) {
            val l = p.getPoseLandmark(type) ?: continue
            if (l.inFrameLikelihood < MIN_LIKELIHOOD) continue
            val cx = mapX(l.position.x)
            val cy = mapY(l.position.y)
            canvas.drawCircle(cx, cy, 5f * density, dotFill)
            canvas.drawCircle(cx, cy, 5f * density, dotStroke)
        }
    }

    companion object {
        private const val MIN_LIKELIHOOD = 0.5f
    }
}
