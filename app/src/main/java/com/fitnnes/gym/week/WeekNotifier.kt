package com.fitnnes.gym.week

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.fitnnes.gym.R
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.data.Repository
import com.fitnnes.gym.menu.MainActivity
import java.util.Calendar

/** Una alarma por día de la semana que muestra los ejercicios de ese día. */
object WeekNotifier {
    fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        for (day in Calendar.SUNDAY..Calendar.SATURDAY) {
            val pi = PendingIntent.getBroadcast(
                context, 2000 + day,
                Intent(context, WeekReceiver::class.java).putExtra("day", day),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            am.cancel(pi)
            if (!AppPrefs.isWeekNotifyOn(day) || AppPrefs.getWeekIds(day).isEmpty()) continue
            val minutes = AppPrefs.getWeekTime(day)
            val at = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_WEEK, day)
                set(Calendar.HOUR_OF_DAY, minutes / 60)
                set(Calendar.MINUTE, minutes % 60)
                set(Calendar.SECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.WEEK_OF_YEAR, 1)
            }.timeInMillis
            runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
                .onFailure { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
        }
    }

    fun show(context: Context, day: Int) {
        val names = AppPrefs.getWeekIds(day).mapNotNull { Repository.getExercise(it)?.name }
        if (names.isEmpty()) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel("week_plan", "Plan semanal", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val open = PendingIntent.getActivity(
            context, 3000,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_WEEK, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val list = names.joinToString("\n") { "• $it" }
        nm.notify(
            3000,
            NotificationCompat.Builder(context, "week_plan")
                .setSmallIcon(R.drawable.ic_dumbbell)
                .setContentTitle("Tu entrenamiento de hoy (${names.size})")
                .setContentText(names.joinToString(", "))
                .setStyle(NotificationCompat.BigTextStyle().bigText(list))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }
}

class WeekReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WeekNotifier.show(context, intent.getIntExtra("day", 0))
        WeekNotifier.schedule(context)
    }
}
