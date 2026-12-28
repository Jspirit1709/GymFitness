package com.fitnnes.gym.unlock

import com.fitnnes.gym.data.AppPrefs
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Horario de bloqueo configurable para cada día de la semana. */
object UnlockSchedule {
    /** [day] es el día en que empezó la franja; [key] su fecha. */
    data class Window(val day: Int, val key: String)

    fun current(): Window? {
        val now = Calendar.getInstance()
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        for (offset in 0 downTo -1) {
            val cal = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offset) }
            val day = cal.get(Calendar.DAY_OF_WEEK)
            if (!AppPrefs.isUnlockDayEnabled(day)) continue
            val start = AppPrefs.getUnlockStart(day)
            val end = AppPrefs.getUnlockEnd(day)
            val inside = if (offset == 0) {
                if (start < end) minute >= start && minute < end else start > end && minute >= start
            } else {
                start > end && minute < end // franja que cruza la medianoche
            }
            if (inside) return Window(day, SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time))
        }
        return null
    }

    fun time(minutes: Int): String {
        val h = minutes / 60
        val hour = if (h % 12 == 0) 12 else h % 12
        val suffix = if (h < 12) "a. m." else "p. m."
        return String.format(Locale.US, "%d:%02d %s", hour, minutes % 60, suffix)
    }

    fun exerciseLabel(name: String, reps: Int): String {
        val one = reps == 1
        return when (name) {
            "SQUAT" -> if (one) "sentadilla" else "sentadillas"
            "SITUP" -> if (one) "abdominal" else "abdominales"
            "LUNGE" -> if (one) "zancada" else "zancadas"
            "JACK" -> if (one) "jumping jack" else "jumping jacks"
            else -> if (one) "flexión" else "flexiones"
        }
    }
}
