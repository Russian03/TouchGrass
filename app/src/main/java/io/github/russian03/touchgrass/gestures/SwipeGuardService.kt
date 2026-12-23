package io.github.russian03.touchgrass.gestures

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.TouchInteractionController
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.annotation.RequiresApi
import io.github.russian03.touchgrass.R
import io.github.russian03.touchgrass.core.snapshot.ScreenSnapshot
import io.github.russian03.touchgrass.overlay.NavPlacement
import io.github.russian03.touchgrass.service.SnapshotBuilder
import java.util.concurrent.Executors

/**
 * «Sin deslizar»: servicio opcional que, con Instagram delante, recibe el dedo antes que la app. Los
 * deslizamientos verticales y las pulsaciones largas se entregan tal cual, los horizontales se tragan y los toques se
 * repiten. Eso vale en las pantallas principales; en el resto solo se miran los bordes, para que el gesto de atrás
 * (deslizar desde un lateral) no funcione en ninguna pantalla. No guarda ni envía nada.
 *
 * Usa el modo de exploración táctil, así que un fallo aquí podría dejar la pantalla sin responder. Salidas:
 * pulsar bajar volumen tres veces lo apaga y cualquier error también. Con un lector de pantalla activado no
 * hace nada, para no estorbarle. Mientras hay tiempo pedido tampoco actúa (se lo dice el servicio de bloqueo).
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class SwipeGuardService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())

    // Leer el árbol de Instagram ocupa decenas de milisegundos: en el hilo principal retrasaba los toques y un
    // deslizamiento rápido llegaba ya levantado, con la app esperando el final (se contaba como pulsación larga).
    private val reader = Executors.newSingleThreadExecutor()
    private var reading = false
    private var readAgain = false
    private var stopped = false
    private var controller: TouchInteractionController? = null
    private var sorter: GestureSorter? = null
    private var startX = 0f
    private var startY = 0f
    private var downAt = 0L
    private var replaying = false
    private var exploring = false
    private var mainScreen = false
    private var searching = false
    private var keyboardTop: Int? = null
    private var tabsBottom: Int? = null
    private var refreshPending = false
    private var presses = emptyList<Long>()
    private var focusStroke: Int? = null
    private var focusColor = 0

    private var freeUntil = 0L
    private val freeEndRunnable = Runnable { guard(::refresh) }
    private val blockerReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = guard {
                if (intent.action == TouchSignal.FREE) onFreeTime(intent.getLongExtra(TouchSignal.EXTRA_MS, 0))
            }
        }

    private val holdRunnable = Runnable { guard { if (sorter?.hold() == Verdict.PASS) delegate() } }
    private val replayEndRunnable = Runnable { replaying = false }
    private val refreshRunnable =
        object : Runnable {
            override fun run() {
                // Leer la pantalla ocupa el hilo: con el dedo apoyado y sin decidir, retrasaría ver que se mueve
                // y el deslizamiento acabaría contando como pulsación larga.
                if (sorter != null && SystemClock.uptimeMillis() - downAt < MAX_DEFER_MS) {
                    handler.postDelayed(this, REFRESH_MS)
                    return
                }
                refreshPending = false
                refresh()
            }
        }

    private val callback =
        object : TouchInteractionController.Callback {
            override fun onMotionEvent(event: MotionEvent) = guard { onTouch(event) }

            override fun onStateChanged(state: Int) = Unit
        }

    override fun onServiceConnected() {
        super.onServiceConnected()
        controller =
            getTouchInteractionController(Display.DEFAULT_DISPLAY).also { it.registerCallback(mainExecutor, callback) }
        if (!screenReaderOn()) hideFocusHighlight()
        registerReceiver(blockerReceiver, IntentFilter(TouchSignal.FREE), Context.RECEIVER_NOT_EXPORTED)
        refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Instagram manda decenas de eventos por segundo: se mira a un ritmo fijo, no cuando se calman.
        if (refreshPending) return
        refreshPending = true
        handler.postDelayed(refreshRunnable, REFRESH_MS)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || !exploring) return false
        if (event.action != KeyEvent.ACTION_DOWN) return false
        // Tres pulsaciones seguidas: una sola es solo bajar el volumen y no debe apagar nada.
        val now = event.eventTime
        presses = presses.filter { now - it < PRESS_WINDOW_MS } + now
        if (presses.size < PRESSES_TO_STOP) return false
        shutDown()
        return true
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        stopped = true
        reader.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        restoreFocusHighlight()
        // Solo está registrado si el servicio llegó a conectarse.
        if (controller != null) unregisterReceiver(blockerReceiver)
        controller?.unregisterAllCallbacks()
        super.onDestroy()
    }

    /** Con exploración táctil, Android recuadra en verde lo que tiene el foco de accesibilidad. */
    private fun hideFocusHighlight() {
        val manager = getSystemService(AccessibilityManager::class.java)
        focusStroke = manager.accessibilityFocusStrokeWidth
        focusColor = manager.accessibilityFocusColor
        setAccessibilityFocusAppearance(0, Color.TRANSPARENT)
    }

    private fun restoreFocusHighlight() {
        focusStroke?.let { setAccessibilityFocusAppearance(it, focusColor) }
        focusStroke = null
    }

    private fun screenReaderOn(): Boolean = getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN)
        .isNotEmpty()

    /** Lo que se ha leído de la pantalla, listo para aplicar en el hilo principal. */
    private class Reading(val seen: ScreenSnapshot?, val tabsBottom: Int?, val keyboardTop: Int?)

    /** Mira la pantalla (fuera del hilo principal) y, al acabar, aplica el resultado. Una lectura a la vez. */
    private fun refresh() {
        if (stopped) return
        if (reading) {
            readAgain = true
            return
        }
        reading = true
        reader.execute {
            val read = runCatching { read() }.getOrNull()
            handler.post {
                reading = false
                if (!stopped) {
                    read?.let { guard { apply(it) } }
                    if (readAgain) {
                        readAgain = false
                        refresh()
                    }
                }
            }
        }
    }

    private fun read(): Reading {
        // Las ventanas de TouchGrass (barra, pantalla de espera) pueden ser la «ventana activa»: se mira la ventana
        // de aplicación de más arriba.
        val app = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.root
        val shadeOpen = rootInActiveWindow?.packageName?.toString() == SYSTEM_UI
        val usable =
            getSystemService(PowerManager::class.java).isInteractive &&
                !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
                !screenReaderOn()
        val keyboard =
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                ?.let { window -> Rect().also(window::getBoundsInScreen).top }
        val instagram = app?.takeIf { usable && !shadeOpen && it.packageName?.toString() == INSTAGRAM }
        val seen = instagram?.let { SnapshotBuilder.build(it) }
        if (seen != null) {
            findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                ?.performAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
        }
        return Reading(seen, instagram?.let(::tabsBottomOf), keyboard)
    }

    /**
     * Enciende el modo táctil con cualquier pantalla de Instagram delante: en las principales se traga todo deslizamiento
     * lateral y en el resto solo los que salen de los bordes (el gesto de atrás).
     */
    private fun apply(read: Reading) {
        val seen = read.seen
        keyboardTop = read.keyboardTop
        tabsBottom = read.tabsBottom
        mainScreen = seen != null && isMainScreen(seen)
        searching = seen != null && isSearchScreen(seen)
        val free = SystemClock.elapsedRealtime() < freeUntil
        setExploring(!free && seen != null)
    }

    /** Dónde acaban las pestañas de Instagram: por debajo, en la barra de gestos, tampoco se traga nada. */
    private fun tabsBottomOf(root: AccessibilityNodeInfo): Int? = TABS.mapNotNull { id ->
        root.findAccessibilityNodeInfosByViewId("$INSTAGRAM:id/$id")
            .firstOrNull { it.isVisibleToUser }
            ?.let { node -> Rect().also(node::getBoundsInScreen).bottom }
    }.maxOrNull()

    private fun setExploring(on: Boolean) {
        if (on == exploring) return
        exploring = on
        serviceInfo =
            serviceInfo.apply {
                val touch =
                    AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE or
                        AccessibilityServiceInfo.FLAG_SERVICE_HANDLES_DOUBLE_TAP
                flags = if (on) flags or touch else flags and touch.inv()
            }
    }

    private fun onTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDown(event.rawX, event.rawY)
            MotionEvent.ACTION_POINTER_DOWN -> if (sorter?.hold() == Verdict.PASS) delegate()
            MotionEvent.ACTION_MOVE ->
                when (sorter?.move(event.rawX, event.rawY)) {
                    Verdict.PASS -> delegate()
                    Verdict.BLOCK -> handler.removeCallbacks(holdRunnable)
                    else -> Unit
                }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(holdRunnable)
                // Un gesto muy rápido puede levantarse lejos sin un movimiento previo: no es un toque.
                sorter?.move(event.rawX, event.rawY)
                val verdict = sorter?.up()
                sorter = null
                if (verdict == Verdict.TAP) replayTap()
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(holdRunnable)
                sorter = null
            }
        }
    }

    private fun onDown(x: Float, y: Float) {
        handler.removeCallbacks(holdRunnable)
        sorter = null
        downAt = SystemClock.uptimeMillis()
        val zones = passZones()
        // El toque repetido puede volver por aquí: se entrega y no se vuelve a repetir nunca.
        if (replaying || zones.contains(x, y)) {
            delegate()
            return
        }
        // Fuera de las pantallas principales solo importan los bordes (un deslizamiento desde ahí es el gesto de
        // atrás) y, en la búsqueda, las pulsaciones largas.
        val edge = zones.inSide(x)
        if (!mainScreen && !edge && !searching) {
            delegate()
            return
        }
        startX = x
        startY = y
        sorter =
            GestureSorter(
                x,
                y,
                ViewConfiguration.get(this).scaledTouchSlop.toFloat(),
                blockSideways = mainScreen || edge,
                blockHold = searching,
            )
        handler.postDelayed(holdRunnable, HOLD_MS)
    }

    /** Entrega a la app lo que queda del gesto. */
    private fun delegate() {
        handler.removeCallbacks(holdRunnable)
        sorter = null
        try {
            controller?.requestDelegating()
        } catch (e: IllegalStateException) {
            // El dedo ya se había levantado.
            Log.w(TAG, "no se pudo entregar el gesto", e)
        }
    }

    private fun replayTap() {
        val path = Path().apply { moveTo(startX.coerceAtLeast(0f), startY.coerceAtLeast(0f)) }
        val tap =
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, TAP_MS))
                .build()
        replaying = true
        handler.removeCallbacks(replayEndRunnable)
        handler.postDelayed(replayEndRunnable, REPLAY_GUARD_MS)
        if (!dispatchGesture(tap, null, null)) Log.w(TAG, "no se pudo repetir el toque")
    }

    /** Con tiempo pedido se puede deslizar: no se actúa hasta que se acabe. */
    private fun onFreeTime(ms: Long) {
        freeUntil = SystemClock.elapsedRealtime() + ms
        handler.removeCallbacks(freeEndRunnable)
        if (ms > 0) handler.postDelayed(freeEndRunnable, ms)
        refresh()
    }

    private fun passZones(): PassZones {
        val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val density = resources.displayMetrics.density
        return PassZones(
            width = bounds.width(),
            height = bounds.height(),
            // Con botones de navegación no hay gesto de atrás: no hay borde que vigilar.
            sidePx = backGesturePx(),
            topPx = (TOP_DP * density).toInt(),
            bottomPx = tabsBottom?.let { bounds.height() - it } ?: (BOTTOM_DP * density).toInt(),
            keyboardTop = keyboardTop,
        )
    }

    /**
     * Lo ancho que es el borde donde empieza el gesto de atrás. Algunos móviles no dan esa medida a un servicio de
     * accesibilidad (llega 0): con navegación por gestos se usa una medida fija, algo mayor que la normal.
     */
    private fun backGesturePx(): Int {
        val manager = getSystemService(WindowManager::class.java)
        val gestures = manager.maximumWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.systemGestures())
        val fixed =
            if (NavPlacement.gestureNavigation(
                    this,
                    manager,
                )
            ) {
                (EDGE_DP * resources.displayMetrics.density).toInt()
            } else {
                0
            }
        return maxOf(gestures.left, gestures.right, fixed)
    }

    /** Ante cualquier error se apaga el servicio: es preferible a dejar la pantalla sin responder. */
    @Suppress("TooGenericExceptionCaught")
    private fun guard(block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeException) {
            Log.e(TAG, "error, se apaga", e)
            shutDown()
        }
    }

    private fun shutDown() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        restoreFocusHighlight()
        setExploring(false)
        Toast.makeText(this, R.string.swipe_guard_off, Toast.LENGTH_LONG).show()
        disableSelf()
    }

    private companion object {
        const val TAG = "SwipeGuard"
        const val INSTAGRAM = "com.instagram.android"
        val TABS = listOf("feed_tab", "clips_tab", "direct_tab", "search_tab", "profile_tab")
        const val SYSTEM_UI = "com.android.systemui"
        const val REFRESH_MS = 150L
        const val HOLD_MS = 300L
        const val MAX_DEFER_MS = 1_000L
        const val TAP_MS = 20L
        const val REPLAY_GUARD_MS = 250L
        const val PRESSES_TO_STOP = 3
        const val PRESS_WINDOW_MS = 2_000L
        const val TOP_DP = 40
        const val EDGE_DP = 36
        const val BOTTOM_DP = 16
    }
}
