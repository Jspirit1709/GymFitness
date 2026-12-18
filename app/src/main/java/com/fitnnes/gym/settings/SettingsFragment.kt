package com.fitnnes.gym.settings

import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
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
import com.google.android.material.chip.Chip
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val json = readWorkoutJson(uri)
            Repository.importWorkoutsJson(json)
        }.onSuccess { count ->
            Toast.makeText(
                requireContext(),
                getString(R.string.import_success, count),
                Toast.LENGTH_LONG
            ).show()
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
            Toast.makeText(requireContext(), R.string.export_error, Toast.LENGTH_LONG).show()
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
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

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
            etAlarmMotionSeconds.setText(AppPrefs.alarmMotionSeconds.toString())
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
                ensureExactAlarmPermission()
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
        val dayChips = (0 until chipDays.childCount)
            .mapNotNull { chipDays.getChildAt(it) as? Chip }
        val initialMask = AppPrefs.alarmDaysMask
        dayChips.forEachIndexed { index, chip ->
            chip.isChecked = initialMask == 0 || (initialMask and (1 shl index)) != 0
            chip.setOnCheckedChangeListener { _, isChecked ->
                var mask = AppPrefs.alarmDaysMask
                mask = if (isChecked) mask or (1 shl index) else mask and (1 shl index).inv()
                if (mask == 0) {
                    // Evita dejar la alarma sin ningún día: la máscara 0 significa
                    // "todos los días" en el scheduler, no "ninguno".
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
            if (isChecked &&
                ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
            }
        }

        switchAlarmKiosk.isChecked = AppPrefs.alarmKiosk
        switchAlarmKiosk.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.alarmKiosk = isChecked
        }

        etAlarmPrecommitment.setText(AppPrefs.alarmPrecommitment)

        rowBatteryOpt.setOnClickListener {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${requireContext().packageName}")
                    )
                )
            }.onFailure {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        rowUsageAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        rowDndAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }

        switchCornerCamera.isChecked = AppPrefs.cornerCameraEnabled
        switchCornerCamera.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.cornerCameraEnabled = isChecked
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
        switchPauseAtPhaseEnd.isChecked = AppPrefs.pauseAtPhaseEnd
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
            AppPrefs.pauseAtPhaseEnd = isChecked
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
            exportLauncher.launch("entrenamientos_gymfitness.json")
        }

        btnSave.setOnClickListener {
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
        view?.findViewById<TextView>(R.id.tvAlarmPermissionsStatus)
            ?.let { refreshAlarmPermissionsStatus(it) }
    }

    private fun refreshAlarmPermissionsStatus(tv: TextView) {
        val ctx = requireContext()
        val yes = getString(R.string.alarm_perm_yes)
        val no = getString(R.string.alarm_perm_no)
        tv.text = getString(
            R.string.alarm_perm_status,
            if (isIgnoringBatteryOptimizations(ctx)) yes else no,
            if (hasUsageAccess(ctx)) yes else no,
            if (hasDndAccess(ctx)) yes else no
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

    /**
     * En Android 12+ el permiso SCHEDULE_EXACT_ALARM puede estar revocado y la
     * alarma sonaría con retraso. Si falta, abrimos la pantalla de ajustes
     * del sistema para que el usuario lo conceda.
     */
    private fun ensureExactAlarmPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val am = requireContext().getSystemService(android.content.Context.ALARM_SERVICE) as? AlarmManager
            ?: return
        if (am.canScheduleExactAlarms()) return
        Toast.makeText(requireContext(), R.string.alarm_exact_permission_toast, Toast.LENGTH_LONG).show()
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:${requireContext().packageName}")
                )
            )
        } catch (e: Exception) {
            Log.w("SettingsFragment", "No se pudo abrir ajustes de alarmas exactas", e)
        }
    }

    private fun formatCalories(value: Float): String {
        return if (value == value.toInt().toFloat()) {
            value.toInt().toString()
        } else {
            value.toString()
        }
    }
}
