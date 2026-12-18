package io.github.russian03.touchgrass.overlay

import android.os.Build
import android.view.WindowInsets
import android.view.WindowManager
import io.github.russian03.touchgrass.core.snapshot.Bounds

/** Dónde va la barra propia: esquina superior izquierda y tamaño, en píxeles de pantalla. */
internal class NavFrame(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Dónde se pone la barra propia, la misma para la barra y para los iconos que se ven sobre la pantalla de espera,
 * para que al pasar de una a otra no se muevan.
 */
internal object NavPlacement {
    private const val MARGIN_DP = 12
    private const val HEIGHT_DP = 60
    private const val BOTTOM_GAP_DP = 8
    private const val FALLBACK_INSET_DP = 24
    private const val OVER_SIDE_DP = 10
    private const val OVER_VERTICAL_DP = 16
    private const val MIN_HEIGHT_DP = 56
    private const val MIN_SIDE_DP = 4

    /**
     * Encima de la barra real de la app, que cubre [over] (las pestañas medidas): siempre centrada en la pantalla y
     * un poco más grande para que no asome.
     */
    fun over(over: Bounds, screenWidth: Int, density: Float): NavFrame {
        // La mitad de ancho es la mayor distancia de las pestañas al centro.
        val center = screenWidth / 2
        val half = (maxOf(center - over.left, over.right - center) + dp(OVER_SIDE_DP, density))
            .coerceAtMost(center - dp(MIN_SIDE_DP, density))
        val height = maxOf(over.height + dp(OVER_VERTICAL_DP, density), dp(MIN_HEIGHT_DP, density))
        return NavFrame(center - half, (over.top + over.bottom) / 2 - height / 2, 2 * half, height)
    }

    /** Sin medida todavía: abajo y centrada, con el tamaño de siempre. */
    fun fallbackWidth(screenWidth: Int, density: Float): Int = screenWidth - 2 * dp(MARGIN_DP, density)

    fun fallbackHeight(density: Float): Int = dp(HEIGHT_DP, density)

    /** Hueco desde el borde de abajo de la pantalla hasta la barra: la barra del sistema más un margen. */
    fun fallbackBottom(windowManager: WindowManager, density: Float): Int =
        bottomInset(windowManager, density) + dp(BOTTOM_GAP_DP, density)

    /** Alto de la barra de gestos o de botones del sistema, para que la pastilla quede encima. */
    private fun bottomInset(windowManager: WindowManager, density: Float): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom
        } else {
            dp(FALLBACK_INSET_DP, density)
        }

    private fun dp(value: Int, density: Float) = (value * density).toInt()
}
