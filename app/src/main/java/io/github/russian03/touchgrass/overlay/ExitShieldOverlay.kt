package io.github.russian03.touchgrass.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import io.github.russian03.touchgrass.core.blocking.ExitZone

/**
 * Escudos transparentes sobre los botones que sacan de una pantalla (la flecha de volver de la búsqueda, la cruz de
 * crear). Se tragan el toque y, al soltar, avisan con el identificador del botón: así el servicio pone la pantalla de
 * espera antes de que Instagram cambie y después pulsa el botón de verdad. No tienen foco: no molestan al teclado.
 */
internal class ExitShieldOverlay(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var views: List<View> = emptyList()
    private var shown: List<ExitZone> = emptyList()

    /** Pone un escudo por zona (si las zonas son las mismas que ya hay, no hace nada). */
    fun show(zones: List<ExitZone>, onTap: (String) -> Unit) {
        if (zones == shown && views.isNotEmpty()) return
        hide()
        views = zones.map { zone ->
            val bounds = zone.bounds
            val view =
                View(service).apply {
                    setOnTouchListener { _, event ->
                        if (event.actionMasked == MotionEvent.ACTION_UP) onTap(zone.viewId)
                        true
                    }
                }
            val params =
                WindowManager.LayoutParams(
                    bounds.right - bounds.left,
                    bounds.height,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = bounds.left
                    y = bounds.top
                }
            windowManager.addView(view, params)
            view
        }
        shown = zones
    }

    /** Quita los escudos. */
    fun hide() {
        views.forEach { view ->
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: IllegalArgumentException) {
                // Ya no estaba en el WindowManager.
            }
        }
        views = emptyList()
        shown = emptyList()
    }
}
