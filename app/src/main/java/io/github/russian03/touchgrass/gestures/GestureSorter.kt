package io.github.russian03.touchgrass.gestures

import kotlin.math.abs

/** Qué hacer con el gesto en curso. */
internal enum class Verdict {
    /** Aún no se sabe. */
    WAIT,

    /** Entregarlo a la app: es vertical o el dedo está quieto (pulsación larga). */
    PASS,

    /** Quedárselo: es un deslizamiento hacia un lado. */
    BLOCK,

    /** Fue un toque: hay que repetirlo. */
    TAP,
}

/** Basta con que sea más vertical que horizontal: así un deslizamiento del pulgar algo torcido no se pierde. */
private const val VERTICAL_RATIO = 1f

/**
 * Decide qué es un gesto de un dedo que empezó en [startX], [startY]. La primera decisión manda. Con
 * [blockSideways] los deslizamientos hacia un lado se tragan (si no, pasan); con [blockHold] también se traga el
 * dedo que se queda quieto, para que no abra vistas previas.
 */
internal class GestureSorter(
    private val startX: Float,
    private val startY: Float,
    private val slopPx: Float,
    private val blockSideways: Boolean = true,
    private val blockHold: Boolean = false,
) {

    private var verdict = Verdict.WAIT

    fun move(x: Float, y: Float): Verdict {
        if (verdict != Verdict.WAIT) return verdict
        val across = abs(x - startX)
        val down = abs(y - startY)
        if (across > slopPx ||
            down > slopPx
        ) {
            verdict = if (down > across * VERTICAL_RATIO || !blockSideways) Verdict.PASS else Verdict.BLOCK
        }
        return verdict
    }

    /** El dedo lleva un rato quieto. */
    fun hold(): Verdict {
        if (verdict == Verdict.WAIT) verdict = if (blockHold) Verdict.BLOCK else Verdict.PASS
        return verdict
    }

    /** El dedo se ha levantado. */
    fun up(): Verdict = if (verdict == Verdict.WAIT) Verdict.TAP else verdict
}

/**
 * Donde los toques no se miran y van directos a su destino: los bordes de arriba y abajo (gesto de inicio y panel de
 * notificaciones) y el teclado, si está abierto ([keyboardTop]). Los laterales ([sidePx], donde empieza el gesto de
 * atrás) se miran siempre, también sobre el teclado: un deslizamiento que sale de ahí se traga.
 */
internal data class PassZones(
    val width: Int,
    val height: Int,
    val sidePx: Int,
    val topPx: Int,
    val bottomPx: Int,
    val keyboardTop: Int?,
) {
    fun contains(x: Float, y: Float): Boolean =
        y < topPx || y >= height - bottomPx || (keyboardTop != null && y >= keyboardTop && !inSide(x))

    /** Si [x] cae en los laterales donde empieza el gesto de atrás. */
    fun inSide(x: Float): Boolean = x < sidePx || x >= width - sidePx
}
