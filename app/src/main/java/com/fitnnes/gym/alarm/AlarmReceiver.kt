package com.fitnnes.gym.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Camino de reserva si setAlarmClock no puede lanzar la activity.
 * Abre la app directo en los ejercicios, sin pedir un toque.
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_FIRE) return
        try {
            context.startActivity(AlarmScheduler.openWorkoutsIntent(context))
        } catch (e: Exception) {
            Log.e("AlarmReceiver", "No se pudo abrir la app sola", e)
            return
        }
        AlarmScheduler.schedule(context)
    }
}
