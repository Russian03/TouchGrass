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
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.ui.graphics.toArgb
import io.github.russian03.touchgrass.ui.theme.SproutGreen

/**
 * Pantalla de espera mientras se lleva al usuario a «Siguiendo» (o a otra pestaña desde la barra propia): una ventana
 * blanca con una ruedita de carga en el centro, que se traga los toques y los deslizamientos y esconde lo que cambia
 * debajo. Cubre toda la pantalla salvo la barra propia, que se queda debajo, quieta y sin tocarla. Con `blockBack`
 * coge además el foco, para que el atrás (botón o gesto del borde) no llegue a Instagram: se queda en esta ventana y
 * no hace nada. Sin él (cuando se va a escribir en Buscar) no toca el foco, porque el teclado lo necesita. Deja libre
 * una columna de un píxel en el borde izquierdo, porque Android deja de dar la pantalla de Instagram al servicio si
 * una ventana la tapa entera.
 */
internal class WaitOverlay(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var backCallback: Any? = null
    private val handler = Handler(Looper.getMainLooper())
    private var regrab: Runnable? = null
    private var drawn = false
    private val waiting = mutableListOf<() -> Unit>()
    private val markDrawn = Runnable { becomeDrawn() }

    val isShowing: Boolean get() = view != null

    /** Si la pantalla de espera ya se ha dibujado (o no hay ninguna puesta): se puede tocar lo de debajo. */
    val isDrawn: Boolean get() = view == null || drawn

    /** Pone la pantalla de espera hasta [height] píxeles desde arriba (la barra propia va debajo). Si ya está, nada. */
    fun show(blockBack: Boolean, height: Int) {
        if (view != null) return
        val spinnerSize = (SPINNER_DP * service.resources.displayMetrics.density).toInt()
        val root =
            KeyTrap().apply {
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
            }
        var flags =
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!blockBack) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val params =
            WindowManager.LayoutParams(
                service.resources.displayMetrics.widthPixels - 1,
                height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,
                PixelFormat.OPAQUE,
            ).apply { gravity = Gravity.TOP or Gravity.END }
        // Que empiece en el borde de arriba de la pantalla también bajo la muesca de la cámara.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        drawn = false
        windowManager.addView(root, params)
        view = root
        if (blockBack) registerBack(root)
        // Añadir la ventana no la dibuja: se espera a su primer cuadro y a que el sistema lo componga.
        root.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    root.viewTreeObserver.removeOnPreDrawListener(this)
                    handler.postDelayed(markDrawn, COMPOSE_MS)
                    return true
                }
            },
        )
        handler.postDelayed(markDrawn, DRAW_MAX_MS)
    }

    /** Hace [action] cuando la pantalla de espera ya se ve; si no hay ninguna puesta, al momento. */
    fun afterDrawn(action: () -> Unit) {
        if (isDrawn) action() else waiting += action
    }

    private fun becomeDrawn() {
        if (view == null || drawn) return
        drawn = true
        val actions = waiting.toList()
        waiting.clear()
        actions.forEach { it() }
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
        handler.removeCallbacks(markDrawn)
        waiting.clear()
        drawn = false
        view = null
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
        const val SPINNER_DP = 44

        /** Tras el primer cuadro, lo que tarda el sistema en ponerlo en pantalla. */
        const val COMPOSE_MS = 40L

        /** Si el primer cuadro no llega, se da por dibujada pasado este tiempo. */
        const val DRAW_MAX_MS = 200L

        /** Lo que se espera a que Instagram recupere el foco antes de un atrás propio. */
        const val RELEASE_MS = 120L

        /** Cuándo se vuelve a tomar el foco tras ese atrás. */
        const val REGRAB_MS = 700L
    }
}
