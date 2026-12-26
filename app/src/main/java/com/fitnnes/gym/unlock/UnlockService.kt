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
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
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
        private const val TRIGGER_DEBOUNCE_MS = 2500L
        private const val ACTION_REASSERT_LOCK = "com.fitnnes.gym.ACTION_REASSERT_LOCK"

        @Volatile
        var isRunning = false
            private set

        @Volatile
        var isUnlockPending = false

        fun clearUnlockPending() {
            isUnlockPending = false
        }

        fun reassertUnlock(context: Context) {
            if (!isUnlockPending) return
            val intent = Intent(context, UnlockService::class.java).apply {
                action = ACTION_REASSERT_LOCK
            }
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(context, intent)
            }
        }

        fun startIntent(context: Context): Intent {
            return Intent(context, UnlockService::class.java)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSession: MediaSessionCompat? = null
    private var unlockOverlay: UnlockOverlay? = null
    private var receiverRegistered = false
    private var lastTriggerAtMs = 0L

    private val screenUnlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_USER_PRESENT -> {
                    Log.d(TAG, "ACTION_USER_PRESENT recibido")
                    triggerUnlockPrompt()
                }
                Intent.ACTION_SCREEN_ON -> {
                    val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    if (km != null && !km.isKeyguardLocked) {
                        Log.d(TAG, "ACTION_SCREEN_ON sin bloqueo de pantalla")
                        triggerUnlockPrompt()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        Log.d(TAG, "UnlockService onCreate")

        unlockOverlay = UnlockOverlay(this)
        createNotificationChannel()
        initMediaSession()
        startForegroundWithType()
        registerUnlockReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "UnlockService onStartCommand: ${intent?.action}")
        if (intent?.action == ACTION_REASSERT_LOCK && isUnlockPending) {
            mainHandler.post {
                if (isUnlockPending && !UnlockActivity.isActive) {
                    val shown = unlockOverlay?.show() == true
                    if (!shown) {
                        val unlockIntent = UnlockActivity.intent(this).apply {
                            putExtra(UnlockActivity.EXTRA_FROM_PHONE_UNLOCK, true)
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                            )
                        }
                        runCatching { startActivity(unlockIntent) }
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        Log.d(TAG, "UnlockService onDestroy")
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenUnlockReceiver) }
            receiverRegistered = false
        }
        unlockOverlay?.dismiss()
        mediaSession?.apply {
            isActive = false
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun triggerUnlockPrompt() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTriggerAtMs < TRIGGER_DEBOUNCE_MS) return
        if (UnlockActivity.isActive) return
        lastTriggerAtMs = now
        isUnlockPending = true

        mainHandler.post {
            if (UnlockActivity.isActive) return@post
            val shown = unlockOverlay?.show() == true
            if (!shown) {
                // Fallback si no tiene permiso de superposición
                val intent = UnlockActivity.intent(this).apply {
                    putExtra(UnlockActivity.EXTRA_FROM_PHONE_UNLOCK, true)
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                }
                runCatching { startActivity(intent) }
                    .onFailure { Log.w(TAG, "No se pudo abrir UnlockActivity en segundo plano", it) }
            }
        }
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
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Desbloqueo con flexiones activo")
                    .build()
            )
            setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE)
                    .setState(PlaybackStateCompat.STATE_PLAYING, 0L, 1.0f)
                    .build()
            )
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    triggerUnlockPrompt()
                }
            })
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
            .setContentText("Desbloqueo con flexiones activo")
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
