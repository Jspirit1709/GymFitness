package com.fitnnes.gym.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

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

    var keepPause: Boolean
        get() = prefs.getBoolean("keep_pause", true)
        set(value) = prefs.edit().putBoolean("keep_pause", value).apply()

    var timerPaused: Boolean
        get() = prefs.getBoolean("timer_paused", false)
        set(value) = prefs.edit().putBoolean("timer_paused", value).apply()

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

    // ---------- Calentamiento con flexiones (cámara) ----------

    /** Flexiones que hay que hacer para cerrar la pantalla de calentamiento. */
    var warmupReps: Int
        get() = prefs.getInt("warmup_reps", 10)
        set(value) = prefs.edit().putInt("warmup_reps", value.coerceIn(1, 200)).apply()

    /** Si está activo, al apagar la alarma se abre el calentamiento antes de la lista de ejercicios. */
    var warmupAfterAlarm: Boolean
        get() = prefs.getBoolean("warmup_after_alarm", false)
        set(value) = prefs.edit().putBoolean("warmup_after_alarm", value).apply()

    /** Cámara usada en el calentamiento: true = frontal, false = trasera. */
    var warmupFrontCamera: Boolean
        get() = prefs.getBoolean("warmup_front_camera", true)
        set(value) = prefs.edit().putBoolean("warmup_front_camera", value).apply()

    // ---------- Rest timers (integración Liftosaur) ----------

    /** Tiempo de descanso por defecto entre series (segundos). */
    var defaultRestTime: Int
        get() = prefs.getInt("default_rest_time", 90)
        set(value) = prefs.edit().putInt("default_rest_time", value.coerceIn(10, 600)).apply()

    /** Si está activo, envía notificación cuando termina el descanso. */
    var restNotificationEnabled: Boolean
        get() = prefs.getBoolean("rest_notification_enabled", true)
        set(value) = prefs.edit().putBoolean("rest_notification_enabled", value).apply()

    // ---------- Calculadora de discos (integración Liftosaur) ----------

    /** Unidad de peso: true = kg, false = lb. */
    var weightUnitIsKg: Boolean
        get() = prefs.getBoolean("weight_unit_kg", true)
        set(value) = prefs.edit().putBoolean("weight_unit_kg", value).apply()

    /** Peso de la barra olímpica (kg o lb según weightUnitIsKg). */
    var barWeight: Float
        get() = prefs.getFloat("bar_weight", if (weightUnitIsKg) 20f else 45f)
        set(value) = prefs.edit().putFloat("bar_weight", value).apply()

    /** Discos disponibles (en kg o lb según weightUnitIsKg), separados por comas. */
    var availablePlates: String
        get() = prefs.getString("available_plates", if (weightUnitIsKg) "1.25,2.5,5,10,15,20,25" else "2.5,5,10,25,35,45") ?: ""
        set(value) = prefs.edit().putString("available_plates", value).apply()

    // ---------- Desbloqueo con ejercicio por día ----------

    fun getUnlockReps(day: Int) = prefs.getInt("unlock_reps_$day", 1)
    fun setUnlockReps(day: Int, v: Int) = prefs.edit().putInt("unlock_reps_$day", v.coerceIn(1, 100)).apply()
    fun isUnlockDayEnabled(day: Int) = prefs.getBoolean("unlock_on_$day", false)
    fun setUnlockDayEnabled(day: Int, v: Boolean) = prefs.edit().putBoolean("unlock_on_$day", v).apply()
    /** Horas en minutos desde medianoche (predeterminado 17:00 a 20:00). */
    fun getUnlockStart(day: Int) = prefs.getInt("unlock_start_$day", 17 * 60)
    fun setUnlockStart(day: Int, v: Int) = prefs.edit().putInt("unlock_start_$day", v).apply()
    fun getUnlockEnd(day: Int) = prefs.getInt("unlock_end_$day", 20 * 60)
    fun setUnlockEnd(day: Int, v: Int) = prefs.edit().putInt("unlock_end_$day", v).apply()

    fun getWeekIds(day: Int): List<String> =
        (prefs.getString("week_ids_$day", "") ?: "").split(",").filter { it.isNotBlank() }
    fun setWeekIds(day: Int, ids: List<String>) = prefs.edit().putString("week_ids_$day", ids.joinToString(",")).apply()
    fun getWeekTime(day: Int) = prefs.getInt("week_time_$day", 17 * 60)
    fun setWeekTime(day: Int, v: Int) = prefs.edit().putInt("week_time_$day", v).apply()
    fun isWeekNotifyOn(day: Int) = prefs.getBoolean("week_on_$day", true)
    fun setWeekNotifyOn(day: Int, v: Boolean) = prefs.edit().putBoolean("week_on_$day", v).apply()

    var unlockEmergencyEnabled: Boolean
        get() = prefs.getBoolean("unlock_emergency", true)
        set(value) = prefs.edit().putBoolean("unlock_emergency", value).apply()

    /** Fecha de la última franja en la que ya se cumplió el ejercicio. */
    var unlockDoneKey: String
        get() = prefs.getString("unlock_done_key", "") ?: ""
        set(value) = prefs.edit().putString("unlock_done_key", value).apply()

    /** Fecha de la franja saltada con la salida de emergencia. */
    var unlockSkipKey: String
        get() = prefs.getString("unlock_skip_key", "") ?: ""
        set(value) = prefs.edit().putString("unlock_skip_key", value).apply()

    /** Ejercicio de desbloqueo para un día (Calendar.SUNDAY..Calendar.SATURDAY). Predeterminado: PUSHUP. */
    fun getUnlockExerciseForDay(dayOfWeek: Int): String {
        return prefs.getString("unlock_ex_day_$dayOfWeek", "PUSHUP") ?: "PUSHUP"
    }

    fun setUnlockExerciseForDay(dayOfWeek: Int, exerciseName: String) {
        prefs.edit().putString("unlock_ex_day_$dayOfWeek", exerciseName).apply()
    }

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

    // ---------- Tiempo activo por día (contador de arriba en el temporizador) ----------

    private const val KEY_ACTIVE_BY_DAY = "active_seconds_by_day"
    private var activeCache: MutableMap<String, Int>? = null
    private var activeUnsaved = 0

    private fun activeMap(): MutableMap<String, Int> {
        activeCache?.let { return it }
        val map = LinkedHashMap<String, Int>()
        val json = prefs.getString(KEY_ACTIVE_BY_DAY, null)
        if (!json.isNullOrBlank()) {
            runCatching {
                val type = object : TypeToken<Map<String, Int>>() {}.type
                Gson().fromJson<Map<String, Int>>(json, type)?.let { map.putAll(it) }
            }
        }
        activeCache = map
        return map
    }

    private fun saveActive() {
        prefs.edit().putString(KEY_ACTIVE_BY_DAY, Gson().toJson(activeMap())).apply()
        activeUnsaved = 0
    }

    /** Segundos de entrenamiento acumulados hoy (se reinicia solo al cambiar de día). */
    val todayActiveSeconds: Int
        get() = activeMap()[dayKey(0)] ?: 0

    var motionPause: Boolean
        get() = prefs.getBoolean("day_clock_motion", true)
        set(value) = prefs.edit().putBoolean("day_clock_motion", value).apply()

    var motionWaitSeconds: Int
        get() = prefs.getInt("day_clock_wait", 5)
        set(value) = prefs.edit().putInt("day_clock_wait", value.coerceIn(3, 300)).apply()

    /** Segundos acumulados en el día "yyyy-MM-dd". */
    fun activeSecondsOf(dayKey: String): Int = activeMap()[dayKey] ?: 0

    /** Suma los segundos de todos los días entre [startMillis] (incluido) y [endMillis] (excluido). */
    fun activeSecondsBetween(startMillis: Long, endMillis: Long): Int {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = startMillis
        var total = 0
        while (cal.timeInMillis < endMillis) {
            total += activeSecondsOf(fmt.format(cal.time))
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return total
    }

    /** Llamado cada segundo mientras el entrenamiento corre. Guarda en disco cada 5 s. */
    fun addTodayActiveSecond() {
        val map = activeMap()
        val key = dayKey(0)
        map[key] = (map[key] ?: 0) + 1
        activeUnsaved++
        if (activeUnsaved >= 5) saveActive()
    }

    /** Fuerza guardar lo pendiente (al pausar, cancelar o cerrar el servicio). */
    fun flushActive() {
        if (activeUnsaved > 0) saveActive()
    }

    /** Pone en cero el contador de hoy para que vuelva a contar desde el principio. */
    fun resetTodayActiveSeconds() {
        val map = activeMap()
        map.remove(dayKey(0))
        saveActive()
    }

    // ---------- Copia de seguridad de todos los ajustes ----------

    /** Todos los ajustes guardados (clave -> tipo y valor) para incluirlos en la exportación. */
    fun snapshot(): Map<String, ImportSettingDto> {
        val out = LinkedHashMap<String, ImportSettingDto>()
        for ((key, v) in prefs.all) {
            when (v) {
                is Boolean -> out[key] = ImportSettingDto("bool", v.toString())
                is Int -> out[key] = ImportSettingDto("int", v.toString())
                is Long -> out[key] = ImportSettingDto("long", v.toString())
                is Float -> out[key] = ImportSettingDto("float", v.toString())
                is String -> out[key] = ImportSettingDto("string", v)
                else -> Unit
            }
        }
        return out
    }

    /** Aplica los ajustes de una copia. Devuelve cuántos se restauraron. */
    fun restore(settings: Map<String, ImportSettingDto>): Int {
        if (settings.isEmpty()) return 0
        val ed = prefs.edit()
        var n = 0
        for ((key, s) in settings) {
            if (key == KEY_ACTIVE_BY_DAY) {
                // El tiempo activo por día se combina (gana el mayor de cada día), no se pisa.
                runCatching {
                    val type = object : TypeToken<Map<String, Int>>() {}.type
                    val incoming = Gson().fromJson<Map<String, Int>>(s.value, type) ?: emptyMap()
                    val map = activeMap()
                    for ((day, secs) in incoming) {
                        if (secs > (map[day] ?: 0)) map[day] = secs
                    }
                    ed.putString(KEY_ACTIVE_BY_DAY, Gson().toJson(map))
                    n++
                }
                continue
            }
            when (s.type) {
                "bool" -> s.value.toBooleanStrictOrNull()?.let { ed.putBoolean(key, it); n++ }
                "int" -> s.value.toIntOrNull()?.let { ed.putInt(key, it); n++ }
                "long" -> s.value.toLongOrNull()?.let { ed.putLong(key, it); n++ }
                "float" -> s.value.toFloatOrNull()?.let { ed.putFloat(key, it); n++ }
                "string" -> { ed.putString(key, s.value); n++ }
            }
        }
        ed.apply()
        return n
    }

    private fun dayKey(dayOffset: Int): String {
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, dayOffset)
        return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(cal.time)
    }
}
