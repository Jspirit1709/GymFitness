package com.fitnnes.gym.settings

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.fitnnes.gym.R
import com.fitnnes.gym.alarm.AlarmScheduler
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.data.Repository
import com.fitnnes.gym.menu.MainActivity
import com.fitnnes.gym.unlock.GymDeviceAdminReceiver
import com.google.android.material.chip.Chip
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    /** Bits 0..6 = lunes..domingo. La máscara 0 guardada también significa todos. */
    private val ALL_DAYS_MASK = 0b1111111

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val json = readWorkoutJson(uri)
            Repository.importWorkoutsJson(json)
        }.onSuccess { summary ->
            Toast.makeText(
                requireContext(),
                getString(
                    R.string.import_summary,
                    summary.exercises, summary.plans, summary.sessions,
                    summary.manualDays, summary.settings
                ),
                Toast.LENGTH_LONG
            ).show()
            if (summary.settings > 0) applyImportedSettings()
        }.onFailure { e ->
            // Punto 6: ya no tragamos la excepción real, queda en logcat y en el Toast.
            Log.e("SettingsFragment", "Error al importar entrenamientos", e)
            val detail = e.message
            val msg = if (!detail.isNullOrBlank()) {
                "${getString(R.string.import_error)}: $detail"
            } else {
                getString(R.string.import_error)
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Punto 1: lee el archivo elegido por el usuario y devuelve el JSON de entrenamientos
     * como texto. Soporta tanto un .json/texto plano directo como un .zip -sin importar el
     * nombre o extensión del archivo que Android le puso al compartirlo (ej. "algo.itwo")-
     * que contenga el JSON adentro. Detectamos el zip por su firma de bytes (PK\x03\x04),
     * no por el mime-type ni la extensión, porque ninguno de los dos es confiable acá.
     */
    private fun readWorkoutJson(uri: Uri): String {
        val context = requireContext()
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("No se pudo abrir el archivo")

        val isZip = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()

        if (!isZip) {
            return bytes.toString(Charsets.UTF_8)
        }

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val text = zis.readBytes().toString(Charsets.UTF_8)
                    if (looksLikeWorkoutJson(text)) {
                        return text
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        throw IllegalStateException("El .zip no contiene un JSON de entrenamientos válido")
    }

    /** Después de restaurar los ajustes: tema, alarma y pantalla de ajustes al día. */
    private fun applyImportedSettings() {
        AppCompatDelegate.setDefaultNightMode(
            if (AppPrefs.darkModeEnabled) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )
        runCatching {
            if (AppPrefs.alarmEnabled) AlarmScheduler.schedule(requireContext())
            else AlarmScheduler.cancel(requireContext())
        }.onFailure { Log.e("SettingsFragment", "No se pudo reprogramar la alarma", it) }
        requireActivity().recreate()
    }

    private fun looksLikeWorkoutJson(text: String): Boolean {
        val trimmed = text.trimStart()
        return trimmed.startsWith("{") && trimmed.contains("\"exercises\"")
    }

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val json = Repository.exportWorkoutsJson()
            requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray())
            } ?: throw IllegalStateException("No se pudo escribir el archivo")
        }.onSuccess {
            Toast.makeText(requireContext(), R.string.export_success, Toast.LENGTH_SHORT).show()
        }.onFailure { e ->
            Log.e("SettingsFragment", "Error al exportar entrenamientos", e)
            Toast.makeText(requireContext(), "No se pudo exportar: ${e.javaClass.simpleName}: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(
                    requireContext(),
                    R.string.alarm_camera_permission_toast,
                    Toast.LENGTH_LONG
                ).show()
            }
            view?.findViewById<TextView>(R.id.tvAlarmPermissionsStatus)
                ?.let { refreshAlarmPermissionsStatus(it) }
            (activity as? MainActivity)?.refreshCornerCamera()
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                openNotificationSettings()
            }
            view?.findViewById<TextView>(R.id.tvAlarmPermissionsStatus)
                ?.let { refreshAlarmPermissionsStatus(it) }
        }

    private fun addMotionSwitch(view: View) {
        val row = view.findViewById<View>(R.id.switchCornerCamera).parent as View
        val card = row.parent as ViewGroup
        val pad = (16 * resources.displayMetrics.density).toInt()
        card.addView(SwitchCompat(requireContext()).apply {
            text = "Pausar reloj \"Hoy\" sin movimiento"
            setTextColor(requireContext().getColor(R.color.text_primary))
            setPadding(pad, pad, pad, pad)
            isChecked = AppPrefs.motionPause
            setOnCheckedChangeListener { _, on -> AppPrefs.motionPause = on }
        }, card.indexOfChild(row) + 1)

        val options = listOf(3, 5, 10, 15, 30, 60, 120)
        fun label() = "Tiempo de espera: ${AppPrefs.motionWaitSeconds} s (toca para cambiar)"
        card.addView(android.widget.TextView(requireContext()).apply {
            text = label()
            textSize = 16f
            setTextColor(requireContext().getColor(R.color.text_primary))
            setPadding(pad, pad, pad, pad)
            setOnClickListener {
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle("Pausar después de")
                    .setItems(options.map { "$it segundos" }.toTypedArray()) { _, i ->
                        AppPrefs.motionWaitSeconds = options[i]
                        text = label()
                    }.show()
            }
        }, card.indexOfChild(row) + 2)
    }

    /** Oculta la antigua "Abrir la app sola" y deja solo los permisos. */
    private fun hideAlarmOptions(view: View) {
        val card = view.findViewById<View>(R.id.rowBatteryOptimization).parent as ViewGroup
        val firstKept = card.indexOfChild(view.findViewById(R.id.rowBatteryOptimization))
        for (i in 0 until firstKept) card.getChildAt(i).visibility = View.GONE
        val test = card.indexOfChild(view.findViewById(R.id.btnTestAlarm))
        card.getChildAt(test).visibility = View.GONE
        card.getChildAt(test - 1).visibility = View.GONE
        val page = card.parent as ViewGroup
        (page.getChildAt(page.indexOfChild(card) - 1) as? android.widget.TextView)?.text = "Permisos"
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        hideAlarmOptions(view)
        addMotionSwitch(view)

        val switchSound = view.findViewById<SwitchCompat>(R.id.switchSound)
        val switchVibration = view.findViewById<SwitchCompat>(R.id.switchVibration)
        val switchVoice = view.findViewById<SwitchCompat>(R.id.switchVoice)
        val switchKeepScreenOn = view.findViewById<SwitchCompat>(R.id.switchKeepScreenOn)
        val switchPauseAtPhaseEnd = view.findViewById<SwitchCompat>(R.id.switchPauseAtPhaseEnd)
        val switchDarkMode = view.findViewById<SwitchCompat>(R.id.switchDarkMode)
        val etCaloriesPerMinute = view.findViewById<EditText>(R.id.etCaloriesPerMinute)
        val btnSave = view.findViewById<TextView>(R.id.btnSaveSettings)
        val rowImport = view.findViewById<TextView>(R.id.rowImportWorkouts)
        val rowExport = view.findViewById<TextView>(R.id.rowExportWorkouts)

        // ---------- Alarma ----------
        val switchAlarm = view.findViewById<SwitchCompat>(R.id.switchAlarm)
        val tvAlarmTime = view.findViewById<TextView>(R.id.tvAlarmTime)
        val chipDays = view.findViewById<ViewGroup>(R.id.chipDays)
        val switchAlarmMotion = view.findViewById<SwitchCompat>(R.id.switchAlarmMotion)
        val etAlarmMotionSeconds = view.findViewById<EditText>(R.id.etAlarmMotionSeconds)
        val switchAlarmKiosk = view.findViewById<SwitchCompat>(R.id.switchAlarmKiosk)
        val etAlarmPrecommitment = view.findViewById<EditText>(R.id.etAlarmPrecommitment)
        val tvAlarmStatus = view.findViewById<TextView>(R.id.tvAlarmStatus)
        val rowBatteryOpt = view.findViewById<TextView>(R.id.rowBatteryOptimization)
        val rowUsageAccess = view.findViewById<TextView>(R.id.rowUsageAccess)
        val rowDndAccess = view.findViewById<TextView>(R.id.rowDndAccess)
        val tvAlarmPermissionsStatus = view.findViewById<TextView>(R.id.tvAlarmPermissionsStatus)
        val switchCornerCamera = view.findViewById<SwitchCompat>(R.id.switchCornerCamera)
        val btnTestAlarm = view.findViewById<TextView>(R.id.btnTestAlarm)

        fun refreshAlarmUi() {
            tvAlarmTime.text = AlarmScheduler.alarmTimeLabel()
            tvAlarmStatus.text = if (AppPrefs.alarmEnabled) {
                getString(R.string.alarm_status_next, AlarmScheduler.nextTriggerLabel(requireContext())) +
                    "  ·  " + getString(R.string.alarm_streak, AppPrefs.alarmStreak)
            } else {
                getString(R.string.alarm_status_off)
            }
        }

        switchAlarm.isChecked = AppPrefs.alarmEnabled
        switchAlarm.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.alarmEnabled = isChecked
            if (isChecked) {
                ensureAutoOpenPermissions()
                AlarmScheduler.schedule(requireContext())
            } else {
                AlarmScheduler.cancel(requireContext())
            }
            refreshAlarmUi()
        }

        tvAlarmTime.setOnClickListener {
            TimePickerDialog(
                requireContext(),
                { _, hour, minute ->
                    AppPrefs.alarmHour = hour
                    AppPrefs.alarmMinute = minute
                    AlarmScheduler.schedule(requireContext())
                    refreshAlarmUi()
                },
                AppPrefs.alarmHour,
                AppPrefs.alarmMinute,
                false // formato 12h con AM/PM
            ).show()
        }

        // Chips de días: índice 0..6 = lunes..domingo (mismo orden que alarmDaysMask).
        // La máscara guardada en 0 significa "todos los días". Hay que expandirla a
        // los 7 bits antes de quitar uno: si no, desmarcar un día da 0 otra vez y
        // el chip se vuelve a marcar solo.
        val dayChips = (0 until chipDays.childCount)
            .mapNotNull { chipDays.getChildAt(it) as? Chip }
        val initialMask = AppPrefs.alarmDaysMask
        dayChips.forEachIndexed { index, chip ->
            chip.isCheckable = true
            chip.isChecked = initialMask == 0 || (initialMask and (1 shl index)) != 0
            chip.setOnCheckedChangeListener { _, isChecked ->
                var mask = AppPrefs.alarmDaysMask
                if (mask == 0) mask = ALL_DAYS_MASK
                mask = if (isChecked) mask or (1 shl index) else mask and (1 shl index).inv()
                if (mask == 0) {
                    chip.isChecked = true
                    return@setOnCheckedChangeListener
                }
                AppPrefs.alarmDaysMask = mask
                AlarmScheduler.schedule(requireContext())
                refreshAlarmUi()
            }
        }

        switchAlarmMotion.isChecked = AppPrefs.alarmMotionEnabled
        switchAlarmMotion.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.alarmMotionEnabled = isChecked
            if (isChecked) requestCameraIfNeeded()
        }

        switchAlarmKiosk.isChecked = AppPrefs.alarmKiosk
        switchAlarmKiosk.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.alarmKiosk = isChecked
        }

        etAlarmMotionSeconds.setText(AppPrefs.alarmMotionSeconds.toString())
        etAlarmPrecommitment.setText(AppPrefs.alarmPrecommitment)

        rowBatteryOpt.setOnClickListener { openBatterySettings() }
        rowUsageAccess.setOnClickListener { openUsageSettings() }
        rowDndAccess.setOnClickListener { openDndSettings() }
        view.findViewById<TextView>(R.id.rowNotifications).setOnClickListener {
            openNotificationSettings()
        }
        view.findViewById<TextView>(R.id.rowFullScreen).setOnClickListener {
            openFullScreenSettings()
        }
        view.findViewById<TextView>(R.id.rowOverlay).setOnClickListener {
            openOverlaySettings()
        }
        view.findViewById<TextView>(R.id.rowAppSettings).setOnClickListener {
            openThisAppSettings()
        }

        switchCornerCamera.isChecked = AppPrefs.cornerCameraEnabled
        switchCornerCamera.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.cornerCameraEnabled = isChecked
            if (isChecked) requestCameraIfNeeded()
            (activity as? MainActivity)?.refreshCornerCamera()
        }

        btnTestAlarm.setOnClickListener {
            AlarmScheduler.scheduleTest(requireContext(), 15)
            Toast.makeText(
                requireContext(),
                R.string.alarm_test_scheduled,
                Toast.LENGTH_LONG
            ).show()
        }

        refreshAlarmUi()
        refreshAlarmPermissionsStatus(tvAlarmPermissionsStatus)

        switchSound.isChecked = AppPrefs.soundEnabled
        switchVibration.isChecked = AppPrefs.vibrationEnabled
        switchVoice.isChecked = AppPrefs.voiceAssistantEnabled
        switchKeepScreenOn.isChecked = AppPrefs.keepScreenOn
        switchPauseAtPhaseEnd.isChecked = AppPrefs.keepPause
        switchDarkMode.isChecked = AppPrefs.darkModeEnabled
        etCaloriesPerMinute.setText(formatCalories(AppPrefs.caloriesPerMinute))

        switchSound.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.soundEnabled = isChecked
        }
        switchVibration.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.vibrationEnabled = isChecked
        }
        switchVoice.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.voiceAssistantEnabled = isChecked
        }
        switchKeepScreenOn.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.keepScreenOn = isChecked
        }
        switchPauseAtPhaseEnd.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.keepPause = isChecked
        }
        switchDarkMode.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.darkModeEnabled = isChecked
            AppCompatDelegate.setDefaultNightMode(
                if (isChecked) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
            requireActivity().recreate()
        }

        rowImport.setOnClickListener {
            importLauncher.launch(arrayOf("application/json", "application/zip", "text/plain", "*/*"))
        }
        rowExport.setOnClickListener {
            exportLauncher.launch("gymfitness_respaldo_completo.json")
        }
        view.findViewById<TextView>(R.id.rowResetDayTimer).setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(R.string.reset_day_title)
                .setMessage(R.string.reset_day_message)
                .setPositiveButton(R.string.reset_day_confirm) { _, _ ->
                    AppPrefs.resetTodayActiveSeconds()
                    Toast.makeText(requireContext(), R.string.reset_day_done, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        val etWarmupReps = view.findViewById<EditText>(R.id.etWarmupReps)
        val switchWarmupAfterAlarm = view.findViewById<SwitchCompat>(R.id.switchWarmupAfterAlarm)
        val rowUnlockByDay = view.findViewById<View>(R.id.rowUnlockByDay)
        etWarmupReps.setText(AppPrefs.warmupReps.toString())
        switchWarmupAfterAlarm.isChecked = AppPrefs.warmupAfterAlarm
        switchWarmupAfterAlarm.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.warmupAfterAlarm = isChecked
        }
        rowUnlockByDay.setOnClickListener { showUnlockByDayDialog() }

        btnSave.setOnClickListener {
            etWarmupReps.text.toString().toIntOrNull()?.let { AppPrefs.warmupReps = it }
            val kcal = etCaloriesPerMinute.text.toString().toFloatOrNull()
            if (kcal == null || kcal <= 0f) {
                etCaloriesPerMinute.error = getString(R.string.invalid_number)
                return@setOnClickListener
            }
            AppPrefs.caloriesPerMinute = kcal

            val motionSeconds = etAlarmMotionSeconds.text.toString().toIntOrNull()
            if (motionSeconds != null && motionSeconds in 1..120) {
                AppPrefs.alarmMotionSeconds = motionSeconds
            }
            AppPrefs.alarmPrecommitment = etAlarmPrecommitment.text.toString().trim()

            Toast.makeText(requireContext(), R.string.save, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        val root = view ?: return
        // La cámara de la esquina también se cambia desde el temporizador.
        val corner = root.findViewById<SwitchCompat>(R.id.switchCornerCamera)
        if (corner.isChecked != AppPrefs.cornerCameraEnabled) {
            corner.setOnCheckedChangeListener(null)
            corner.isChecked = AppPrefs.cornerCameraEnabled
            corner.setOnCheckedChangeListener { _, isChecked ->
                AppPrefs.cornerCameraEnabled = isChecked
                if (isChecked) requestCameraIfNeeded()
                (activity as? MainActivity)?.refreshCornerCamera()
            }
        }
        (activity as? MainActivity)?.refreshCornerCamera()
        root.findViewById<TextView>(R.id.tvAlarmTime)?.text = AlarmScheduler.alarmTimeLabel()
        root.findViewById<TextView>(R.id.tvAlarmPermissionsStatus)
            ?.let { refreshAlarmPermissionsStatus(it) }
    }

    override fun onPause() {
        persistTextFields()
        super.onPause()
    }

    /** Calorías, segundos y frase se guardan aunque no pulses Guardar. */
    private fun persistTextFields() {
        val root = view ?: return
        val kcal = root.findViewById<EditText>(R.id.etCaloriesPerMinute)
            .text.toString().toFloatOrNull()
        if (kcal != null && kcal > 0f) AppPrefs.caloriesPerMinute = kcal
        val motion = root.findViewById<EditText>(R.id.etAlarmMotionSeconds)
            .text.toString().toIntOrNull()
        if (motion != null && motion in 1..120) AppPrefs.alarmMotionSeconds = motion
        AppPrefs.alarmPrecommitment = root.findViewById<EditText>(R.id.etAlarmPrecommitment)
            .text.toString().trim()
    }

    private fun requestCameraIfNeeded() {
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) return
        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun refreshAlarmPermissionsStatus(tv: TextView) {
        val ctx = requireContext()
        val yes = getString(R.string.alarm_perm_yes)
        val no = getString(R.string.alarm_perm_no)
        tv.text = getString(
            R.string.alarm_perm_status,
            if (isIgnoringBatteryOptimizations(ctx)) yes else no,
            if (hasUsageAccess(ctx)) yes else no,
            if (hasDndAccess(ctx)) yes else no,
            if (canExactAlarm(ctx)) yes else no,
            if (hasNotifications(ctx)) yes else no,
            if (canShowOverLock(ctx)) yes else no,
            if (hasCamera(ctx)) yes else no,
            if (hasOverlay(ctx)) yes else no
        )
    }

    private fun isIgnoringBatteryOptimizations(ctx: Context): Boolean {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    private fun hasUsageAccess(ctx: Context): Boolean {
        return try {
            val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                ctx.packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }

    private fun hasDndAccess(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    private fun canExactAlarm(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return am.canScheduleExactAlarms()
    }

    private fun hasNotifications(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun canShowOverLock(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        return nm.canUseFullScreenIntent()
    }

    private fun hasCamera(ctx: Context): Boolean {
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun hasOverlay(ctx: Context): Boolean {
        return Settings.canDrawOverlays(ctx)
    }

    /**
     * Pide, de uno en uno, lo que hace falta para que la app se abra sola.
     * Cada pantalla es la de esta app, no una lista genérica donde no aparece.
     */
    private fun ensureAutoOpenPermissions() {
        val ctx = requireContext()
        if (!hasNotifications(ctx)) {
            if (Build.VERSION.SDK_INT >= 33) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                openNotificationSettings()
            }
            return
        }
        if (!canExactAlarm(ctx)) {
            openExactAlarmSettings()
            return
        }
        if (!canShowOverLock(ctx)) {
            openFullScreenSettings()
            return
        }
        if (!hasOverlay(ctx)) {
            openOverlaySettings()
            return
        }
        if (!isIgnoringBatteryOptimizations(ctx)) {
            openBatterySettings()
            return
        }
        if (!isDeviceAdminActive(ctx)) {
            openDeviceAdminSettings()
        }
    }

    private val unlockDays = listOf(
        2 to "Lunes", 3 to "Martes", 4 to "Miércoles", 5 to "Jueves",
        6 to "Viernes", 7 to "Sábado", 1 to "Domingo"
    )
    private val unlockExercises = listOf(
        "PUSHUP" to "Flexiones", "SQUAT" to "Sentadillas", "SITUP" to "Abdominales",
        "LUNGE" to "Zancadas", "JACK" to "Jumping Jacks"
    )

    private fun showUnlockByDayDialog() {
        requestCameraIfNeeded()
        if (!hasOverlay(requireContext())) {
            Toast.makeText(requireContext(), "Activa \"Mostrar sobre otras apps\" para que se abra sola", Toast.LENGTH_LONG).show()
            openOverlaySettings()
            return
        }
        val labels = unlockDays.map { (d, name) ->
            if (!AppPrefs.isUnlockDayEnabled(d)) "$name: desactivado" else {
                val ex = com.fitnnes.gym.unlock.UnlockSchedule.exerciseLabel(AppPrefs.getUnlockExerciseForDay(d), AppPrefs.getUnlockReps(d))
                "$name: ${clock(AppPrefs.getUnlockStart(d))}-${clock(AppPrefs.getUnlockEnd(d))}, ${AppPrefs.getUnlockReps(d)} $ex"
            }
        }.toTypedArray()
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle("Horario por día")
            .setItems(labels) { _, i -> showUnlockDay(unlockDays[i].first, unlockDays[i].second) }
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton("Poner para todos") { _, _ -> setupAllDays() }
            .setNegativeButton("Emergencia: " + if (AppPrefs.unlockEmergencyEnabled) "SÍ" else "NO") { _, _ ->
                AppPrefs.unlockEmergencyEnabled = !AppPrefs.unlockEmergencyEnabled
                showUnlockByDayDialog()
            }
            .show()
    }

    /** Asistente: inicio, fin, ejercicio y cantidad para los 7 días. */
    private fun setupAllDays() {
        fun toast(t: String) = Toast.makeText(requireContext(), t, Toast.LENGTH_SHORT).show()
        toast("Hora de INICIO")
        pickTime(17 * 60) { start ->
            toast("Hora de FIN")
            pickTime(20 * 60) { end ->
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle("Ejercicio para desbloquear")
                    .setItems(unlockExercises.map { it.second }.toTypedArray()) { _, e ->
                        androidx.appcompat.app.AlertDialog.Builder(requireContext())
                            .setTitle("Cantidad")
                            .setItems((1..100).map { it.toString() }.toTypedArray()) { _, n ->
                                unlockDays.forEach { (d, _) ->
                                    AppPrefs.setUnlockDayEnabled(d, true)
                                    AppPrefs.setUnlockStart(d, start)
                                    AppPrefs.setUnlockEnd(d, end)
                                    AppPrefs.setUnlockExerciseForDay(d, unlockExercises[e].first)
                                    AppPrefs.setUnlockReps(d, n + 1)
                                }
                                AppPrefs.unlockDoneKey = ""
                                AppPrefs.unlockSkipKey = ""
                                com.fitnnes.gym.unlock.UnlockScheduler.schedule(requireContext())
                                showUnlockByDayDialog()
                            }.show()
                    }.show()
            }
        }
    }

    private fun clock(m: Int) = com.fitnnes.gym.unlock.UnlockSchedule.time(m)

    private fun showUnlockDay(d: Int, name: String) {
        val on = AppPrefs.isUnlockDayEnabled(d)
        val items = arrayOf(
            if (on) "Desactivar este día" else "Activar este día",
            "Empieza: ${clock(AppPrefs.getUnlockStart(d))}",
            "Termina: ${clock(AppPrefs.getUnlockEnd(d))}",
            "Ejercicio: " + unlockExercises.first { it.first == AppPrefs.getUnlockExerciseForDay(d) }.second,
            "Repeticiones: ${AppPrefs.getUnlockReps(d)}",
            "Copiar a todos los días"
        )
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(name)
            .setItems(items) { _, i ->
                val again = { showUnlockDay(d, name) }
                when (i) {
                    0 -> { AppPrefs.setUnlockDayEnabled(d, !on); com.fitnnes.gym.unlock.UnlockScheduler.schedule(requireContext()); again() }
                    1 -> pickTime(AppPrefs.getUnlockStart(d)) { AppPrefs.setUnlockStart(d, it); com.fitnnes.gym.unlock.UnlockScheduler.schedule(requireContext()); again() }
                    2 -> pickTime(AppPrefs.getUnlockEnd(d)) { AppPrefs.setUnlockEnd(d, it); com.fitnnes.gym.unlock.UnlockScheduler.schedule(requireContext()); again() }
                    3 -> androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setItems(unlockExercises.map { it.second }.toTypedArray()) { _, w ->
                            AppPrefs.setUnlockExerciseForDay(d, unlockExercises[w].first); again()
                        }.show()
                    4 -> androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setItems((1..100).map { it.toString() }.toTypedArray()) { _, w ->
                            AppPrefs.setUnlockReps(d, w + 1); again()
                        }.show()
                    else -> {
                        unlockDays.forEach { (o, _) ->
                            AppPrefs.setUnlockDayEnabled(o, on)
                            AppPrefs.setUnlockStart(o, AppPrefs.getUnlockStart(d))
                            AppPrefs.setUnlockEnd(o, AppPrefs.getUnlockEnd(d))
                            AppPrefs.setUnlockExerciseForDay(o, AppPrefs.getUnlockExerciseForDay(d))
                            AppPrefs.setUnlockReps(o, AppPrefs.getUnlockReps(d))
                        }
                        showUnlockByDayDialog()
                    }
                }
            }
            .setPositiveButton("Volver") { _, _ -> showUnlockByDayDialog() }
            .show()
    }

    private fun pickTime(current: Int, onPick: (Int) -> Unit) {
        android.app.TimePickerDialog(requireContext(), { _, h, m -> onPick(h * 60 + m) }, current / 60, current % 60, false).show()
    }

    private fun isDeviceAdminActive(ctx: Context): Boolean {
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        return dpm.isAdminActive(ComponentName(ctx, GymDeviceAdminReceiver::class.java))
    }

    private fun openDeviceAdminSettings() {
        val ctx = requireContext()
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(
                DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                ComponentName(ctx, GymDeviceAdminReceiver::class.java)
            )
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Evita que el sistema cierre o desinstale GymFitness."
            )
        }
        tryStart(intent)
    }

    private fun packageUri(): Uri = Uri.parse("package:${requireContext().packageName}")

    private fun appDetailsIntent(): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", requireContext().packageName, null)
        )
    }

    private fun tryStart(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w("SettingsFragment", "No se pudo abrir $intent", e)
            false
        }
    }

    private fun openThisAppSettings() {
        if (!tryStart(appDetailsIntent())) {
            Toast.makeText(requireContext(), R.string.alarm_perm_hint_list, Toast.LENGTH_LONG).show()
        }
    }

    private fun openBatterySettings() {
        val request = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            packageUri()
        )
        if (tryStart(request)) return
        Toast.makeText(requireContext(), R.string.alarm_perm_hint_battery, Toast.LENGTH_LONG).show()
        if (!tryStart(appDetailsIntent())) {
            tryStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun openUsageSettings() {
        val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply { data = packageUri() }
        Toast.makeText(requireContext(), R.string.alarm_perm_hint_list, Toast.LENGTH_LONG).show()
        if (tryStart(direct)) return
        if (!tryStart(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))) openThisAppSettings()
    }

    private fun openDndSettings() {
        val direct = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
            data = packageUri()
        }
        Toast.makeText(requireContext(), R.string.alarm_perm_hint_list, Toast.LENGTH_LONG).show()
        if (tryStart(direct)) return
        if (!tryStart(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))) {
            openThisAppSettings()
        }
    }

    private fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
            putExtra("app_package", requireContext().packageName)
            putExtra("app_uid", requireContext().applicationInfo.uid)
        }
        if (!tryStart(intent)) openThisAppSettings()
    }

    private fun openFullScreenSettings() {
        if (Build.VERSION.SDK_INT >= 34) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                packageUri()
            )
            if (tryStart(intent)) return
        }
        openThisAppSettings()
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        Toast.makeText(requireContext(), R.string.alarm_exact_permission_toast, Toast.LENGTH_LONG).show()
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri())
        if (!tryStart(intent)) openThisAppSettings()
    }

    /** "Mostrar sobre otras apps": necesario para que la alarma se dibuje encima de otras apps. */
    private fun openOverlaySettings() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri())
        if (!tryStart(intent)) openThisAppSettings()
    }

    private fun formatCalories(value: Float): String {
        return if (value == value.toInt().toFloat()) {
            value.toInt().toString()
        } else {
            value.toString()
        }
    }
}
