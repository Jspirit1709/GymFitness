package com.fitnnes.gym.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.menu.MainActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Programa la próxima alarma con AlarmManager.
 *
 * El camino principal es setAlarmClock con un PendingIntent de broadcast:
 * a la hora exacta Android despierta la app, AlarmReceiver arranca el
 * AlarmService (sonido + vibración + cámara) y la notificación full-screen
 * abre AlarmActivity por encima del bloqueo, sin tocar nada.
 *
 * Si setAlarmClock falla se cae a setExactAndAllowWhileIdle (permiso
 * SCHEDULE_EXACT_ALARM) o setAndAllowWhileIdle, que puede llegar con hasta
 * ~10-30 min de retraso según el fabricante.
 */
object AlarmScheduler {

    private const val REQUEST_CODE = 1001
    private const val REQUEST_CODE_TEST = 1002
    const val ACTION_FIRE = "com.fitnnes.gym.alarm.FIRE"

    fun schedule(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        if (!AppPrefs.alarmEnabled) {
            cancel(context)
            return
        }

        val triggerAt = computeNextTriggerAt()

        // El "show intent" es lo que abre el icono de alarma del sistema:
        // al tocarlo entra a la app en la lista de ejercicios.
        val showIntent = PendingIntent.getActivity(
            appContext, 0,
            openWorkoutsIntent(appContext),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // La operación es un BROADCAST a AlarmReceiver: así arranca el
        // AlarmService (sonido + pantalla de alarma). Antes era una activity
        // a MainActivity y por eso "abría" la app sin sonar ni pedir nada.
        val pi = firePendingIntent(appContext)
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent), pi)
            return
        } catch (e: Exception) {
            // Fallback: camino clásico por notificación full-screen.
        }
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (e: SecurityException) {
            // Por si el permiso se revocó entre el check y la llamada.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // Cancela la alarma real y la de prueba: ambas son broadcasts al
        // mismo AlarmReceiver, con request codes distintos.
        am.cancel(firePendingIntent(appContext))
        am.cancel(firePendingIntent(appContext, REQUEST_CODE_TEST))
    }

    /** Abre Inicio → Entrenamientos, encima del bloqueo, sin pasos extra. */
    fun openWorkoutsIntent(context: Context): Intent {
        return Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_WORKOUTS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    /**
     * Programa una alarma de prueba que suena en [delaySeconds]. Usa un
     * PendingIntent de broadcast distinto para no pisar la alarma real; al
     * disparar pasa por el mismo camino: receiver -> servicio -> pantalla.
     */
    fun scheduleTest(context: Context, delaySeconds: Int) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = firePendingIntent(appContext, REQUEST_CODE_TEST)
        val triggerAt = System.currentTimeMillis() + delaySeconds * 1000L
        val showIntent = PendingIntent.getActivity(
            appContext, 0,
            openWorkoutsIntent(appContext),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent), pi)
        } catch (e: Exception) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    /** Hora configurada en formato 12h con AM/PM (ej. "07:30 a. m."). */
    fun alarmTimeLabel(): String {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, AppPrefs.alarmHour)
            set(Calendar.MINUTE, AppPrefs.alarmMinute)
        }
        return SimpleDateFormat("hh:mm a", Locale.getDefault()).format(cal.time)
    }

    private fun firePendingIntent(context: Context, requestCode: Int = REQUEST_CODE): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setAction(ACTION_FIRE)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Calcula el próximo disparo en epoch millis según hora, minuto y días. */
    fun computeNextTriggerAt(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        val mask = AppPrefs.alarmDaysMask
        if (mask == 0) {
            // Todos los días.
            cal.set(Calendar.HOUR_OF_DAY, AppPrefs.alarmHour)
            cal.set(Calendar.MINUTE, AppPrefs.alarmMinute)
            if (cal.timeInMillis <= System.currentTimeMillis()) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
            return cal.timeInMillis
        }

        // mask bit i = lunes..domingo; Calendar.DAY_OF_WEEK: dom=1..sab=7.
        // Índice del día actual en la máscara: lun(2)->0, mar(3)->1, ..., dom(1)->6.
        fun dayIndex(dow: Int) = (dow + 5) % 7

        for (add in 0..7) {
            val candidate = (cal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, add)
                set(Calendar.HOUR_OF_DAY, AppPrefs.alarmHour)
                set(Calendar.MINUTE, AppPrefs.alarmMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val matches = (mask and (1 shl dayIndex(candidate.get(Calendar.DAY_OF_WEEK)))) != 0
            if (matches && candidate.timeInMillis > System.currentTimeMillis()) {
                return candidate.timeInMillis
            }
        }
        // No debería llegar aquí (la máscara siempre tiene al menos un día),
        // pero por seguridad devolvemos mañana a la hora configurada.
        cal.add(Calendar.DAY_OF_YEAR, 1)
        cal.set(Calendar.HOUR_OF_DAY, AppPrefs.alarmHour)
        cal.set(Calendar.MINUTE, AppPrefs.alarmMinute)
        return cal.timeInMillis
    }

    /** Texto tipo "vie 19 dic · 07:00" para mostrar la próxima alarma. */
    fun nextTriggerLabel(context: Context): String {
        val cal = Calendar.getInstance().apply { timeInMillis = computeNextTriggerAt() }
        val date = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(cal.time)
        return "$date · ${alarmTimeLabel()}"
    }
}
