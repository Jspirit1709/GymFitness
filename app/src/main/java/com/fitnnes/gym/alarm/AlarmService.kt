package com.fitnnes.gym.alarm

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.VibrationEffect
import android.media.Vibrator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.fitnnes.gym.R
import com.fitnnes.gym.data.AppPrefs
import java.util.concurrent.Executors

/**
 * Servicio en primer plano que hace sonar la alarma:
 * - Notificación de categoría ALARM con full-screen intent -> abre AlarmActivity
 *   por encima del bloqueo sin tocar nada.
 * - Ringtone en bucle + vibración + escalado progresivo del volumen de alarma.
 * - Cámara (tipo FGS "camera") con MotionAnalyzer: si detecta movimiento
 *   sostenido durante alarmMotionSeconds, da la alarma por cumplida.
 * - WakeLock parcial para que el CPU no se suspenda mientras suena.
 *
 * La única salida manual es mantener pulsado el botón de AlarmActivity
 * durante alarmHoldSeconds. Ese gesto también cuenta como alarma cumplida
 * (sin dinero de por medio, la "prueba" es la propia cámara + la racha).
 */
class AlarmService : LifecycleService() {

    companion object {
        const val ACTION_START = "com.fitnnes.gym.alarm.action.START"
        const val ACTION_DISMISS = "com.fitnnes.gym.alarm.action.DISMISS"
        const val ACTION_STOP = "com.fitnnes.gym.alarm.action.STOP"
        const val CHANNEL_ALARM = "alarm_channel"
        private const val NOTIFICATION_ID = 42
        private const val TAG = "AlarmService"

        /** Umbral de diferencia media de luminancia (0..1) para contar "movimiento". */
        private const val MOTION_SCORE_THRESHOLD = 0.03f
        /** Cada cuánto se acumula/checkea el tiempo de movimiento (ms). */
        private const val MOTION_TICK_MS = 500L
        /** Ventana en la que un frame con movimiento sigue contando como activo. */
        private const val MOTION_ACTIVE_WINDOW_MS = 800L
        /** Cada cuánto sube un paso el volumen de alarma. */
        private const val VOLUME_STEP_MS = 4000L
        /** WakeLock de seguridad: se libera solo a los 15 min si algo falla. */
        private const val WAKELOCK_TIMEOUT_MS = 15 * 60 * 1000L

        /** true mientras la alarma está sonando (lo consulta AlarmActivity). */
        @Volatile
        var isRinging = false
            private set

        /** Callback simple para que AlarmActivity refleje estado sin binder. */
        var listener: ((motionActive: Boolean, streak: Int, ringing: Boolean) -> Unit)? = null

        fun startIntent(context: Context) =
            Intent(context, AlarmService::class.java).setAction(ACTION_START)

        fun dismissIntent(context: Context) =
            Intent(context, AlarmService::class.java).setAction(ACTION_DISMISS)

        fun stopIntent(context: Context) =
            Intent(context, AlarmService::class.java).setAction(ACTION_STOP)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val analyzerExecutor = Executors.newSingleThreadExecutor()

    private var wakeLock: PowerManager.WakeLock? = null
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var cameraProvider: ProcessCameraProvider? = null

    // Escrito desde el hilo del analizador de CameraX, leído en el principal.
    @Volatile
    private var motionActiveUntil = 0L
    private var motionAccumMs = 0L
    private var volumeRunnable: Runnable? = null
    private var motionTick: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRinging()
            ACTION_DISMISS -> completeAlarm()
            ACTION_STOP -> shutdown()
            else -> {
                // START_STICKY redelivery con intent null: no re-sonar una alarma
                // vieja, simplemente apagarnos.
                shutdown()
            }
        }
        return START_STICKY
    }

    // ---------- Arranque / parada ----------

    private fun startRinging() {
        if (isRinging) return
        isRinging = true

        startForegroundWithType()
        acquireWakeLock()
        startSound()
        bindCameraIfAllowed()
        startMotionTicker()
        notifyListener(motionActive = false)
    }

    private fun startForegroundWithType() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT < 29) {
            startForeground(NOTIFICATION_ID, notification)
            return
        }
        // Tipo "camera" solo si de verdad vamos a usar la cámara: si el usuario
        // negó el permiso, startForeground con ese tipo lanza SecurityException.
        // En ese caso caemos a "specialUse" (declarado en el manifest) y la
        // alarma suena igual, solo que sin verificación de movimiento.
        val canCamera = AppPrefs.alarmMotionEnabled &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val type = if (canCamera) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        try {
            startForeground(NOTIFICATION_ID, notification, type)
        } catch (e: Exception) {
            Log.w(TAG, "startForeground con tipo $type falló, reintentando sin tipo", e)
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (e2: Exception) {
                Log.e(TAG, "No se pudo poner el servicio en primer plano", e2)
                stopSelf()
            }
        }
    }

    /** Movimiento detectado -> alarma cumplida (sin intervención manual). */
    private fun completeAlarm() {
        if (!isRinging) return
        isRinging = false
        AppPrefs.markAlarmDone()
        cleanup()
        notifyListener(motionActive = false)
        stopSelf()
    }

    /** Apaga todo sin marcar la alarma como cumplida (p. ej. force-stop lógico). */
    private fun shutdown() {
        isRinging = false
        cleanup()
        stopSelf()
    }

    private fun cleanup() {
        handler.removeCallbacksAndMessages(null)
        runCatching { ringtone?.stop() }
        runCatching { vibrator?.cancel() }
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    // ---------- Sonido / vibración / volumen ----------

    private fun startSound() {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        ringtone = RingtoneManager.getRingtone(this, uri)?.apply {
            isLooping = true
            play()
        }

        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        vibrator?.let { v ->
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 900, 500), 0))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(longArrayOf(0, 900, 500), 0)
            }
        }

        // Escalado de volumen: sube STREAM_ALARM un paso cada VOLUME_STEP_MS
        // hasta el máximo. Es la "muerte por mil cortes" del volumen.
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val runnable = object : Runnable {
            override fun run() {
                if (!isRinging) return
                val cur = am.getStreamVolume(AudioManager.STREAM_ALARM)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                if (cur < max) {
                    am.setStreamVolume(AudioManager.STREAM_ALARM, cur + 1, 0)
                    handler.postDelayed(this, VOLUME_STEP_MS)
                }
            }
        }
        volumeRunnable = runnable
        handler.postDelayed(runnable, VOLUME_STEP_MS)
    }

    // ---------- Cámara + detección de movimiento ----------

    private fun bindCameraIfAllowed() {
        if (!AppPrefs.alarmMotionEnabled) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Sin permiso de cámara: la alarma sonará pero no verificará movimiento")
            return
        }
        try {
            val future = ProcessCameraProvider.getInstance(this)
            future.addListener({
                try {
                    val provider = future.get()
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(
                        analyzerExecutor,
                        MotionAnalyzer { score -> onMotionScore(score) }
                    )
                    cameraProvider = provider
                    provider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        analysis
                    )
                } catch (e: Exception) {
                    // En algunos fabricantes el FGS de cámara desde background es
                    // bloqueado: la alarma sigue funcionando con el botón pulsado.
                    Log.w(TAG, "No se pudo abrir la cámara para la alarma", e)
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (e: Exception) {
            Log.w(TAG, "CameraX no disponible", e)
        }
    }

    /** Llamado desde el hilo del analizador de CameraX. */
    private fun onMotionScore(score: Float) {
        if (score > MOTION_SCORE_THRESHOLD) {
            motionActiveUntil = SystemClock.elapsedRealtime() + MOTION_ACTIVE_WINDOW_MS
        }
    }

    private fun startMotionTicker() {
        motionTick = object : Runnable {
            override fun run() {
                if (!isRinging) return
                val now = SystemClock.elapsedRealtime()
                val active = now < motionActiveUntil
                if (active) {
                    motionAccumMs += MOTION_TICK_MS
                    if (motionAccumMs >= AppPrefs.alarmMotionSeconds * 1000L) {
                        Log.i(TAG, "Movimiento sostenido detectado: alarma cumplida")
                        completeAlarm()
                        return
                    }
                } else {
                    motionAccumMs = 0L
                }
                notifyListener(active)
                handler.postDelayed(this, MOTION_TICK_MS)
            }
        }?.also { handler.postDelayed(it, MOTION_TICK_MS) }
    }

    private fun notifyListener(motionActive: Boolean) {
        val cb = listener ?: return
        val uiHandler = Handler(Looper.getMainLooper())
        uiHandler.post { cb(motionActive, AppPrefs.alarmStreak, isRinging) }
    }

    // ---------- Notificación full-screen ----------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ALARM,
            getString(R.string.alarm_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.alarm_channel_desc)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        if (isRinging) cleanup()
        isRinging = false
        analyzerExecutor.shutdown()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, AlarmActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(getString(R.string.alarm_notification_title))
            .setContentText(getString(R.string.alarm_notification_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openPi)
            .setFullScreenIntent(openPi, true)
            .build()
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gymfitness:alarm")
            .apply {
                setReferenceCounted(false)
                acquire(WAKELOCK_TIMEOUT_MS)
            }
    }
}
