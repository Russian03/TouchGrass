package io.github.russian03.touchgrass.overlay

import android.accessibilityservice.AccessibilityService
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.russian03.touchgrass.core.snapshot.Bounds
import io.github.russian03.touchgrass.ui.theme.SproutGreen

/**
 * Pantalla de espera mientras se lleva al usuario a «Siguiendo» (o a otra pestaña desde la barra propia): una ventana
 * a pantalla completa, blanca y con una ruedita de carga en el centro, que se traga los toques y los deslizamientos y
 * esconde lo que cambia debajo. Encima del blanco se ven los iconos de la barra propia, quietos y sin pastilla,
 * en el mismo sitio que la barra, para que al cargar no desaparezcan. Con `blockBack` coge además el foco, para que el atrás (botón o gesto del borde) no
 * llegue a Instagram: se queda en esta ventana y no hace nada. Sin él (cuando se va a escribir en Buscar) no toca
 * el foco, porque el teclado lo necesita. Deja libre una columna de un píxel en el borde izquierdo, porque Android
 * deja de dar la pantalla de Instagram al servicio si una ventana la tapa entera.
 */
internal class WaitOverlay(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var backCallback: Any? = null
    private val handler = Handler(Looper.getMainLooper())
    private var regrab: Runnable? = null
    private var owner: OverlayLifecycleOwner? = null

    val isShowing: Boolean get() = view != null

    /** Pone la pantalla de espera (si ya estaba, no hace nada), con los iconos de la barra sobre [over]. */
    fun show(blockBack: Boolean, over: Bounds? = null) {
        if (view != null) return
        val metrics = service.resources.displayMetrics
        val spinnerSize = (SPINNER_DP * metrics.density).toInt()
        val lifecycle = OverlayLifecycleOwner().also { it.start() }
        val root =
            KeyTrap().apply {
                setViewTreeLifecycleOwner(lifecycle)
                setViewTreeSavedStateRegistryOwner(lifecycle)
                setBackgroundColor(Color.WHITE)
                // Se traga todos los toques: así no llegan a Instagram ni los toques ni los deslizamientos.
                setOnTouchListener { _, _ -> true }
                addView(
                    ProgressBar(service).apply {
                        isIndeterminate = true
                        indeterminateTintList = ColorStateList.valueOf(SproutGreen.toArgb())
                    },
                    FrameLayout.LayoutParams(spinnerSize, spinnerSize, Gravity.CENTER),
                )
                addView(
                    ComposeView(service).apply { setContent { NavBarContent(false, NO_ACTIONS, iconsOnly = true) } },
                    iconsParams(over),
                )
            }
        var flags =
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!blockBack) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val params =
            WindowManager.LayoutParams(
                service.resources.displayMetrics.widthPixels - 1,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,
                PixelFormat.OPAQUE,
            ).apply { gravity = Gravity.TOP or Gravity.END }
        // Que las coordenadas de pantalla valgan también bajo la muesca de la cámara.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        windowManager.addView(root, params)
        view = root
        owner = lifecycle
        if (blockBack) registerBack(root)
    }

    /** Dónde van los iconos dentro de la ventana, que empieza un píxel a la derecha del borde izquierdo. */
    private fun iconsParams(over: Bounds?): FrameLayout.LayoutParams {
        val metrics = service.resources.displayMetrics
        if (over == null) {
            return FrameLayout.LayoutParams(
                NavPlacement.fallbackWidth(metrics.widthPixels, metrics.density),
                NavPlacement.fallbackHeight(metrics.density),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = NavPlacement.fallbackBottom(windowManager, metrics.density) }
        }
        val frame = NavPlacement.over(over, metrics.widthPixels, metrics.density)
        return FrameLayout.LayoutParams(frame.width, frame.height, Gravity.TOP or Gravity.START).apply {
            leftMargin = frame.x - 1
            topMargin = frame.y
        }
    }

    /**
     * Hace [action] (un atrás del propio servicio) sin que la tape esta ventana: le quita el foco un momento, para que
     * el atrás llegue a Instagram, y se lo devuelve poco después. Sin foco puesto, lo hace al momento.
     */
    fun passBack(action: () -> Unit) {
        val target = view
        val params = target?.layoutParams as? WindowManager.LayoutParams
        if (target == null || params == null || params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0) {
            action()
            return
        }
        setFocusable(target, params, false)
        handler.postDelayed(action, RELEASE_MS)
        regrab?.let(handler::removeCallbacks)
        val grab = Runnable {
            regrab = null
            if (view === target) setFocusable(target, params, true)
        }
        regrab = grab
        handler.postDelayed(grab, REGRAB_MS)
    }

    private fun setFocusable(target: View, params: WindowManager.LayoutParams, focusable: Boolean) {
        params.flags =
            if (focusable) {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            } else {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
        try {
            windowManager.updateViewLayout(target, params)
        } catch (_: IllegalArgumentException) {
            // Ya no estaba en el WindowManager.
        }
    }

    /** Quita la pantalla de espera. */
    fun hide() {
        val target = view ?: return
        regrab?.let(handler::removeCallbacks)
        regrab = null
        view = null
        owner?.destroy()
        owner = null
        unregisterBack(target)
        try {
            windowManager.removeViewImmediate(target)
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

    /** Raíz de la pantalla de espera: se traga la tecla atrás. */
    private inner class KeyTrap : FrameLayout(service) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean =
            if (event.keyCode == KeyEvent.KEYCODE_BACK) true else super.dispatchKeyEvent(event)
    }

    private companion object {
        val NO_ACTIONS = NavBarActions({}, {}, {}, {}, {}, {})
        const val SPINNER_DP = 44

        /** Lo que se espera a que Instagram recupere el foco antes de un atrás propio. */
        const val RELEASE_MS = 120L

        /** Cuándo se vuelve a tomar el foco tras ese atrás. */
        const val REGRAB_MS = 700L
    }
}
