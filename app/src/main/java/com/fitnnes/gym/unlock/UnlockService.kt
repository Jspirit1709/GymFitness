package com.fitnnes.gym.unlock

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.PowerManager
import com.fitnnes.gym.GymFitnessApp
import com.fitnnes.gym.alarm.AlarmActivity
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.splash.SplashActivity
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.fitnnes.gym.R
import com.fitnnes.gym.menu.MainActivity

/**
 * Servicio de primer plano de tipo mediaPlayback con MediaSessionCompat activa.
 * Aparece en el administrador de multimedia del sistema para evitar que Android mate la app,
 * y escucha dinámicamente el desbloqueo del teléfono para abrir la ventana de desbloqueo.
 */
class UnlockService : Service() {

    companion object {
        private const val TAG = "UnlockService"
        private const val CHANNEL_ID = "unlock_channel"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var isRunning = false
            private set

        fun startIntent(context: Context): Intent {
            return Intent(context, UnlockService::class.java)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSession: MediaSessionCompat? = null
    private var receiverRegistered = false

    private val screenUnlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = enforce()
    }

    /** Revisa cada segundo si hay franja activa. */
    private val watchdog = object : Runnable {
        override fun run() {
            enforce()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val overlay by lazy { LockOverlay(this) }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        Log.d(TAG, "UnlockService onCreate")

        createNotificationChannel()
        initMediaSession()
        startForegroundWithType()
        registerUnlockReceiver()
        mainHandler.post(watchdog)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        Log.d(TAG, "UnlockService onDestroy")
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenUnlockReceiver) }
            receiverRegistered = false
        }
        mainHandler.removeCallbacks(watchdog)
        overlay.hide()
        mediaSession?.apply {
            isActive = false
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun enforce() {
        val window = UnlockSchedule.current()
        // Pantalla apagada, bloqueada o en llamada: no tapar nada.
        if (window == null || window.key == AppPrefs.unlockSkipKey ||
            !getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL
        ) {
            overlay.hide()
            return
        }
        val done = window.key == AppPrefs.unlockDoneKey
        val last = GymFitnessApp.last?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
        if (GymFitnessApp.visible && (done || last is UnlockActivity || last is AlarmActivity)) {
            overlay.hide()
            return
        }
        val end = UnlockSchedule.time(AppPrefs.getUnlockEnd(window.day))
        if (done) {
            overlay.show("Entrenamiento hasta las $end", "Regresar") {
                val back = if (last != null && last !is UnlockActivity && last !is SplashActivity) {
                    Intent(this, last.javaClass)
                } else {
                    Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_WORKOUTS, true)
                }
                open(back)
            }
        } else {
            val reps = AppPrefs.getUnlockReps(window.day)
            val name = UnlockSchedule.exerciseLabel(AppPrefs.getUnlockExerciseForDay(window.day), reps)
            overlay.show("Hora de entrenar\n$reps $name", "Desbloquear") {
                open(UnlockActivity.intent(this))
            }
        }
    }

    private fun open(intent: Intent) {
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        runCatching { startActivity(intent) }.onFailure { Log.w(TAG, "No se pudo abrir la app", it) }
    }

    private fun registerUnlockReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenUnlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenUnlockReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun initMediaSession() {
        val session = MediaSessionCompat(this, "GymFitnessUnlock").apply {
            setMetadata(
                MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, "GymFitness")
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Horario de entrenamiento activo")
                    .build()
            )
            setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE)
                    .setState(PlaybackStateCompat.STATE_PLAYING, 0L, 1.0f)
                    .build()
            )
            isActive = true
        }
        mediaSession = session
    }

    private fun startForegroundWithType() {
        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo iniciar con tipo mediaPlayback, usando default", e)
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Administrador multimedia Gym",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantiene activo el desbloqueo con flexiones"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GymFitness")
            .setContentText("Horario de entrenamiento activo")
            .setSmallIcon(R.drawable.ic_dumbbell)
            .setContentIntent(openAppIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)

        mediaSession?.let { session ->
            builder.setStyle(
                MediaStyle()
                    .setMediaSession(session.sessionToken)
            )
        }

        return builder.build()
    }
}
