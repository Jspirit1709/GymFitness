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
 * Usa setExactAndAllowWhileIdle cuando el sistema permite alarmas exactas
 * (permiso SCHEDULE_EXACT_ALARM); si el usuario lo revocó en ajustes, cae a
 * setAndAllowWhileIdle, que puede llegar con hasta ~10-30 min de retraso según
 * el fabricante. La pantalla de ajustes avisa de esto al activar la alarma.
 */
object AlarmScheduler {

    private const val REQUEST_CODE = 1001
    const val ACTION_FIRE = "com.fitnnes.gym.alarm.FIRE"

    fun schedule(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        if (!AppPrefs.alarmEnabled) {
            cancel(context)
            return
        }

        val triggerAt = computeNextTriggerAt()

        // setAlarmClock abre la app sola, por encima del bloqueo, en la
        // lista de ejercicios. No hace falta pulsar nada para entrar.
        val showIntent = PendingIntent.getActivity(
            appContext, 0,
            openWorkoutsIntent(appContext),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val operation = PendingIntent.getActivity(
            appContext, REQUEST_CODE,
            openWorkoutsIntent(appContext),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent), operation)
            return
        } catch (e: Exception) {
            // Fallback: camino clásico por notificación full-screen.
        }

        val pi = firePendingIntent(appContext)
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
        // Cancela ambos caminos: el PendingIntent de activity (setAlarmClock)
        // y el broadcast (fallback por notificación).
        am.cancel(operationPendingIntent(appContext))
        am.cancel(firePendingIntent(appContext))
    }

    private fun operationPendingIntent(context: Context): PendingIntent {
        return PendingIntent.getActivity(
            context, REQUEST_CODE,
            openWorkoutsIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Abre Inicio → Entrenamientos, encima del bloqueo, sin pasos extra. */
    fun openWorkoutsIntent(context: Context): Intent {
        return Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_WORKOUTS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    /**
     * Programa una alarma de prueba que suena en [delaySeconds]. Usa un
     * PendingIntent distinto para no pisar la alarma real programada.
     */
    fun scheduleTest(context: Context, delaySeconds: Int) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(appContext, AlarmReceiver::class.java).setAction(ACTION_FIRE)
        val pi = PendingIntent.getBroadcast(
            appContext, REQUEST_CODE_TEST, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = System.currentTimeMillis() + delaySeconds * 1000L
        // La prueba usa el mismo camino real: setAlarmClock abre los ejercicios.
        val showIntent = PendingIntent.getActivity(
            appContext, 0,
            openWorkoutsIntent(appContext),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val operation = PendingIntent.getActivity(
            appContext, REQUEST_CODE_TEST,
            openWorkoutsIntent(appContext).putExtra(MainActivity.EXTRA_SCHEDULE_TEST, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent), operation)
        } catch (e: Exception) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    private const val REQUEST_CODE_TEST = 1002

    /** Hora configurada en formato 12h con AM/PM (ej. "07:30 a. m."). */
    fun alarmTimeLabel(): String {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, AppPrefs.alarmHour)
            set(Calendar.MINUTE, AppPrefs.alarmMinute)
        }
        return SimpleDateFormat("hh:mm a", Locale.getDefault()).format(cal.time)
    }

    private fun firePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setAction(ACTION_FIRE)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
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
