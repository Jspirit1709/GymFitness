package com.fitnnes.gym.unlock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Servicio de primer plano de tipo mediaPlayback para evitar que el sistema mate la app.
 * Aparece en apps de administrador multimedia, lo que le da mayor prioridad.
 */
class UnlockService : Service() {

    companion object {
        private const val TAG = "UnlockService"
        private const val CHANNEL_ID = "unlock_channel"
        private const val NOTIFICATION_ID = 1001

        fun startIntent(context: Context): Intent {
            return Intent(context, UnlockService::class.java)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "UnlockService onCreate")
        createNotificationChannel()
        startForegroundWithType()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "UnlockService onStartCommand")
        // START_STICKY: si el sistema mata el servicio, lo reinicia
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "UnlockService onDestroy")
    }

    private fun startForegroundWithType() {
        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+: especificar tipo mediaPlayback
            try {
                startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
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
                "Desbloqueo Gym",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Servicio multimedia para desbloqueo con flexiones"
                setShowBadge(false)
            }

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GymFitness")
            .setContentText("Servicio de desbloqueo activo")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }
}
