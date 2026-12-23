package io.github.russian03.touchgrass.overlay

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowManager
import io.github.russian03.touchgrass.core.snapshot.Bounds

/** Dónde va la barra propia: esquina superior izquierda y tamaño, en píxeles de pantalla. */
internal class NavFrame(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Dónde se pone la barra propia: una barra normal, como la clásica de Instagram, de lado a lado. Termina un poco antes
 * del borde de abajo, dejando libre la zona del gesto de salir de la app (o la de los botones del sistema), y tapa
 * del todo la pastilla de la app: así la pantalla de espera solo tiene que cubrir lo que queda encima.
 */
internal object NavPlacement {
    private const val OVER_TOP_DP = 10
    private const val COVER_BELOW_DP = 4
    private const val MIN_CONTENT_DP = 56

    /** Sin medida todavía de la barra real: una barra de tamaño normal. */
    private const val FALLBACK_CONTENT_DP = 72

    /** Lo mínimo que se deja libre abajo, aunque el sistema no diga nada, para poder deslizar hacia fuera. */
    private const val MIN_GAP_DP = 24
    private const val FALLBACK_INSET_DP = 24

    /** Valor de `navigation_mode` cuando el sistema usa gestos (0 son tres botones y 1 dos botones). */
    private const val GESTURE_MODE = 2

    /**
     * La barra, tapando la barra real de la app, que cubre [over] (las pestañas medidas): empieza un poco por encima
     * de ella y acaba dejando libre abajo [bottomInset] (la zona del sistema), con un mínimo. Si la pastilla real
     * llega más abajo, la barra baja lo justo para taparla. Sin medida ([over] `null`), una barra de tamaño normal.
     */
    fun frame(over: Bounds?, screenWidth: Int, screenHeight: Int, bottomInset: Int, density: Float): NavFrame {
        val gap = maxOf(bottomInset, dp(MIN_GAP_DP, density))
        val bottom = maxOf(screenHeight - gap, over?.let { it.bottom + dp(COVER_BELOW_DP, density) } ?: 0)
            .coerceAtMost(screenHeight)
        val top = over?.let { it.top - dp(OVER_TOP_DP, density) } ?: (bottom - dp(FALLBACK_CONTENT_DP, density))
        // Nunca más baja que lo mínimo para que quepan los iconos.
        val y = minOf(top, bottom - dp(MIN_CONTENT_DP, density))
        return NavFrame(0, y, screenWidth, bottom - y)
    }

    /** La franja que la barra deja libre abajo, hasta el borde de la pantalla (puede tener alto 0). */
    fun gap(frame: NavFrame, screenHeight: Int): NavFrame {
        val top = frame.y + frame.height
        return NavFrame(frame.x, top, frame.width, (screenHeight - top).coerceAtLeast(0))
    }

    /**
     * Si el sistema usa navegación por gestos (con botones la franja de abajo es la barra del sistema). Se lee del
     * ajuste del sistema; si no se puede, se mira si hay zonas de gesto en los laterales.
     */
    fun gestureNavigation(context: Context, windowManager: WindowManager): Boolean {
        val mode = Settings.Secure.getInt(context.contentResolver, "navigation_mode", -1)
        if (mode >= 0) return mode == GESTURE_MODE
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            windowManager.maximumWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(WindowInsets.Type.systemGestures()).let { it.left > 0 || it.right > 0 }
    }

    /** Alto de la pantalla entera, con las barras del sistema. */
    fun screenHeight(windowManager: WindowManager, fallback: Int): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.maximumWindowMetrics.bounds.height()
        } else {
            fallback
        }

    /** Alto de la barra de gestos o de botones del sistema. */
    fun bottomInset(windowManager: WindowManager, density: Float): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom
        } else {
            dp(FALLBACK_INSET_DP, density)
        }

    private fun dp(value: Int, density: Float) = (value * density).toInt()
}
