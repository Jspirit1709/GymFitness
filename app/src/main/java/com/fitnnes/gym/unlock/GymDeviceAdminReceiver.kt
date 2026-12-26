package com.fitnnes.gym.unlock

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/**
 * Permite que GymFitness aparezca en "Aplicaciones de administración del dispositivo"
 * para evitar que el sistema o el usuario cierren/desinstalen la app fácilmente.
 */
class GymDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Toast.makeText(context, "Administrador del dispositivo activado", Toast.LENGTH_SHORT).show()
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return "Si desactivas el administrador, el sistema podrá cerrar o desinstalar GymFitness."
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Toast.makeText(context, "Administrador del dispositivo desactivado", Toast.LENGTH_SHORT).show()
    }
}
