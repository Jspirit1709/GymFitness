package com.fitnnes.gym.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Rearma la alarma tras un reinicio del teléfono. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            AlarmScheduler.schedule(context)
        }
    }
}
