package com.fitnnes.gym.unlock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.fitnnes.gym.data.AppPrefs
import java.util.Calendar

/**
 * Programa alarmas para el desbloqueo por día.
 * Abre automáticamente el overlay de desbloqueo a la hora configurada para cada día.
 */
object UnlockScheduler {

    private const val REQUEST_CODE = 2001
    const val ACTION_START_WINDOW = "com.fitnnes.gym.unlock.START_WINDOW"

    fun schedule(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        // Cancelar alarmas anteriores
        cancel(context)

        // Programar alarmas para cada día de la semana que tenga desbloqueo activado
        for (day in Calendar.MONDAY..Calendar.SATURDAY) {
            if (!AppPrefs.isUnlockDayEnabled(day)) continue

            val startMinutes = AppPrefs.getUnlockStart(day)
            val triggerAt = computeNextTriggerForDay(day, startMinutes)

            if (triggerAt > 0) {
                val pi = pendingIntentForDay(appContext, day)
                try {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                } catch (e: SecurityException) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            }
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        for (day in Calendar.MONDAY..Calendar.SATURDAY) {
            am.cancel(pendingIntentForDay(appContext, day))
        }
    }

    private fun pendingIntentForDay(context: Context, day: Int): PendingIntent {
        val intent = Intent(context, UnlockReceiver::class.java)
            .setAction(ACTION_START_WINDOW)
            .putExtra("day", day)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE + day,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun computeNextTriggerForDay(day: Int, startMinutes: Int): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        val hour = startMinutes / 60
        val minute = startMinutes % 60

        // Calcular la próxima ocurrencia de este día de la semana
        val currentDay = cal.get(Calendar.DAY_OF_WEEK)
        val daysToAdd = when {
            day > currentDay -> day - currentDay
            day < currentDay -> 7 - (currentDay - day)
            else -> {
                // Mismo día: verificar si ya pasó la hora
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, minute)
                if (cal.timeInMillis > System.currentTimeMillis()) {
                    0
                } else {
                    7
                }
            }
        }

        cal.add(Calendar.DAY_OF_YEAR, daysToAdd)
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)

        return cal.timeInMillis
    }
}
