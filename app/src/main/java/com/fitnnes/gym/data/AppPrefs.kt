package com.fitnnes.gym.data

import android.content.Context
import android.content.SharedPreferences

/** Ajustes globales de la app (pantalla Ajustes). */
object AppPrefs {
    private const val PREFS = "gymfitness_settings"

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    var soundEnabled: Boolean
        get() = prefs.getBoolean("sound_enabled", true)
        set(value) = prefs.edit().putBoolean("sound_enabled", value).apply()

    var vibrationEnabled: Boolean
        get() = prefs.getBoolean("vibration_enabled", true)
        set(value) = prefs.edit().putBoolean("vibration_enabled", value).apply()

    var voiceAssistantEnabled: Boolean
        get() = prefs.getBoolean("voice_enabled", false)
        set(value) = prefs.edit().putBoolean("voice_enabled", value).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", true)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    /**
     * Si está activado, al terminar el tiempo de una fase el temporizador se pausa solo
     * (en vez de avanzar automáticamente al siguiente ejercicio). Hay que pulsar play
     * para continuar.
     */
    var pauseAtPhaseEnd: Boolean
        get() = prefs.getBoolean("pause_at_phase_end", false)
        set(value) = prefs.edit().putBoolean("pause_at_phase_end", value).apply()

    var caloriesPerMinute: Float
        get() = prefs.getFloat("kcal_per_min", 6.5f)
        set(value) = prefs.edit().putFloat("kcal_per_min", value).apply()

    /** Modo oscuro de la app (independiente del tema del sistema). */
    var darkModeEnabled: Boolean
        get() = prefs.getBoolean("dark_mode_enabled", false)
        set(value) = prefs.edit().putBoolean("dark_mode_enabled", value).apply()

    // ---------- Alarma de levantarse ----------

    var alarmEnabled: Boolean
        get() = prefs.getBoolean("alarm_enabled", false)
        set(value) = prefs.edit().putBoolean("alarm_enabled", value).apply()

    var alarmHour: Int
        get() = prefs.getInt("alarm_hour", 7)
        set(value) = prefs.edit().putInt("alarm_hour", value).apply()

    var alarmMinute: Int
        get() = prefs.getInt("alarm_minute", 0)
        set(value) = prefs.edit().putInt("alarm_minute", value).apply()

    /** Bitmask de días: bit 0 = lunes … bit 6 = domingo. 0 = todos los días. */
    var alarmDaysMask: Int
        get() = prefs.getInt("alarm_days_mask", 0)
        set(value) = prefs.edit().putInt("alarm_days_mask", value).apply()

    /** Si está activo, la alarma exige movimiento sostenido delante de la cámara. */
    var alarmMotionEnabled: Boolean
        get() = prefs.getBoolean("alarm_motion_enabled", true)
        set(value) = prefs.edit().putBoolean("alarm_motion_enabled", value).apply()

    /** Segundos de movimiento continuo necesarios para dar la alarma por satisfecha. */
    var alarmMotionSeconds: Int
        get() = prefs.getInt("alarm_motion_seconds", 5)
        set(value) = prefs.edit().putInt("alarm_motion_seconds", value).apply()

    /** Segundos que hay que mantener pulsado el botón para apagar la alarma a mano. */
    var alarmHoldSeconds: Int
        get() = prefs.getInt("alarm_hold_seconds", 10)
        set(value) = prefs.edit().putInt("alarm_hold_seconds", value).apply()

    /** Fija la pantalla (lock task) mientras suena la alarma. */
    var alarmKiosk: Boolean
        get() = prefs.getBoolean("alarm_kiosk", false)
        set(value) = prefs.edit().putBoolean("alarm_kiosk", value).apply()

    /** Frase de compromiso previo que se muestra al sonar la alarma. */
    var alarmPrecommitment: String
        get() = prefs.getString("alarm_precommitment", "") ?: ""
        set(value) = prefs.edit().putString("alarm_precommitment", value).apply()

    var alarmStreak: Int
        get() = prefs.getInt("alarm_streak", 0)
        set(value) = prefs.edit().putInt("alarm_streak", value).apply()

    /** Clave "yyyy-MM-dd" del último día en que la alarma se dio por cumplida. */
    var lastAlarmDoneKey: String
        get() = prefs.getString("last_alarm_done_key", "") ?: ""
        set(value) = prefs.edit().putString("last_alarm_done_key", value).apply()

    /** Total de alarmas cumplidas (para estadísticas futuras). */
    var alarmTotalDone: Int
        get() = prefs.getInt("alarm_total_done", 0)
        set(value) = prefs.edit().putInt("alarm_total_done", value).apply()

    /** Mini preview de cámara en la esquina mientras se usa la app. */
    var cornerCameraEnabled: Boolean
        get() = prefs.getBoolean("corner_camera_enabled", true)
        set(value) = prefs.edit().putBoolean("corner_camera_enabled", value).apply()

    /**
     * Marca la alarma del día como cumplida y actualiza la racha:
     * si ayer también se cumplió, la racha sube; si no, vuelve a 1.
     */
    fun markAlarmDone() {
        val today = dayKey(0)
        if (lastAlarmDoneKey == today) return
        alarmStreak = if (lastAlarmDoneKey == dayKey(-1)) alarmStreak + 1 else 1
        lastAlarmDoneKey = today
        alarmTotalDone = alarmTotalDone + 1
    }

    private fun dayKey(dayOffset: Int): String {
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, dayOffset)
        return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(cal.time)
    }
}
