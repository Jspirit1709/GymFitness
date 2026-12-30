package com.fitnnes.gym.history

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fitnnes.gym.R
import com.fitnnes.gym.data.Repository
import com.fitnnes.gym.data.SetRecord
import com.fitnnes.gym.data.WorkoutSession
import com.fitnnes.gym.workoutdomain.Exercise

/**
 * Muestra el historial de entrenamientos de un ejercicio específico.
 * Incluye gráficos de progreso y lista de sesiones con series registradas.
 */
class ExerciseHistoryActivity : AppCompatActivity() {

    private lateinit var tvExerciseName: TextView
    private lateinit var tvCurrentWeight: TextView
    private lateinit var tvPRWeight: TextView
    private lateinit var tvPRReps: TextView
    private lateinit var btnChartMetric: TextView
    private lateinit var progressChart: ProgressChartView
    private lateinit var rvSessions: RecyclerView
    private lateinit var adapter: SessionAdapter

    private var exerciseId: String? = null
    private var exercise: Exercise? = null
    private var chartMetricIndex = 0 // 0=Peso máx, 1=1RM est., 2=Volumen
    private var cachedSessions: List<WorkoutSession> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_exercise_history)

        exerciseId = intent.getStringExtra("exercise_id")
        exercise = exerciseId?.let { Repository.getExercise(it) }

        setupViews()
        loadData()
    }

    private fun setupViews() {
        tvExerciseName = findViewById(R.id.tvExerciseName)
        tvCurrentWeight = findViewById(R.id.tvCurrentWeight)
        tvPRWeight = findViewById(R.id.tvPRWeight)
        tvPRReps = findViewById(R.id.tvPRReps)
        btnChartMetric = findViewById(R.id.btnChartMetric)
        progressChart = findViewById(R.id.progressChart)
        rvSessions = findViewById(R.id.rvSessions)

        tvExerciseName.text = exercise?.name ?: "Historial"
        btnChartMetric.setOnClickListener {
            chartMetricIndex = (chartMetricIndex + 1) % 3
            refreshChart()
        }

        rvSessions.layoutManager = LinearLayoutManager(this)
        adapter = SessionAdapter(emptyList())
        rvSessions.adapter = adapter
    }

    private fun loadData() {
        val sessions = exerciseId?.let { Repository.getSessionsForExercise(it) } ?: emptyList()
        val progress = exerciseId?.let { Repository.getProgress(it) }

        val suggested = exerciseId?.let { Repository.getSuggestedNextWeight(it) }
        val nextText = suggested?.let { (w, deload) ->
            if (deload) " · Siguiente: ${w}kg (Deload)" else " · Siguiente: ${w}kg"
        } ?: ""
        tvCurrentWeight.text = (progress?.lastWeight?.let { "Último: ${it}kg" } ?: "Sin datos") + nextText
        tvPRWeight.text = progress?.personalRecordWeight?.let { "PR Peso: ${it}kg" } ?: "PR Peso: -"
        tvPRReps.text = progress?.personalRecordReps?.let { "PR Reps: $it" } ?: "PR Reps: -"

        cachedSessions = sessions
        refreshChart()

        adapter = SessionAdapter(sessions)
        rvSessions.adapter = adapter
    }

    private fun refreshChart() {
        val metricLabel = when (chartMetricIndex) {
            1 -> "1RM est. ▾"
            2 -> "Volumen ▾"
            else -> "Peso máx ▾"
        }
        btnChartMetric.text = metricLabel

        val dateFmt = java.text.SimpleDateFormat("dd/MM", java.util.Locale.US)
        val points = cachedSessions
            .sortedBy { it.dateMillis }
            .mapNotNull { session ->
                val completed = session.sets.filter { it.completed }
                if (completed.isEmpty()) return@mapNotNull null
                val value = when (chartMetricIndex) {
                    1 -> completed.maxOf { it.weight * (1f + it.reps / 30f) } // Epley 1RM
                    2 -> completed.sumOf { (it.weight * it.reps).toDouble() }.toFloat()
                    else -> completed.maxOf { it.weight }
                }
                ChartPoint(dateFmt.format(java.util.Date(session.dateMillis)), value)
            }
        progressChart.setData(points, "kg")
    }
}

class SessionAdapter(
    private val sessions: List<WorkoutSession>
) : RecyclerView.Adapter<SessionAdapter.ViewHolder>() {

    class ViewHolder(view: android.view.View) : RecyclerView.ViewHolder(view) {
        val tvDate: TextView = view.findViewById(R.id.tvDate)
        val tvSets: TextView = view.findViewById(R.id.tvSets)
        val tvDuration: TextView = view.findViewById(R.id.tvDuration)
    }

    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): ViewHolder {
        val view = android.view.LayoutInflater.from(parent.context)
            .inflate(R.layout.item_session, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val session = sessions[position]
        val date = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.US)
            .format(java.util.Date(session.dateMillis))

        holder.tvDate.text = date
        val volume = session.sets.filter { it.completed }.sumOf { (it.weight * it.reps).toDouble() }
        val volumePart = if (volume > 0.0) " · Vol: ${volume.toInt()}kg" else ""
        holder.tvDuration.text = "${com.fitnnes.gym.util.TimeFormat.readable(session.durationSeconds)} · ${session.calories}kcal$volumePart"

        val setsText = if (session.sets.isEmpty()) {
            "Sin series registradas"
        } else {
            session.sets.joinToString("\n") { set ->
                if (set.completed) "S${set.setNumber}: ${set.weight}kg x ${set.reps}"
                else "S${set.setNumber}: Omitido"
            }
        }
        holder.tvSets.text = setsText
    }

    override fun getItemCount() = sessions.size
}
