package com.fitnnes.gym.timer

import android.app.AlertDialog
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.fitnnes.gym.R
import com.fitnnes.gym.data.SetRecord

/**
 * Diálogo para registrar peso y repeticiones de una serie.
 * Usado durante el entrenamiento para rastrear progreso (integración Liftosaur).
 */
class SetRecordDialog(
    private val context: Context,
    private val setNumber: Int,
    private val suggestedWeight: Float,
    private val suggestedReps: Int,
    private val onConfirm: (SetRecord) -> Unit
) {
    fun show() {
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 40, 60, 20)
        }

        val tvSet = TextView(context).apply {
            text = "Serie $setNumber"
            textSize = 18f
            setPadding(0, 0, 0, 20)
        }
        layout.addView(tvSet)

        val tvWeightLabel = TextView(context).apply {
            text = "Peso (kg):"
            setPadding(0, 10, 0, 5)
        }
        layout.addView(tvWeightLabel)

        val etWeight = EditText(context).apply {
            hint = "0.0"
            setText(suggestedWeight.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        layout.addView(etWeight)

        val tvRepsLabel = TextView(context).apply {
            text = "Repeticiones:"
            setPadding(0, 20, 0, 5)
        }
        layout.addView(tvRepsLabel)

        val etReps = EditText(context).apply {
            hint = "0"
            setText(suggestedReps.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        layout.addView(etReps)

        AlertDialog.Builder(context)
            .setTitle("Registrar Serie")
            .setView(layout)
            .setPositiveButton("Guardar") { _, _ ->
                val weight = etWeight.text.toString().toFloatOrNull() ?: 0f
                val reps = etReps.text.toString().toIntOrNull() ?: 0
                onConfirm(SetRecord(setNumber, weight, reps, true))
            }
            .setNeutralButton("Discos") { _, _ ->
                val w = etWeight.text.toString().toFloatOrNull() ?: suggestedWeight
                PlateCalculatorDialog(context, w) { applied ->
                    SetRecordDialog(context, setNumber, applied, etReps.text.toString().toIntOrNull() ?: suggestedReps, onConfirm).show()
                }.show()
            }
            .setNegativeButton("Omitir") { _, _ ->
                onConfirm(SetRecord(setNumber, 0f, 0, false))
            }
            .show()
    }
}
