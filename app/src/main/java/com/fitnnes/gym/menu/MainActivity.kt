package com.fitnnes.gym.menu

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.fitnnes.gym.R
import com.fitnnes.gym.camera.CornerCamera
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.home.HomeFragment
import com.fitnnes.gym.library.LibraryFragment
import com.fitnnes.gym.settings.SettingsFragment
import com.fitnnes.gym.stats.StatsFragment
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {

    private lateinit var cornerPreview: PreviewView

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshCornerCamera()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        cornerPreview = findViewById(R.id.cornerCameraPreview)

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)

        if (savedInstanceState == null) {
            showFragment(HomeFragment())
        }

        bottomNav.setOnItemSelectedListener { item ->
            val fragment: Fragment = when (item.itemId) {
                R.id.nav_home -> HomeFragment()
                R.id.nav_workouts -> LibraryFragment()
                R.id.nav_stats -> StatsFragment()
                R.id.nav_settings -> SettingsFragment()
                else -> HomeFragment()
            }
            showFragment(fragment)
            true
        }
    }

    private fun showFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }

    fun goToTab(itemId: Int) {
        findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = itemId
    }

    override fun onResume() {
        super.onResume()
        refreshCornerCamera()
    }

    override fun onPause() {
        CornerCamera.detach()
        super.onPause()
    }

    private fun refreshCornerCamera() {
        if (!AppPrefs.cornerCameraEnabled) {
            cornerPreview.visibility = android.view.View.GONE
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            CornerCamera.attach(this, cornerPreview)
        } else {
            cornerPreview.visibility = android.view.View.GONE
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }
}
