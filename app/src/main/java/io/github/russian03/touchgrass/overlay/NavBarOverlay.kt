package io.github.russian03.touchgrass.overlay

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.russian03.touchgrass.core.snapshot.Bounds

/**
 * La barra de navegación propia de Instagram: una ventana `TYPE_ACCESSIBILITY_OVERLAY` de lado a lado y hasta el
 * borde de abajo (menos la zona del gesto de salir, que queda libre), como la barra clásica de la app, que tapa del
 * todo la pastilla de Instagram. Los toques de la
 * barra no llegan a Instagram. Con la barra activa coge el foco, para que el atrás (gesto o botón) no saque de
 * «Siguiendo»: se queda en la barra y no hace nada. Además pone escudos del color de la cabecera (p. ej. sobre la
 * flecha de volver, que llevaría a «Para ti»): se ve, pero no se puede tocar. Y pinta del color de la barra
 * la franja libre de abajo, para que no se vea moverse lo que hay detrás.
 *
 * Montar la interfaz tarda, y se notaba como un tirón al cambiar de pantalla. Por eso la ventana se prepara de
 * antemano ([prepare]), invisible y sin tocar nada, y solo se muestra u oculta. Mientras se ve la pantalla de espera
 * la barra sigue ahí, quieta y sin que se pueda pulsar ([freeze]), con la marca deslizándose al destino: la pantalla
 * de espera solo cubre lo de arriba, así que la barra no se tapa ni se vuelve a dibujar nunca.
 */
internal class NavBarOverlay(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var bar: KeyTrap? = null
    private var params: WindowManager.LayoutParams? = null
    private var shields: List<View> = emptyList()
    private var shieldZones: List<Bounds> = emptyList()
    private var fill: View? = null
    private var fillParams: WindowManager.LayoutParams? = null
    private var dark = false
    private var owner: OverlayLifecycleOwner? = null
    private var backCallback: Any? = null
    private var placed: Bounds? = null
    private var shown = false
    private var focusable = false

    private val selected = mutableStateOf<NavTab?>(null)
    private val actions = mutableStateOf(NO_ACTIONS)
    private val inert = mutableStateOf(true)

    /** Si la barra se ve ahora (preparada pero invisible no cuenta). */
    val isShowing: Boolean get() = shown

    /** Dónde empieza la barra por arriba, para que la pantalla de espera cubra justo lo que queda encima. */
    fun top(over: Bounds?): Int = frame(over).y

    /** Deja lista la ventana, invisible y sin tocar nada. Si ya está, solo la recoloca sobre [over]. */
    fun prepare(over: Bounds?) {
        if (bar == null) {
            create(over)
        } else if (over != placed) {
            move(over)
        }
    }

    /**
     * Muestra la barra activa, con los botones de [actions] y marcado el botón [tab], sobre la barra real de la app
     * ([over]); y ajusta los escudos de [zones]. Si ya se ve, solo mueve la marca y lo que haya cambiado.
     */
    fun show(zones: List<Bounds>, actions: NavBarActions, tab: NavTab?, over: Bounds? = null) {
        // Los botones leen el estado del servicio al pulsarse, así que basta con ponerlos una vez: reasignarlos en cada
        // mirada repintaría la barra sin motivo.
        if (this.actions.value === NO_ACTIONS) this.actions.value = actions
        present(tab, over, active = true)
        syncShields(zones)
    }

    /** Muestra la barra quieta y sin poder pulsarla (mientras dura la pantalla de espera), con la marca en [tab]. */
    fun freeze(tab: NavTab?, over: Bounds? = null) {
        present(tab, over, active = false)
        syncShields(emptyList())
    }

    private fun present(tab: NavTab?, over: Bounds?, active: Boolean) {
        prepare(over)
        val root = bar ?: return
        val current = params ?: return
        selected.value = tab
        inert.value = !active
        // Activa: con foco, para tragarse el atrás. Quieta: sin foco, para que lo tenga la pantalla de espera.
        val wanted = active
        if (shown && focusable == wanted) return
        shown = true
        focusable = wanted
        current.flags = if (wanted) SHOWN_FLAGS else SHOWN_FLAGS or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        root.alpha = 1f
        fill?.alpha = 1f
        update(root, current)
    }

    /** Esconde la barra y los escudos, pero la deja preparada para volver a mostrarla al instante. */
    fun hide() {
        shields.forEach(::removeView)
        shields = emptyList()
        shieldZones = emptyList()
        val root = bar ?: return
        val current = params ?: return
        if (!shown) return
        shown = false
        root.alpha = 0f
        fill?.alpha = 0f
        current.flags = HIDDEN_FLAGS
        update(root, current)
    }

    /** Quita la ventana del todo: al salir de la app no debe quedar ninguna ventana puesta. */
    fun release() {
        hide()
        fill?.let(::removeView)
        fill = null
        fillParams = null
        val root = bar ?: return
        unregisterBack(root)
        bar = null
        params = null
        owner?.destroy()
        owner = null
        removeView(root)
    }

    private fun create(over: Bounds?) {
        val lifecycle = OverlayLifecycleOwner().also { it.start() }
        dark =
            service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val frame = frame(over)
        val root = KeyTrap().apply {
            setViewTreeLifecycleOwner(lifecycle)
            setViewTreeSavedStateRegistryOwner(lifecycle)
            alpha = 0f
            addView(
                ComposeView(service).apply {
                    setContent {
                        NavBarContent(dark, actions.value, selected.value, inert.value)
                    }
                },
            )
        }
        val layout =
            WindowManager.LayoutParams(
                frame.width,
                frame.height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                HIDDEN_FLAGS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = frame.x
                y = frame.y
            }
        windowManager.addView(root, layout)
        registerBack(root)
        bar = root
        params = layout
        owner = lifecycle
        placed = over
        placeFill(frame)
    }

    /** Recoloca la barra ya preparada sobre [over]. */
    private fun move(over: Bounds?) {
        val root = bar ?: return
        val current = params ?: return
        val frame = frame(over)
        current.width = frame.width
        current.height = frame.height
        current.x = frame.x
        current.y = frame.y
        update(root, current)
        placed = over
        placeFill(frame)
    }

    /**
     * La franja libre bajo la barra (la zona del gesto de salir) se pinta del color de la barra: sin eso se ve moverse
     * lo que hay debajo de Instagram. No recibe toques, así que el gesto de salir de la app funciona igual. Con botones
     * de navegación no hay franja que pintar: esa zona es la barra del sistema.
     */
    private fun placeFill(frame: NavFrame) {
        val metrics = service.resources.displayMetrics
        val gap =
            NavPlacement.gap(frame, NavPlacement.screenHeight(windowManager, metrics.heightPixels))
                .takeIf { NavPlacement.gestureNavigation(service, windowManager) && it.height > 0 }
        val view = fill
        if (gap == null) {
            view?.let(::removeView)
            fill = null
            fillParams = null
            return
        }
        if (view == null) {
            val created =
                View(service).apply {
                    setBackgroundColor(if (dark) Color.BLACK else Color.WHITE)
                    alpha = if (shown) 1f else 0f
                }
            val layout =
                WindowManager.LayoutParams(
                    gap.width,
                    gap.height,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    HIDDEN_FLAGS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = gap.x
                    y = gap.y
                }
            windowManager.addView(created, layout)
            fill = created
            fillParams = layout
        } else {
            val layout = fillParams ?: return
            layout.width = gap.width
            layout.height = gap.height
            layout.x = gap.x
            layout.y = gap.y
            update(view, layout)
        }
    }

    private fun frame(over: Bounds?): NavFrame {
        val metrics = service.resources.displayMetrics
        return NavPlacement.frame(
            over,
            metrics.widthPixels,
            NavPlacement.screenHeight(windowManager, metrics.heightPixels),
            NavPlacement.bottomInset(windowManager, metrics.density),
            metrics.density,
        )
    }

    /** Un escudo por zona; si las zonas cambian, se rehacen. */
    private fun syncShields(zones: List<Bounds>) {
        if (zones == shieldZones) return
        shields.forEach(::removeView)
        shields = zones.map { zone ->
            val view = View(service)
            val layout =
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
            windowManager.addView(view, layout)
            view
        }
        shieldZones = zones
    }

    private fun update(target: View, current: WindowManager.LayoutParams) {
        try {
            windowManager.updateViewLayout(target, current)
        } catch (_: IllegalArgumentException) {
            // Ya no estaba en el WindowManager.
        }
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

    private companion object {
        val NO_ACTIONS = NavBarActions({}, {}, {}, {}, {}, {})

        /** Visible: recibe los toques de su zona (los de fuera siguen yendo a Instagram). */
        const val SHOWN_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        /** Preparada pero escondida: no recibe toques ni foco, así que Instagram se usa como si no estuviera. */
        const val HIDDEN_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    }
}
