package io.github.russian03.touchgrass.gestures

/** Aviso interno (solo dentro de la app) del servicio de bloqueo hacia «Sin deslizar». */
internal object TouchSignal {
    /** Hay un desbloqueo en marcha (o se ha acabado) y mientras tanto «Sin deslizar» no debe actuar. */
    const val FREE = "io.github.russian03.touchgrass.FREE_TIME"

    /** Lo que queda de tiempo libre, en milisegundos (0 si no queda). */
    const val EXTRA_MS = "ms"
}
