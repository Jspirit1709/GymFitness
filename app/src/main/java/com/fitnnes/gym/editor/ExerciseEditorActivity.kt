package com.fitnnes.gym.editor

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fitnnes.gym.R
import com.fitnnes.gym.data.Repository
import com.fitnnes.gym.workoutdomain.CustomInterval
import com.fitnnes.gym.workoutdomain.Exercise
import com.fitnnes.gym.workoutdomain.ExerciseType
import com.fitnnes.gym.workoutdomain.IndividualSetConfig
import com.fitnnes.gym.workoutdomain.MediaType
import com.fitnnes.gym.workoutdomain.MediaItem
import com.fitnnes.gym.workoutdomain.PhaseType

class ExerciseEditorActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_EXERCISE_ID = "EXTRA_EXERCISE_ID"

        fun createIntent(context: Context): Intent =
            Intent(context, ExerciseEditorActivity::class.java)

        fun editIntent(context: Context, exerciseId: String): Intent =
            Intent(context, ExerciseEditorActivity::class.java).apply {
                putExtra(EXTRA_EXERCISE_ID, exerciseId)
            }
    }

    private var isNew = true
    private lateinit var exercise: Exercise
    private var tags: MutableList<String> = mutableListOf()

    private lateinit var intervalAdapter: IntervalAdapter

    // Views
    private lateinit var tvEditorTitle: TextView
    private lateinit var btnFavourite: ImageButton
    private lateinit var chipNotes: TextView
    private lateinit var chipMedia: TextView
    private lateinit var etName: EditText
    private lateinit var etNotes: EditText
    private lateinit var mediaSection: LinearLayout
    private lateinit var ivMediaPreview: ImageView
    private lateinit var btnPickMedia: TextView
    private lateinit var btnRemoveMedia: TextView
    private lateinit var tagsContainer: LinearLayout
    private lateinit var switchCustomIntervals: SwitchCompat
    private lateinit var simpleModeSection: LinearLayout
    private lateinit var customModeSection: LinearLayout
    private lateinit var etPrepare: EditText
    private lateinit var etWork: EditText
    private lateinit var etRest: EditText
    private lateinit var etIterations: EditText
    private lateinit var etCooldown: EditText
    private lateinit var tvRoundsValue: TextView
    private lateinit var rvIntervals: RecyclerView
    private lateinit var btnDeleteExercise: TextView

    private lateinit var mediaPickerDialog: MediaPickerDialog

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_exercise_editor)

        mediaPickerDialog = MediaPickerDialog(this)

        val id = intent.getStringExtra(EXTRA_EXERCISE_ID)
        exercise = if (id != null) Repository.getExercise(id) ?: Exercise() else Exercise()
        isNew = id == null || Repository.getExercise(id) == null
        tags = exercise.tags.toMutableList()

        bindViews()
        populateFromExercise()
        setupListeners()
    }

    private fun bindViews() {
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        tvEditorTitle = findViewById(R.id.tvEditorTitle)
        btnFavourite = findViewById(R.id.btnFavourite)
        chipNotes = findViewById(R.id.chipNotes)
        chipMedia = findViewById(R.id.chipMedia)
        etName = findViewById(R.id.etName)
        etNotes = findViewById(R.id.etNotes)
        mediaSection = findViewById(R.id.mediaSection)
        ivMediaPreview = findViewById(R.id.ivMediaPreview)
        btnPickMedia = findViewById(R.id.btnPickMedia)
        btnRemoveMedia = findViewById(R.id.btnRemoveMedia)
        tagsContainer = findViewById(R.id.tagsContainer)
        switchCustomIntervals = findViewById(R.id.switchCustomIntervals)
        simpleModeSection = findViewById(R.id.simpleModeSection)
        customModeSection = findViewById(R.id.customModeSection)
        rvIntervals = findViewById(R.id.rvIntervals)
        tvRoundsValue = findViewById(R.id.tvRoundsValue)
        btnDeleteExercise = findViewById(R.id.btnDeleteExercise)

        etPrepare = findViewById<LinearLayout>(R.id.fieldPrepare).findViewById(R.id.etFieldValue)
        etWork = findViewById<LinearLayout>(R.id.fieldWork).findViewById(R.id.etFieldValue)
        etRest = findViewById<LinearLayout>(R.id.fieldRest).findViewById(R.id.etFieldValue)
        etIterations = findViewById<LinearLayout>(R.id.fieldIterations).findViewById(R.id.etFieldValue)
        etCooldown = findViewById<LinearLayout>(R.id.fieldCooldown).findViewById(R.id.etFieldValue)

        findViewById<LinearLayout>(R.id.fieldPrepare).findViewById<TextView>(R.id.tvFieldLabel).text =
            getString(R.string.prepare_time)
        findViewById<LinearLayout>(R.id.fieldWork).findViewById<TextView>(R.id.tvFieldLabel).text =
            getString(R.string.work_time)
        findViewById<LinearLayout>(R.id.fieldRest).findViewById<TextView>(R.id.tvFieldLabel).text =
            getString(R.string.rest_time)
        findViewById<LinearLayout>(R.id.fieldIterations).findViewById<TextView>(R.id.tvFieldLabel).text =
            getString(R.string.iterations)
        findViewById<LinearLayout>(R.id.fieldCooldown).findViewById<TextView>(R.id.tvFieldLabel).text =
            getString(R.string.cooldown_time)

        rvIntervals.layoutManager = LinearLayoutManager(this)
        intervalAdapter = IntervalAdapter(
            onEdit = { position, interval -> showIntervalDialog(position, interval) },
            onDelete = { position ->
                val list = intervalAdapter.currentList().toMutableList()
                list.removeAt(position)
                intervalAdapter.submitList(list)
            }
        )
        rvIntervals.adapter = intervalAdapter
    }

    private fun populateFromExercise() {
        tvEditorTitle.text = if (isNew) getString(R.string.new_exercise) else exercise.name
        btnFavourite.setImageResource(if (exercise.favourite) R.drawable.ic_star else R.drawable.ic_star_outline)
        etName.setText(exercise.name.takeIf { !isNew } ?: "")
        etNotes.setText(exercise.notes ?: "")
        if (!exercise.notes.isNullOrBlank()) {
            etNotes.visibility = View.VISIBLE
            applyChipStyle(chipNotes, true)
        }
        if (!exercise.mediaUri.isNullOrBlank()) {
            mediaSection.visibility = View.VISIBLE
            applyChipStyle(chipMedia, true)
            updateMediaPreview()
        }

        etPrepare.setText(exercise.prepareTime.toString())
        etWork.setText(exercise.workTime.toString())
        etRest.setText(exercise.restTime.toString())
        etIterations.setText(exercise.iterations.toString())
        etCooldown.setText(exercise.coolDownTime.toString())

        switchCustomIntervals.isChecked = exercise.useCustomIntervals
        simpleModeSection.visibility = if (exercise.useCustomIntervals) View.GONE else View.VISIBLE
        customModeSection.visibility = if (exercise.useCustomIntervals) View.VISIBLE else View.GONE
        tvRoundsValue.text = exercise.rounds.coerceAtLeast(1).toString()
        intervalAdapter.submitList(exercise.customSequence)
        findViewById<SwitchCompat>(R.id.switchPrepare).isChecked = exercise.prepareEnabled

        btnDeleteExercise.visibility = if (isNew) View.GONE else View.VISIBLE

        rebuildTagChips()
    }

    private fun setupListeners() {
        btnFavourite.setOnClickListener {
            exercise.favourite = !exercise.favourite
            btnFavourite.setImageResource(if (exercise.favourite) R.drawable.ic_star else R.drawable.ic_star_outline)
        }

        findViewById<ImageButton>(R.id.btnSave).setOnClickListener { saveExercise() }

        findViewById<ImageButton>(R.id.btnMore).setOnClickListener { anchor ->
            val popup = PopupMenu(this, anchor)
            popup.menu.add(0, 1, 0, getString(R.string.delete))
            popup.setOnMenuItemClickListener {
                confirmDelete()
                true
            }
            popup.show()
        }

        chipNotes.setOnClickListener {
            val show = etNotes.visibility != View.VISIBLE
            etNotes.visibility = if (show) View.VISIBLE else View.GONE
            applyChipStyle(chipNotes, show)
        }

        chipMedia.setOnClickListener {
            val show = mediaSection.visibility != View.VISIBLE
            mediaSection.visibility = if (show) View.VISIBLE else View.GONE
            applyChipStyle(chipMedia, show)
        }

        btnPickMedia.setOnClickListener { openMediaListDialog() }
        ivMediaPreview.setOnClickListener { openMediaListDialog() }
        btnRemoveMedia.setOnClickListener {
            exercise.mediaUri = null
            exercise.extraMedia = emptyList()
            exercise.mediaType = MediaType.NONE
            updateMediaPreview()
        }

        switchCustomIntervals.setOnCheckedChangeListener { _, isChecked ->
            simpleModeSection.visibility = if (isChecked) View.GONE else View.VISIBLE
            customModeSection.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        findViewById<ImageButton>(R.id.btnRoundsMinus).setOnClickListener {
            val value = (tvRoundsValue.text.toString().toIntOrNull() ?: 1) - 1
            tvRoundsValue.text = value.coerceAtLeast(1).toString()
        }
        findViewById<ImageButton>(R.id.btnRoundsPlus).setOnClickListener {
            val value = (tvRoundsValue.text.toString().toIntOrNull() ?: 1) + 1
            tvRoundsValue.text = value.coerceAtMost(99).toString()
        }

        findViewById<TextView>(R.id.btnAddInterval).setOnClickListener { showIntervalDialog(-1, null) }

        btnDeleteExercise.setOnClickListener { confirmDelete() }
    }

    private fun openMediaListDialog() {
        showMediaListDialog(exercise.allMedia()) { list ->
            val first = list.firstOrNull()
            exercise.mediaUri = first?.uri
            exercise.mediaType = first?.type ?: MediaType.NONE
            exercise.extraMedia = list.drop(1)
            updateMediaPreview()
        }
    }

    private fun showMediaListDialog(items: List<MediaItem>, onSave: (List<MediaItem>) -> Unit) {
        val list = items.toMutableList()
        val labels = list.mapIndexed { i, m ->
            val kind = when (m.type) {
                MediaType.IMAGE_BASE64 -> "Imagen"
                MediaType.VIDEO_FILE -> "Video"
                MediaType.YOUTUBE -> "YouTube"
                MediaType.NONE -> "-"
            }
            "${i + 1}. $kind"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Media (${list.size})")
            .setItems(labels) { _, which ->
                val cur = list[which]
                mediaPickerDialog.show(cur.uri, cur.type) { uri, type ->
                    if (uri.isNullOrBlank() || type == MediaType.NONE) list.removeAt(which)
                    else list[which] = MediaItem(uri.orEmpty(), type)
                    onSave(list)
                    showMediaListDialog(list, onSave)
                }
            }
            .setPositiveButton("Agregar") { _, _ ->
                mediaPickerDialog.show(null, MediaType.NONE) { uri, type ->
                    if (!uri.isNullOrBlank() && type != MediaType.NONE) {
                        list.add(MediaItem(uri.orEmpty(), type))
                        onSave(list)
                    }
                    showMediaListDialog(list, onSave)
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun openMediaDialog() {
        mediaPickerDialog.show(exercise.mediaUri, exercise.mediaType) { uri, type ->
            exercise.mediaUri = uri
            exercise.mediaType = type
            updateMediaPreview()
        }
    }

    private fun updateMediaPreview() {
        if (exercise.mediaUri.isNullOrBlank()) {
            ivMediaPreview.visibility = View.GONE
            return
        }
        ivMediaPreview.visibility = View.VISIBLE
        when (exercise.mediaType) {
            MediaType.IMAGE_BASE64 -> runCatching {
                com.bumptech.glide.Glide.with(this).load(exercise.mediaUri).into(ivMediaPreview)
            }
            MediaType.VIDEO_FILE, MediaType.YOUTUBE -> ivMediaPreview.setImageResource(R.drawable.ic_play)
            MediaType.NONE -> ivMediaPreview.visibility = View.GONE
        }
    }

    private fun applyChipStyle(chip: TextView, selected: Boolean) {
        chip.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected)
        chip.setTextColor(ContextCompat.getColor(this, if (selected) R.color.white else R.color.text_secondary))
    }

    private fun rebuildTagChips() {
        tagsContainer.removeAllViews()
        for (tag in tags) {
            val chip = LayoutInflater.from(this).inflate(R.layout.item_tag_chip, tagsContainer, false) as TextView
            chip.text = tag
            chip.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle(tag)
                    .setMessage(getString(R.string.delete) + "?")
                    .setPositiveButton(getString(R.string.delete)) { _, _ ->
                        tags.remove(tag)
                        rebuildTagChips()
                    }
                    .setNegativeButton(getString(R.string.cancel), null)
                    .show()
            }
            tagsContainer.addView(chip)
        }
        val addChip = LayoutInflater.from(this).inflate(R.layout.item_tag_chip, tagsContainer, false) as TextView
        addChip.text = "+ " + getString(R.string.new_tag)
        addChip.setOnClickListener { showAddTagDialog() }
        tagsContainer.addView(addChip)
    }

    private fun showAddTagDialog() {
        val input = EditText(this)
        input.hint = getString(R.string.add_tag_hint)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.new_tag))
            .setView(input)
            .setPositiveButton(getString(R.string.add)) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty() && !tags.contains(value)) {
                    tags.add(value)
                    rebuildTagChips()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showIntervalDialog(position: Int, existing: CustomInterval?) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_interval, null)
        val etIntervalName = view.findViewById<EditText>(R.id.etIntervalName)
        val spinner = view.findViewById<Spinner>(R.id.spinnerPhaseType)
        val etDuration = view.findViewById<EditText>(R.id.etIntervalDuration)
        val etReps = view.findViewById<EditText>(R.id.etIntervalRepetitions)
        val etSets = view.findViewById<EditText>(R.id.etIntervalSets)
        val etTargetReps = view.findViewById<EditText>(R.id.etIntervalTargetReps)
        val etWeight = view.findViewById<EditText>(R.id.etIntervalWeight)
        val btnConfigureIndividualSets = view.findViewById<TextView>(R.id.btnConfigureIndividualSets)
        val ivIntervalMedia = view.findViewById<ImageView>(R.id.ivIntervalMediaPreview)
        val btnIntervalMedia = view.findViewById<TextView>(R.id.btnIntervalMedia)

        var intervalMediaUri = existing?.mediaUri
        var intervalMediaType = existing?.mediaType ?: MediaType.NONE
        var intervalExtra: List<MediaItem> = existing?.extraMedia ?: emptyList()
        var individualSets = existing?.individualSets ?: emptyList()

        fun refreshIntervalMediaIcon() {
            when {
                intervalMediaUri.isNullOrBlank() -> {
                    ivIntervalMedia.setImageResource(R.drawable.ic_media)
                    ivIntervalMedia.setColorFilter(ContextCompat.getColor(this, R.color.text_hint))
                }
                intervalMediaType == MediaType.IMAGE_BASE64 -> {
                    ivIntervalMedia.clearColorFilter()
                    runCatching {
                        com.bumptech.glide.Glide.with(this).load(intervalMediaUri).into(ivIntervalMedia)
                    }
                }
                else -> {
                    ivIntervalMedia.setImageResource(R.drawable.ic_play)
                    ivIntervalMedia.setColorFilter(ContextCompat.getColor(this, R.color.primary))
                }
            }
        }
        refreshIntervalMediaIcon()

        val openIntervalMedia = {
            mediaPickerDialog.show(intervalMediaUri, intervalMediaType) { uri, type ->
                intervalMediaUri = uri
                intervalMediaType = type
                refreshIntervalMediaIcon()
            }
        }
        val openIntervalMediaList = {
            val cur = mutableListOf<MediaItem>()
            if (!intervalMediaUri.isNullOrBlank() && intervalMediaType != MediaType.NONE) {
                cur.add(MediaItem(intervalMediaUri.orEmpty(), intervalMediaType))
            }
            cur.addAll(intervalExtra)
            showMediaListDialog(cur) { list ->
                val first = list.firstOrNull()
                intervalMediaUri = first?.uri
                intervalMediaType = first?.type ?: MediaType.NONE
                intervalExtra = list.drop(1)
                refreshIntervalMediaIcon()
            }
        }
        btnIntervalMedia.setOnClickListener { openIntervalMediaList() }
        ivIntervalMedia.setOnClickListener { openIntervalMediaList() }

        val phaseLabels = listOf(
            getString(R.string.prepare), getString(R.string.work),
            getString(R.string.rest), getString(R.string.cooldown), getString(R.string.transition)
        )
        val phaseValues = listOf(
            PhaseType.PREPARE, PhaseType.WORK, PhaseType.REST, PhaseType.COOL_DOWN, PhaseType.TRANSITION
        )
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, phaseLabels)

        etIntervalName.setText(existing?.name ?: "")
        spinner.setSelection(phaseValues.indexOf(existing?.phaseType ?: PhaseType.WORK).coerceAtLeast(0))
        etDuration.setText((existing?.time ?: 30).toString())
        etReps.setText(existing?.repetitions?.toString() ?: "")
        etSets.setText(existing?.sets?.toString() ?: "1")
        etTargetReps.setText(existing?.targetReps?.toString() ?: "10")
        etWeight.setText(existing?.weight?.toString() ?: "")

        // Diálogo para configurar series individuales
        btnConfigureIndividualSets.setOnClickListener {
            val totalSets = etSets.text.toString().toIntOrNull() ?: 1
            val baseWeight = etWeight.text.toString().toFloatOrNull() ?: 0f
            val baseReps = etTargetReps.text.toString().toIntOrNull() ?: 10

            showIndividualSetsDialog(totalSets, baseWeight, baseReps, individualSets) { updatedSets ->
                individualSets = updatedSets
                Toast.makeText(this, "Series configuradas: ${updatedSets.size}", Toast.LENGTH_SHORT).show()
            }
        }

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) getString(R.string.add_interval) else getString(R.string.edit_exercise))
            .setView(view)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val name = etIntervalName.text.toString().trim()
                val duration = etDuration.text.toString().toIntOrNull() ?: 30
                val reps = etReps.text.toString().toIntOrNull()
                val sets = etSets.text.toString().toIntOrNull() ?: 1
                val targetReps = etTargetReps.text.toString().toIntOrNull() ?: 10
                val weight = etWeight.text.toString().toFloatOrNull()
                val phase = phaseValues[spinner.selectedItemPosition]
                val interval = CustomInterval(
                    name = name,
                    time = duration,
                    phaseType = phase,
                    repetitions = reps,
                    mediaUri = intervalMediaUri,
                    mediaType = intervalMediaType,
                    extraMedia = intervalExtra,
                    sets = sets,
                    targetReps = targetReps,
                    weight = weight,
                    isWeighted = weight != null && weight > 0f,
                    individualSets = individualSets
                )

                val list = intervalAdapter.currentList().toMutableList()
                if (position >= 0) list[position] = interval else list.add(interval)
                intervalAdapter.submitList(list)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showIndividualSetsDialog(
        totalSets: Int,
        baseWeight: Float,
        baseReps: Int,
        currentSets: List<IndividualSetConfig>,
        onSave: (List<IndividualSetConfig>) -> Unit
    ) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 16)
        }

        // Una fila por serie: conserva lo ya configurado y completa con los valores base
        val setsToConfigure = (1..totalSets.coerceIn(1, 20)).map {
            currentSets.getOrNull(it - 1) ?: IndividualSetConfig(it, baseWeight, baseReps)
        }

        for (setConfig in setsToConfigure) {
            val setLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 12, 0, 12)
                setBackgroundResource(R.drawable.bg_card)
                setPadding(16, 16, 16, 16)
            }

            val tvLabel = TextView(this).apply {
                text = "Serie ${setConfig.setNumber}"
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            setLayout.addView(tvLabel)

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 8, 0, 0)
            }

            val weightLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            weightLayout.addView(TextView(this).apply {
                text = "Peso (kg)"
                textSize = 12f
                setPadding(0, 0, 0, 4)
            })
            val etWeight = EditText(this).apply {
                setText(setConfig.weight.toString())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                background = getDrawable(R.drawable.bg_input)
                setPadding(12, 8, 12, 8)
            }
            weightLayout.addView(etWeight)
            row.addView(weightLayout)

            val repsLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(16, 0, 0, 0)
            }
            repsLayout.addView(TextView(this).apply {
                text = "Reps"
                textSize = 12f
                setPadding(0, 0, 0, 4)
            })
            val etReps = EditText(this).apply {
                setText(setConfig.reps.toString())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                background = getDrawable(R.drawable.bg_input)
                setPadding(12, 8, 12, 8)
            }
            repsLayout.addView(etReps)
            row.addView(repsLayout)

            setLayout.addView(row)
            layout.addView(setLayout)
        }

        AlertDialog.Builder(this)
            .setTitle("Configurar series individuales")
            .setView(android.widget.ScrollView(this).apply { addView(layout) })
            .setPositiveButton("Guardar") { _, _ ->
                // Recoger valores de los EditTexts
                val updatedSets = mutableListOf<IndividualSetConfig>()
                var setNum = 1
                for (i in 0 until layout.childCount) {
                    val setLayout = layout.getChildAt(i) as LinearLayout
                    val row = setLayout.getChildAt(1) as LinearLayout
                    val weightLayout = row.getChildAt(0) as LinearLayout
                    val repsLayout = row.getChildAt(1) as LinearLayout
                    val etWeight = weightLayout.getChildAt(1) as EditText
                    val etReps = repsLayout.getChildAt(1) as EditText
                    val weight = etWeight.text.toString().toFloatOrNull() ?: 0f
                    val reps = etReps.text.toString().toIntOrNull() ?: 0
                    updatedSets.add(IndividualSetConfig(setNum++, weight, reps))
                }
                onSave(updatedSets)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.delete_exercise_confirm))
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                Repository.deleteExercise(exercise.id)
                finish()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun saveExercise() {
        val name = etName.text.toString().trim()
        if (name.isEmpty()) {
            Toast.makeText(this, getString(R.string.exercise_name_hint), Toast.LENGTH_SHORT).show()
            return
        }

        exercise.name = name
        exercise.notes = etNotes.text.toString().trim().ifEmpty { null }
        exercise.tags = tags.toList()
        exercise.useCustomIntervals = switchCustomIntervals.isChecked

        if (switchCustomIntervals.isChecked) {
            exercise.customSequence = intervalAdapter.currentList()
            exercise.rounds = tvRoundsValue.text.toString().toIntOrNull() ?: 1
            exercise.exerciseType = ExerciseType.CUSTOM
        } else {
            exercise.prepareTime = etPrepare.text.toString().toIntOrNull() ?: 0
            exercise.workTime = etWork.text.toString().toIntOrNull() ?: 30
            exercise.restTime = etRest.text.toString().toIntOrNull() ?: 0
            exercise.iterations = (etIterations.text.toString().toIntOrNull() ?: 1).coerceAtLeast(1)
            exercise.coolDownTime = etCooldown.text.toString().toIntOrNull() ?: 0
            exercise.exerciseType = ExerciseType.HIIT
        }

        exercise.prepareEnabled = findViewById<SwitchCompat>(R.id.switchPrepare).isChecked
        Repository.upsertExercise(exercise)
        finish()
    }
}
