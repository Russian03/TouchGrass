package io.github.russian03.touchgrass.overlay

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.russian03.touchgrass.core.snapshot.Bounds

/**
 * La barra de navegación propia de «Siguiendo» (en Instagram 454 esa pantalla no tiene barra): una ventana
 * `TYPE_ACCESSIBILITY_OVERLAY` pegada abajo, con la forma de la pastilla de Instagram. Solo traga los toques de la
 * propia barra; lo demás llega a Instagram. Coge el foco del teclado para que el atrás (gesto o botón) no saque de
 * «Siguiendo»: se queda en la barra y no hace nada. Además pone escudos transparentes (p. ej. sobre la flecha de
 * volver, que llevaría a «Para ti») que no dejan tocar lo que tapan.
 */
internal class NavBarOverlay(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var bar: View? = null
    private var shields: List<View> = emptyList()
    private var shieldZones: List<Bounds> = emptyList()
    private var owner: OverlayLifecycleOwner? = null
    private var backCallback: Any? = null
    private var placed: Bounds? = null

    val isShowing: Boolean get() = bar != null

    /**
     * Pone la barra con los botones de [actions], justo sobre la barra real de la app si se conoce ([over]). Si ya
     * estaba, solo ajusta los escudos de [zones] y la posición.
     */
    fun show(zones: List<Bounds>, actions: NavBarActions, over: Bounds? = null) {
        if (bar == null) {
            addBar(actions, over)
        } else if (over != placed) {
            moveBar(over)
        }
        syncShields(zones)
    }

    /** Quita la barra y los escudos. */
    fun hide() {
        bar?.let { view ->
            unregisterBack(view)
            removeView(view)
        }
        bar = null
        shields.forEach(::removeView)
        shields = emptyList()
        shieldZones = emptyList()
        owner?.destroy()
        owner = null
    }

    private fun addBar(actions: NavBarActions, over: Bounds?) {
        val lifecycle = OverlayLifecycleOwner().also { it.start() }
        val dark =
            service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        val view = KeyTrap().apply {
            setViewTreeLifecycleOwner(lifecycle)
            setViewTreeSavedStateRegistryOwner(lifecycle)
            addView(ComposeView(service).apply { setContent { NavBarContent(dark, actions) } })
        }
        val params =
            WindowManager.LayoutParams(
                0,
                0,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                // Con foco para recibir el atrás; los toques de fuera siguen yendo a Instagram.
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { place(this, over) }
        windowManager.addView(view, params)
        registerBack(view)
        bar = view
        owner = lifecycle
        placed = over
    }

    /** Recoloca la barra ya puesta sobre [over]. */
    private fun moveBar(over: Bounds?) {
        val view = bar ?: return
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        place(params, over)
        windowManager.updateViewLayout(view, params)
        placed = over
    }

    /**
     * Pone [params] encima de la barra real de la app, que cubre [over] (las pestañas medidas). Si no se ha medido
     * todavía, abajo y centrada, con el tamaño de siempre.
     */
    private fun place(params: WindowManager.LayoutParams, over: Bounds?) {
        val metrics = service.resources.displayMetrics
        if (over == null) {
            params.width = NavPlacement.fallbackWidth(metrics.widthPixels, metrics.density)
            params.height = NavPlacement.fallbackHeight(metrics.density)
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.x = 0
            params.y = NavPlacement.fallbackBottom(windowManager, metrics.density)
            return
        }
        val frame = NavPlacement.over(over, metrics.widthPixels, metrics.density)
        params.width = frame.width
        params.height = frame.height
        params.gravity = Gravity.TOP or Gravity.START
        params.x = frame.x
        params.y = frame.y
    }

    /** Un escudo por zona; si las zonas cambian, se rehacen. */
    private fun syncShields(zones: List<Bounds>) {
        if (zones == shieldZones) return
        shields.forEach(::removeView)
        shields = zones.map { zone ->
            val view = View(service)
            val params =
                WindowManager.LayoutParams(
                    zone.right - zone.left,
                    zone.height,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = zone.left
                    y = zone.top
                }
            windowManager.addView(view, params)
            view
        }
        shieldZones = zones
    }

    private fun removeView(view: View) {
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // Ya no estaba en el WindowManager.
        }
    }

    /** Atrás por el atrás predictivo (Android 13+); si no, llega como tecla a [KeyTrap]. En los dos casos no hace nada. */
    private fun registerBack(target: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val callback = OnBackInvokedCallback { }
        target.findOnBackInvokedDispatcher()
            ?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        backCallback = callback
    }

    private fun unregisterBack(target: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val callback = backCallback as? OnBackInvokedCallback ?: return
        target.findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(callback)
        backCallback = null
    }

    /** Raíz de la barra: se traga la tecla atrás. */
    private inner class KeyTrap : FrameLayout(service) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean =
            if (event.keyCode == KeyEvent.KEYCODE_BACK) true else super.dispatchKeyEvent(event)
    }
}
