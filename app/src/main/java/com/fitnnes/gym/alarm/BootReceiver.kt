package com.fitnnes.gym.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Rearma la alarma tras un reinicio, un cambio de hora/zona, una actualización
 * de la app o el arranque rápido de algunos fabricantes (HTC/Xiaomi).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON" -> AlarmScheduler.schedule(context)
        }
    }
}
