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

/** Decide qué es un gesto de un dedo que empezó en [startX], [startY]. La primera decisión manda. */
internal class GestureSorter(private val startX: Float, private val startY: Float, private val slopPx: Float) {

    private var verdict = Verdict.WAIT

    fun move(x: Float, y: Float): Verdict {
        if (verdict != Verdict.WAIT) return verdict
        val across = abs(x - startX)
        val down = abs(y - startY)
        if (across > slopPx ||
            down > slopPx
        ) {
            verdict = if (down > across * VERTICAL_RATIO) Verdict.PASS else Verdict.BLOCK
        }
        return verdict
    }

    /** El dedo lleva un rato quieto. */
    fun hold(): Verdict {
        if (verdict == Verdict.WAIT) verdict = Verdict.PASS
        return verdict
    }

    /** El dedo se ha levantado. */
    fun up(): Verdict = if (verdict == Verdict.WAIT) Verdict.TAP else verdict
}

/**
 * Donde los toques no se miran y van directos a su destino: los bordes (gestos de atrás e inicio y panel de
 * notificaciones) y el teclado, si está abierto ([keyboardTop]).
 */
internal data class PassZones(
    val width: Int,
    val height: Int,
    val sidePx: Int,
    val topPx: Int,
    val bottomPx: Int,
    val keyboardTop: Int?,
) {
    fun contains(x: Float, y: Float): Boolean = x < sidePx ||
        x >= width - sidePx ||
        y < topPx ||
        y >= height - bottomPx ||
        (keyboardTop != null && y >= keyboardTop)
}
