package com.fitnnes.gym.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Recibe el disparo de AlarmManager y arranca el servicio de alarma en
 * primer plano. Nada más: el servicio se encarga de notificación
 * full-screen, cámara, sonido y detección.
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_FIRE) return
        try {
            ContextCompat.startForegroundService(context, AlarmService.startIntent(context))
        } catch (e: Exception) {
            // Si el sistema bloquea el FGS desde segundo plano (algunos fabricantes),
            // al menos queda registrada la alarma perdida en logcat.
            Log.e("AlarmReceiver", "No se pudo arrancar AlarmService", e)
            return
        }
        // Reprograma la siguiente ocurrencia ya mismo: si el servicio tarda o el
        // proceso muere, la alarma del día siguiente sigue puesta.
        AlarmScheduler.schedule(context)
    }
}
