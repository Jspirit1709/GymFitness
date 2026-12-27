package com.fitnnes.gym.warmup

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark
import kotlin.math.max
import kotlin.math.min

/**
 * Dibuja el esqueleto completo de 33 puntos encima de la vista previa de la cámara.
 * Colorea en verde/amarillo según corrección, marca articulación clave, medidor de profundidad
 * y muestra ángulos en pantalla.
 */
class PoseOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var pose: Pose? = null
    private var imageW = 0
    private var imageH = 0
    private var mirror = false
    
    // Estado de corrección para colorear el esqueleto
    private var isValidPosition = true
    private var keyJointAngle = 0f
    private var jointType = JointType.ELBOW
    private var depthGauge = 0f  // 0-1, 1 = profundidad completa
    private var exerciseType = ExerciseType.PUSHUP

    enum class JointType { ELBOW, KNEE, HIP }
    enum class ExerciseType { PUSHUP, SQUAT, SITUP, LUNGE, JACK, PLANK }

    private val density = resources.displayMetrics.density

    // Colores
    private val colorGood = Color.parseColor("#46ff8a")
    private val colorWarning = Color.parseColor("#ffd23f")
    private val colorBad = Color.parseColor("#ff4d4d")
    private val colorBg = Color.parseColor("#070b09")
    private val colorHighlight = Color.parseColor("#ffffff")  // Blanco para resaltar hombros, codos, manos

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    private val highlightLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 6f * density
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        color = colorHighlight
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2.5f * density
        style = Paint.Style.STROKE
    }
    private val highlightDotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = colorHighlight
    }
    private val highlightDotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 3f * density
        style = Paint.Style.STROKE
        color = colorGood
    }
    private val keyJointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        alpha = 80
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16f * density
        style = Paint.Style.FILL
        setShadowLayer(4f * density, 0f, 0f, Color.BLACK)
    }
    private val depthBarBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#ffffff44")
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val depthBarFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // Conexiones completas del esqueleto (33 puntos de MediaPipe)
    private val connections = listOf(
        // Cara
        PoseLandmark.NOSE to PoseLandmark.LEFT_EYE,
        PoseLandmark.NOSE to PoseLandmark.RIGHT_EYE,
        PoseLandmark.LEFT_EYE to PoseLandmark.LEFT_EAR,
        PoseLandmark.RIGHT_EYE to PoseLandmark.RIGHT_EAR,
        PoseLandmark.LEFT_MOUTH to PoseLandmark.LEFT_EYE,
        PoseLandmark.RIGHT_MOUTH to PoseLandmark.RIGHT_EYE,
        // Torso superior
        PoseLandmark.LEFT_SHOULDER to PoseLandmark.RIGHT_SHOULDER,
        PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_ELBOW,
        PoseLandmark.LEFT_ELBOW to PoseLandmark.LEFT_WRIST,
        PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_ELBOW,
        PoseLandmark.RIGHT_ELBOW to PoseLandmark.RIGHT_WRIST,
        PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_HIP,
        PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_HIP,
        PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_INDEX,
        PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_INDEX,
        PoseLandmark.LEFT_INDEX to PoseLandmark.LEFT_PINKY,
        PoseLandmark.RIGHT_INDEX to PoseLandmark.RIGHT_PINKY,
        PoseLandmark.LEFT_PINKY to PoseLandmark.LEFT_THUMB,
        PoseLandmark.RIGHT_PINKY to PoseLandmark.RIGHT_THUMB,
        PoseLandmark.LEFT_THUMB to PoseLandmark.LEFT_INDEX,
        PoseLandmark.RIGHT_THUMB to PoseLandmark.RIGHT_INDEX,
        // Torso inferior
        PoseLandmark.LEFT_HIP to PoseLandmark.RIGHT_HIP,
        PoseLandmark.LEFT_HIP to PoseLandmark.LEFT_KNEE,
        PoseLandmark.RIGHT_HIP to PoseLandmark.RIGHT_KNEE,
        // Piernas
        PoseLandmark.LEFT_KNEE to PoseLandmark.LEFT_ANKLE,
        PoseLandmark.RIGHT_KNEE to PoseLandmark.RIGHT_ANKLE,
        PoseLandmark.LEFT_KNEE to PoseLandmark.LEFT_HEEL,
        PoseLandmark.RIGHT_KNEE to PoseLandmark.RIGHT_HEEL,
        PoseLandmark.LEFT_ANKLE to PoseLandmark.LEFT_HEEL,
        PoseLandmark.RIGHT_ANKLE to PoseLandmark.RIGHT_HEEL,
        PoseLandmark.LEFT_ANKLE to PoseLandmark.LEFT_FOOT_INDEX,
        PoseLandmark.RIGHT_ANKLE to PoseLandmark.RIGHT_FOOT_INDEX,
        PoseLandmark.LEFT_HEEL to PoseLandmark.LEFT_FOOT_INDEX,
        PoseLandmark.RIGHT_HEEL to PoseLandmark.RIGHT_FOOT_INDEX
    )

    // Todos los 33 puntos para dibujar
    private val allLandmarks = listOf(
        PoseLandmark.NOSE,
        PoseLandmark.LEFT_EYE, PoseLandmark.RIGHT_EYE,
        PoseLandmark.LEFT_EAR, PoseLandmark.RIGHT_EAR,
        PoseLandmark.LEFT_MOUTH, PoseLandmark.RIGHT_MOUTH,
        PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER,
        PoseLandmark.LEFT_ELBOW, PoseLandmark.RIGHT_ELBOW,
        PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST,
        PoseLandmark.LEFT_PINKY, PoseLandmark.RIGHT_PINKY,
        PoseLandmark.LEFT_INDEX, PoseLandmark.RIGHT_INDEX,
        PoseLandmark.LEFT_THUMB, PoseLandmark.RIGHT_THUMB,
        PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP,
        PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE,
        PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE,
        PoseLandmark.LEFT_HEEL, PoseLandmark.RIGHT_HEEL,
        PoseLandmark.LEFT_FOOT_INDEX, PoseLandmark.RIGHT_FOOT_INDEX
    )

    fun setPose(
        pose: Pose?,
        imageWidth: Int,
        imageHeight: Int,
        mirror: Boolean,
        isValid: Boolean = true,
        angle: Float = 0f,
        joint: JointType = JointType.ELBOW,
        gauge: Float = 0f,
        exercise: ExerciseType = ExerciseType.PUSHUP
    ) {
        this.pose = pose
        this.imageW = imageWidth
        this.imageH = imageHeight
        this.mirror = mirror
        this.isValidPosition = isValid
        this.keyJointAngle = angle
        this.jointType = joint
        this.depthGauge = gauge
        this.exerciseType = exercise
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

        // Color basado en validez de la posición
        val skeletonColor = if (isValidPosition) colorGood else colorWarning
        linePaint.color = skeletonColor
        dotStroke.color = skeletonColor

        // Dibujar conexiones del esqueleto completo
        for ((a, b) in connections) {
            val la = p.getPoseLandmark(a) ?: continue
            val lb = p.getPoseLandmark(b) ?: continue
            if (!visible(la) || !visible(lb)) continue
            // Resaltar líneas de hombros a codos y codos a manos (brazos)
            val isArmLine = isArmConnection(a, b)
            val paint = if (isArmLine) highlightLinePaint else linePaint
            canvas.drawLine(
                mapX(la.position.x), mapY(la.position.y),
                mapX(lb.position.x), mapY(lb.position.y),
                paint
            )
        }

        // Dibujar todos los puntos del esqueleto
        for (lm in allLandmarks) {
            val l = p.getPoseLandmark(lm) ?: continue
            if (!visible(l)) continue
            val cx = mapX(l.position.x)
            val cy = mapY(l.position.y)
            // Resaltar hombros, codos y manos
            val isKeyPoint = isKeyLandmark(lm)
            if (isKeyPoint) {
                canvas.drawCircle(cx, cy, 6f * density, highlightDotFill)
                canvas.drawCircle(cx, cy, 6f * density, highlightDotStroke)
            } else {
                canvas.drawCircle(cx, cy, 4f * density, dotFill)
                canvas.drawCircle(cx, cy, 4f * density, dotStroke)
            }
        }

        // Dibujar articulación clave más grande con indicador de estado
        val keyLandmark = when (jointType) {
            JointType.ELBOW -> when (exerciseType) {
                ExerciseType.PUSHUP -> PoseLandmark.LEFT_ELBOW
                else -> PoseLandmark.LEFT_KNEE
            }
            JointType.KNEE -> PoseLandmark.LEFT_KNEE
            JointType.HIP -> PoseLandmark.LEFT_HIP
        }
        val keyL = p.getPoseLandmark(keyLandmark)
        if (keyL != null && keyL.inFrameLikelihood >= MIN_LIKELIHOOD) {
            val kx = mapX(keyL.position.x)
            val ky = mapY(keyL.position.y)
            val isInOkZone = when (jointType) {
                JointType.ELBOW -> keyJointAngle <= 110f  // Profundidad para flexiones
                else -> true
            }
            keyJointPaint.color = if (isInOkZone) colorGood else colorBad
            canvas.drawCircle(kx, ky, 11f * density, keyJointPaint)
            
            // Mostrar ángulo en grados
            val angleText = "${keyJointAngle.toInt()}°"
            canvas.drawText(angleText, kx + 16f * density, ky - 12f * density, textPaint)
        }

        // Medidor de profundidad (barra lateral)
        val barX = 18f * density
        val barY = height - 190f * density
        val barH = 150f * density
        val barW = 16f * density
        canvas.drawRect(barX, barY, barX + barW, barY + barH, depthBarBg)
        
        val gaugeColor = if (depthGauge > 0.85f) colorGood else colorWarning
        depthBarFill.color = gaugeColor
        val fillH = (barH - 4f * density) * depthGauge
        canvas.drawRect(barX + 2f * density, barY + 2f * density + (barH - 4f * density) * (1 - depthGauge), 
                      barX + barW - 2f * density, barY + 2f * density + (barH - 4f * density) * (1 - depthGauge) + fillH, 
                      depthBarFill)
    }

    /** Solo dibuja puntos fiables y que estén dentro de la imagen. */
    private fun visible(l: PoseLandmark) = l.inFrameLikelihood >= MIN_LIKELIHOOD &&
        l.position.x >= 0f && l.position.x <= imageW && l.position.y >= 0f && l.position.y <= imageH

    /** Detecta si una conexión es parte del brazo (hombro-codo o codo-mano). */
    private fun isArmConnection(a: Int, b: Int): Boolean {
        val armLandmarks = setOf(
            PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER,
            PoseLandmark.LEFT_ELBOW, PoseLandmark.RIGHT_ELBOW,
            PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST
        )
        return a in armLandmarks && b in armLandmarks
    }

    /** Detecta si un landmark es clave (hombro, codo o mano/muñeca). */
    private fun isKeyLandmark(lm: Int): Boolean {
        return lm == PoseLandmark.LEFT_SHOULDER ||
               lm == PoseLandmark.RIGHT_SHOULDER ||
               lm == PoseLandmark.LEFT_ELBOW ||
               lm == PoseLandmark.RIGHT_ELBOW ||
               lm == PoseLandmark.LEFT_WRIST ||
               lm == PoseLandmark.RIGHT_WRIST
    }

    companion object {
        private const val MIN_LIKELIHOOD = 0.6f
    }
}
