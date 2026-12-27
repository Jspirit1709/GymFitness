package com.fitnnes.gym

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.lang.ref.WeakReference
import androidx.appcompat.app.AppCompatDelegate
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.data.ManualWorkoutDays
import com.fitnnes.gym.data.Repository

class GymFitnessApp : Application() {
    companion object {
        private var started = 0
        val visible: Boolean get() = started > 0
        /** Última pantalla usada: a ella se regresa si sales de la app. */
        var last: WeakReference<Activity>? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++ }
            override fun onActivityStopped(a: Activity) { started-- }
            override fun onActivityResumed(a: Activity) { last = WeakReference(a) }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        AppPrefs.init(this)
        // La apertura a una hora fija se quitó: queda apagada aunque venga en un respaldo.
        AppPrefs.alarmEnabled = false
        com.fitnnes.gym.alarm.AlarmScheduler.cancel(this)
        ManualWorkoutDays.init(this)
        Repository.init(this)
        com.fitnnes.gym.week.WeekNotifier.schedule(this)

        AppCompatDelegate.setDefaultNightMode(
            if (AppPrefs.darkModeEnabled) {
                AppCompatDelegate.MODE_NIGHT_YES
            } else {
                AppCompatDelegate.MODE_NIGHT_NO
            }
        )
    }
}
