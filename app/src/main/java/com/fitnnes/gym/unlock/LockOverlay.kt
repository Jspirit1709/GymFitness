package com.fitnnes.gym.unlock

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Primera ventana: superposición con un solo botón (Desbloquear o Regresar). */
class LockOverlay(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private var shownText = ""

    fun show(title: String, action: String, onClick: () -> Unit) {
        if (!Settings.canDrawOverlays(context)) return
        if (root != null && shownText == title + action) return
        hide()
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
            setBackgroundColor(Color.rgb(16, 20, 24))
            addView(TextView(context).apply {
                text = title
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 48)
            })
            addView(Button(context).apply {
                text = action
                textSize = 18f
                setOnClickListener { hide(); onClick() }
            })
        }
        @Suppress("DEPRECATION")
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            type, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.OPAQUE
        )
        runCatching { wm.addView(view, params) }.onSuccess { root = view; shownText = title + action }
    }

    fun hide() {
        root?.let { runCatching { wm.removeView(it) } }
        root = null
    }
}
