package com.fitnnes.gym.timer

import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.data.PlateCalculator

/**
 * Superposición (diálogo) para calcular qué discos cargar en cada lado de la barra.
 */
class PlateCalculatorDialog(
    private val context: Context,
    private val initialWeight: Float = 60f,
    private val onApplyWeight: ((Float) -> Unit)? = null
) {
    fun show() {
        val unit = if (AppPrefs.weightUnitIsKg) "kg" else "lb"
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 28, 56, 16)
        }

        layout.addView(TextView(context).apply {
            text = "Peso total objetivo ($unit):"
            textSize = 13f
        })
        val etTarget = EditText(context).apply {
            setText(if (initialWeight > 0f) initialWeight.toString() else "60")
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        layout.addView(etTarget)

        layout.addView(TextView(context).apply {
            text = "Peso de la barra ($unit):"
            textSize = 13f
            setPadding(0, 14, 0, 0)
        })
        val etBar = EditText(context).apply {
            setText(AppPrefs.barWeight.toString())
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        layout.addView(etBar)

        layout.addView(TextView(context).apply {
            text = "Discos disponibles: ${AppPrefs.availablePlates}"
            textSize = 11f
            setPadding(0, 12, 0, 8)
        })

        val tvResult = TextView(context).apply {
            textSize = 16f
            setPadding(0, 12, 0, 8)
        }
        layout.addView(tvResult)

        fun recalculate() {
            val target = etTarget.text.toString().toFloatOrNull() ?: 0f
            val bar = etBar.text.toString().toFloatOrNull() ?: AppPrefs.barWeight
            val plates = PlateCalculator.getAvailablePlates()
            val combo = PlateCalculator.calculatePlates(target, bar, plates)
            tvResult.text = PlateCalculator.formatCombination(combo)
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { recalculate() }
            override fun afterTextChanged(s: Editable?) {}
        }
        etTarget.addTextChangedListener(watcher)
        etBar.addTextChangedListener(watcher)
        recalculate()

        val builder = AlertDialog.Builder(context)
            .setTitle("Calculadora de discos")
            .setView(layout)
            .setNegativeButton("Cerrar", null)

        if (onApplyWeight != null) {
            builder.setPositiveButton("Usar peso") { _, _ ->
                etBar.text.toString().toFloatOrNull()?.let { if (it > 0f) AppPrefs.barWeight = it }
                val target = etTarget.text.toString().toFloatOrNull() ?: initialWeight
                val bar = etBar.text.toString().toFloatOrNull() ?: AppPrefs.barWeight
                val combo = PlateCalculator.calculatePlates(target, bar, PlateCalculator.getAvailablePlates())
                onApplyWeight.invoke(combo.totalWeight)
            }
        } else {
            builder.setPositiveButton("OK") { _, _ ->
                etBar.text.toString().toFloatOrNull()?.let { if (it > 0f) AppPrefs.barWeight = it }
            }
        }
        builder.show()
    }
}
