package com.fitnnes.gym.week

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.fitnnes.gym.R
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.data.Repository
import com.fitnnes.gym.timer.TimerActivity
import com.fitnnes.gym.unlock.UnlockSchedule
import java.util.Calendar

class WeekFragment : Fragment() {
    private val days = listOf(
        2 to "Lunes", 3 to "Martes", 4 to "Miércoles", 5 to "Jueves",
        6 to "Viernes", 7 to "Sábado", 1 to "Domingo"
    )
    private lateinit var list: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        list = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 64, 32, 32)
        }
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        render()
        return ScrollView(requireContext()).apply { addView(list) }
    }

    private fun button(text: String, onClick: () -> Unit) = Button(requireContext()).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
        list.addView(this)
    }

    private fun changed() {
        WeekNotifier.schedule(requireContext())
        render()
    }

    private fun render() {
        list.removeAllViews()
        val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        for ((day, name) in days) {
            val exercises = AppPrefs.getWeekIds(day).mapNotNull { Repository.getExercise(it) }
            list.addView(TextView(requireContext()).apply {
                text = (if (day == today) "$name (hoy)" else name) + "\n" +
                    (if (exercises.isEmpty()) "Sin ejercicios" else exercises.joinToString("\n") { "• " + it.name })
                textSize = 17f
                setTextColor(requireContext().getColor(R.color.text_primary))
                setPadding(0, 32, 0, 8)
            })
            button("Agregar o quitar ejercicios") { pick(day, name) }
            button("Notificar: " + UnlockSchedule.time(AppPrefs.getWeekTime(day)) +
                if (AppPrefs.isWeekNotifyOn(day)) "" else " (apagada)") { time(day) }
            if (exercises.isNotEmpty()) button("Entrenar") {
                AlertDialog.Builder(requireContext()).setTitle(name)
                    .setItems(exercises.map { it.name }.toTypedArray()) { _, i ->
                        startActivity(TimerActivity.startWithExercise(requireContext(), exercises[i].id))
                    }.show()
            }
        }
    }

    private fun pick(day: Int, name: String) {
        val all = Repository.getExercises()
        val chosen = AppPrefs.getWeekIds(day).toMutableList()
        AlertDialog.Builder(requireContext())
            .setTitle(name)
            .setMultiChoiceItems(
                all.map { it.name }.toTypedArray(),
                all.map { it.id in chosen }.toBooleanArray()
            ) { _, i, on -> if (on) chosen.add(all[i].id) else chosen.remove(all[i].id) }
            .setPositiveButton("Guardar") { _, _ -> AppPrefs.setWeekIds(day, chosen); changed() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun time(day: Int) {
        val m = AppPrefs.getWeekTime(day)
        val dialog = TimePickerDialog(requireContext(), { _, h, min ->
            AppPrefs.setWeekTime(day, h * 60 + min)
            AppPrefs.setWeekNotifyOn(day, true)
            changed()
        }, m / 60, m % 60, true)
        dialog.setButton(TimePickerDialog.BUTTON_NEUTRAL, "Apagar") { _, _ ->
            AppPrefs.setWeekNotifyOn(day, false); changed()
        }
        dialog.show()
    }
}
