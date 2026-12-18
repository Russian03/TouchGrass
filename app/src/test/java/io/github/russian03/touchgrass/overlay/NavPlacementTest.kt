package io.github.russian03.touchgrass.overlay

import com.google.common.truth.Truth.assertThat
import io.github.russian03.touchgrass.core.snapshot.Bounds
import org.junit.Test

class NavPlacementTest {

    private val width = 1080
    private val density = 3f

    @Test
    fun `la barra queda centrada en la pantalla aunque las pestañas no lo estén`() {
        // Pestañas medidas un poco a la izquierda: la barra sigue simétrica.
        val frame = NavPlacement.over(Bounds(60, 2200, 980, 2340), width, density)

        assertThat(frame.x + frame.width / 2).isEqualTo(width / 2)
    }

    @Test
    fun `es mas grande que las pestañas para que la barra real no asome`() {
        val tabs = Bounds(60, 2200, 1020, 2340)
        val frame = NavPlacement.over(tabs, width, density)

        assertThat(frame.x).isLessThan(tabs.left)
        assertThat(frame.x + frame.width).isGreaterThan(tabs.right)
        assertThat(frame.y).isLessThan(tabs.top)
        assertThat(frame.y + frame.height).isGreaterThan(tabs.bottom)
    }

    @Test
    fun `no sale de la pantalla aunque las pestañas lleguen a los bordes`() {
        val frame = NavPlacement.over(Bounds(0, 2200, width, 2340), width, density)

        assertThat(frame.x).isAtLeast(0)
        assertThat(frame.x + frame.width).isAtMost(width)
    }

    @Test
    fun `una barra muy baja de pestañas mantiene una altura minima`() {
        val frame = NavPlacement.over(Bounds(60, 2300, 1020, 2310), width, density)

        assertThat(frame.height).isAtLeast((56 * density).toInt())
    }
}
