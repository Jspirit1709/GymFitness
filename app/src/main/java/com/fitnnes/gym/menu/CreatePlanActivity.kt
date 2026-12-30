package com.fitnnes.gym.menu

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fitnnes.gym.R
import com.fitnnes.gym.data.Repository
import com.fitnnes.gym.util.TimeFormat
import com.fitnnes.gym.workoutdomain.Exercise
import com.fitnnes.gym.workoutdomain.ExercisePlan
import com.fitnnes.gym.workoutdomain.ProgramDay
import com.fitnnes.gym.workoutdomain.ProgramExerciseItem

class CreatePlanActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_PLAN_ID = "EXTRA_PLAN_ID"

        fun createIntent(context: Context): Intent = Intent(context, CreatePlanActivity::class.java)

        fun editIntent(context: Context, planId: String): Intent =
            Intent(context, CreatePlanActivity::class.java).apply { putExtra(EXTRA_PLAN_ID, planId) }
    }

    private var isNew = true
    private lateinit var plan: ExercisePlan
    private val days = mutableListOf<ProgramDay>()
    private var currentDayIndex = 0
    private lateinit var adapter: ExercisePickAdapter
    private lateinit var dayChipsContainer: LinearLayout
    private lateinit var btnRemoveDay: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_create_plan)

        val id = intent.getStringExtra(EXTRA_PLAN_ID)
        plan = if (id != null) Repository.getPlan(id) ?: ExercisePlan() else ExercisePlan()
        isNew = id == null || Repository.getPlan(id) == null

        initDays()

        val etPlanName = findViewById<EditText>(R.id.etPlanName)
        val tvTitle = findViewById<TextView>(R.id.tvPlanEditorTitle)
        val btnDelete = findViewById<ImageButton>(R.id.btnDeletePlan)
        val rv = findViewById<RecyclerView>(R.id.rvPickExercises)
        dayChipsContainer = findViewById(R.id.dayChipsContainer)
        btnRemoveDay = findViewById(R.id.btnRemoveDay)

        etPlanName.setText(plan.name.takeIf { !isNew } ?: "")
        tvTitle.text = if (isNew) getString(R.string.new_plan_title) else getString(R.string.edit_plan_title)
        btnDelete.visibility = if (isNew) View.GONE else View.VISIBLE

        adapter = ExercisePickAdapter(
            items = Repository.getExercises(),
            currentItemsProvider = { currentDayItems() },
            onToggle = { exercise, checked ->
                val list = currentDayItems()
                if (checked) {
                    if (list.none { it.exerciseId == exercise.id }) {
                        list.add(ProgramExerciseItem(exerciseId = exercise.id))
                    }
                } else {
                    list.removeAll { it.exerciseId == exercise.id }
                }
                syncCurrentDayItems(list)
                adapter.notifyDataSetChanged()
            },
            onEditPrescription = { exercise, item ->
                showPrescriptionDialog(exercise, item)
            }
        )
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter

        findViewById<TextView>(R.id.btnAddDay).setOnClickListener {
            days.add(ProgramDay(name = "Día ${days.size + 1}"))
            currentDayIndex = days.lastIndex
            refreshDayChips()
            adapter.notifyDataSetChanged()
        }

        findViewById<TextView>(R.id.btnRenameDay).setOnClickListener {
            showRenameDayDialog()
        }

        btnRemoveDay.setOnClickListener {
            if (days.size > 1) {
                days.removeAt(currentDayIndex)
                if (currentDayIndex >= days.size) currentDayIndex = days.lastIndex
                refreshDayChips()
                adapter.notifyDataSetChanged()
            }
        }

        findViewById<ImageButton>(R.id.btnBackPlan).setOnClickListener { finish() }

        findViewById<ImageButton>(R.id.btnSavePlan).setOnClickListener {
            val name = etPlanName.text.toString().trim()
            if (name.isEmpty()) {
                Toast.makeText(this, getString(R.string.plan_name_hint), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val totalExercises = days.sumOf { it.items.size }
            if (totalExercises == 0) {
                Toast.makeText(this, getString(R.string.select_exercises), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            plan.name = name
            plan.days = days.map { it.copy(items = it.items.toList()) }
            plan.exerciseIds = plan.allExerciseIds()
            Repository.upsertPlan(plan)
            finish()
        }

        btnDelete.setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage(getString(R.string.delete_plan_confirm))
                .setPositiveButton(getString(R.string.delete)) { _, _ ->
                    Repository.deletePlan(plan.id)
                    finish()
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show()
        }

        refreshDayChips()
    }

    private fun initDays() {
        val existingDays = plan.safeDays()
        if (existingDays.isNotEmpty()) {
            days.addAll(existingDays.map { d ->
                d.copy(items = (d.items ?: emptyList()).map { it.copy() })
            })
        } else if (plan.exerciseIds.isNotEmpty()) {
            days.add(
                ProgramDay(
                    name = "Día 1",
                    items = plan.exerciseIds.map { ProgramExerciseItem(exerciseId = it) }
                )
            )
        } else {
            days.add(ProgramDay(name = "Día 1"))
        }
    }

    private fun currentDayItems(): MutableList<ProgramExerciseItem> {
        return days.getOrNull(currentDayIndex)?.items?.toMutableList() ?: mutableListOf()
    }

    private fun syncCurrentDayItems(updated: List<ProgramExerciseItem>) {
        val day = days.getOrNull(currentDayIndex) ?: return
        days[currentDayIndex] = day.copy(items = updated)
    }

    private fun refreshDayChips() {
        dayChipsContainer.removeAllViews()
        btnRemoveDay.visibility = if (days.size > 1) View.VISIBLE else View.GONE

        for ((index, day) in days.withIndex()) {
            val chip = LayoutInflater.from(this)
                .inflate(R.layout.item_tag_chip, dayChipsContainer, false) as TextView
            chip.text = "${day.name} (${day.items.size})"
            val selected = index == currentDayIndex
            chip.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected)
            chip.setTextColor(
                ContextCompat.getColor(this, if (selected) R.color.white else R.color.text_secondary)
            )
            chip.setOnClickListener {
                currentDayIndex = index
                refreshDayChips()
                adapter.notifyDataSetChanged()
            }
            dayChipsContainer.addView(chip)
        }
    }

    private fun showRenameDayDialog() {
        val day = days.getOrNull(currentDayIndex) ?: return
        val input = EditText(this).apply {
            setText(day.name)
            hint = "Ej. Día 1 - Push"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val container = LinearLayout(this).apply {
            setPadding(56, 24, 56, 8)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Nombre del día")
            .setView(container)
            .setPositiveButton("Guardar") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty()) {
                    days[currentDayIndex] = day.copy(name = newName)
                    refreshDayChips()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showPrescriptionDialog(exercise: Exercise, item: ProgramExerciseItem) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 28, 56, 12)
        }

        fun addField(label: String, value: String, decimal: Boolean = false): EditText {
            layout.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setPadding(0, 12, 0, 4)
            })
            return EditText(this).apply {
                setText(value)
                inputType = if (decimal) {
                    InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                } else {
                    InputType.TYPE_CLASS_NUMBER
                }
                layout.addView(this)
            }
        }

        val etSets = addField("Series", item.sets.toString())
        val etReps = addField("Repeticiones objetivo", item.targetReps.toString())
        val etWeight = addField("Peso objetivo (kg)", formatWeight(item.targetWeight), decimal = true)
        val etRest = addField("Descanso entre series (seg)", item.restSeconds.toString())

        AlertDialog.Builder(this)
            .setTitle(exercise.name)
            .setView(layout)
            .setPositiveButton("Aplicar") { _, _ ->
                val list = currentDayItems()
                val idx = list.indexOfFirst { it.exerciseId == item.exerciseId }
                if (idx >= 0) {
                    list[idx] = item.copy(
                        sets = (etSets.text.toString().toIntOrNull() ?: item.sets).coerceIn(1, 50),
                        targetReps = (etReps.text.toString().toIntOrNull() ?: item.targetReps).coerceIn(1, 200),
                        targetWeight = (etWeight.text.toString().toFloatOrNull() ?: item.targetWeight).coerceAtLeast(0f),
                        restSeconds = (etRest.text.toString().toIntOrNull() ?: item.restSeconds).coerceIn(0, 600)
                    )
                    syncCurrentDayItems(list)
                    refreshDayChips()
                    adapter.notifyDataSetChanged()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }
}

private fun formatWeight(weight: Float): String {
    return if (weight % 1f == 0f) weight.toInt().toString() else weight.toString()
}

private class ExercisePickAdapter(
    private val items: List<Exercise>,
    private val currentItemsProvider: () -> List<ProgramExerciseItem>,
    private val onToggle: (Exercise, Boolean) -> Unit,
    private val onEditPrescription: (Exercise, ProgramExerciseItem) -> Unit
) : RecyclerView.Adapter<ExercisePickAdapter.PickViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PickViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_exercise_pick, parent, false)
        return PickViewHolder(view)
    }

    override fun onBindViewHolder(holder: PickViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class PickViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val checkbox = itemView.findViewById<CheckBox>(R.id.checkboxExercise)
        private val tvName = itemView.findViewById<TextView>(R.id.tvPickName)
        private val tvSummary = itemView.findViewById<TextView>(R.id.tvPickSummary)
        private val tvPrescription = itemView.findViewById<TextView>(R.id.tvPickPrescription)
        private val tvOrder = itemView.findViewById<TextView>(R.id.tvPickOrder)

        fun bind(exercise: Exercise) {
            val selectedItems = currentItemsProvider()
            val orderIndex = selectedItems.indexOfFirst { it.exerciseId == exercise.id }
            val pickedItem = selectedItems.getOrNull(orderIndex)

            tvName.text = exercise.name
            tvSummary.text = "➤ ${TimeFormat.mmss(exercise.getTotalTime())}"

            checkbox.setOnCheckedChangeListener(null)
            checkbox.isChecked = pickedItem != null

            if (pickedItem != null) {
                tvOrder.visibility = View.VISIBLE
                tvOrder.text = (orderIndex + 1).toString()
                tvPrescription.visibility = View.VISIBLE
                tvPrescription.text =
                    "${pickedItem.sets}x${pickedItem.targetReps} · ${formatWeight(pickedItem.targetWeight)}kg · ${pickedItem.restSeconds}s"
                tvPrescription.setOnClickListener { onEditPrescription(exercise, pickedItem) }
            } else {
                tvOrder.visibility = View.GONE
                tvPrescription.visibility = View.GONE
                tvPrescription.setOnClickListener(null)
            }

            checkbox.setOnCheckedChangeListener { _, checked ->
                onToggle(exercise, checked)
            }
            itemView.setOnClickListener {
                if (pickedItem != null) {
                    onEditPrescription(exercise, pickedItem)
                } else {
                    checkbox.isChecked = true
                }
            }
        }
    }
}
