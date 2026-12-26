package com.fitnnes.gym.menu

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.fitnnes.gym.R
import com.fitnnes.gym.alarm.AlarmScheduler
import com.fitnnes.gym.camera.CornerCamera
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.home.HomeFragment
import com.fitnnes.gym.library.LibraryFragment
import com.fitnnes.gym.settings.SettingsFragment
import com.fitnnes.gym.stats.StatsFragment
import com.fitnnes.gym.unlock.UnlockService
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_WEEK = "com.fitnnes.gym.OPEN_WEEK"
        const val EXTRA_OPEN_WORKOUTS = "com.fitnnes.gym.OPEN_WORKOUTS"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (!UnlockService.isRunning) {
            runCatching {
                ContextCompat.startForegroundService(this, UnlockService.startIntent(this))
            }
        }

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)
        bottomNav.setOnItemSelectedListener { item ->
            val fragment: Fragment = when (item.itemId) {
                R.id.nav_home -> HomeFragment()
                R.id.nav_workouts -> LibraryFragment()
                R.id.nav_week -> com.fitnnes.gym.week.WeekFragment()
                R.id.nav_stats -> StatsFragment()
                R.id.nav_settings -> SettingsFragment()
                else -> HomeFragment()
            }
            showFragment(fragment)
            true
        }

        if (savedInstanceState == null) {
            if (intent.getBooleanExtra(EXTRA_OPEN_WORKOUTS, false)) {
                openWorkoutsFromSchedule(bottomNav)
            } else if (intent.getBooleanExtra(EXTRA_OPEN_WEEK, false)) {
                bottomNav.selectedItemId = R.id.nav_week
            } else {
                bottomNav.selectedItemId = R.id.nav_home
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_WEEK, false)) goToTab(R.id.nav_week)
        if (intent.getBooleanExtra(EXTRA_OPEN_WORKOUTS, false)) {
            openWorkoutsFromSchedule(findViewById(R.id.bottomNav))
        }
    }

    /** Enciende la pantalla y deja a la vista los ejercicios, sin botón de alarma. */
    private fun openWorkoutsFromSchedule(bottomNav: BottomNavigationView) {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
        bottomNav.selectedItemId = R.id.nav_workouts
        if (AppPrefs.alarmPrecommitment.isNotBlank()) {
            Toast.makeText(this, AppPrefs.alarmPrecommitment, Toast.LENGTH_LONG).show()
        }
        if (AppPrefs.alarmKiosk) {
            runCatching { startLockTask() }
                .onFailure { Log.w("MainActivity", "No se pudo fijar la pantalla", it) }
        }
        // Mantiene la alarma armada aunque la app se haya abierto a mano.
        AlarmScheduler.schedule(this)
    }

    override fun onResume() {
        super.onResume()
        refreshCornerCamera()
    }

    override fun onPause() {
        CornerCamera.detach()
        super.onPause()
    }

    /** La cámara de la esquina sigue el interruptor de Ajustes en toda la app. */
    fun refreshCornerCamera() {
        val preview = findViewById<PreviewView>(R.id.cornerCameraPreview)
        if (!AppPrefs.cornerCameraEnabled ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            preview.visibility = android.view.View.GONE
            CornerCamera.detach()
            return
        }
        CornerCamera.attach(this, preview)
    }

    private fun showFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }

    fun goToTab(itemId: Int) {
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = itemId
    }
}
