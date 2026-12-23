package io.github.russian03.touchgrass.overlay

import com.google.common.truth.Truth.assertThat
import io.github.russian03.touchgrass.core.snapshot.Bounds
import org.junit.Test

class NavPlacementTest {

    private val width = 1080
    private val height = 2400
    private val inset = 72
    private val density = 3f
    private val tabs = Bounds(60, 2200, 1020, 2300)

    @Test
    fun `la barra ocupa de lado a lado`() {
        val frame = NavPlacement.frame(tabs, width, height, inset, density)

        assertThat(frame.x).isEqualTo(0)
        assertThat(frame.width).isEqualTo(width)
    }

    @Test
    fun `deja libre abajo la zona del gesto de salir`() {
        val frame = NavPlacement.frame(tabs, width, height, inset, density)

        assertThat(frame.y + frame.height).isEqualTo(height - inset)
    }

    @Test
    fun `deja un minimo libre aunque el sistema no reserve nada`() {
        val frame = NavPlacement.frame(tabs, width, height, 0, density)

        assertThat(frame.y + frame.height).isEqualTo(height - (24 * density).toInt())
    }

    @Test
    fun `la franja de abajo va de la barra al borde de la pantalla`() {
        val frame = NavPlacement.frame(tabs, width, height, inset, density)
        val gap = NavPlacement.gap(frame, height)

        assertThat(gap.y).isEqualTo(frame.y + frame.height)
        assertThat(gap.y + gap.height).isEqualTo(height)
        assertThat(gap.width).isEqualTo(width)
    }

    @Test
    fun `no hay franja si la barra llega al borde`() {
        val gap = NavPlacement.gap(NavFrame(0, 2000, width, 400), height)

        assertThat(gap.height).isEqualTo(0)
    }

    @Test
    fun `empieza por encima de la barra real y la tapa entera`() {
        val frame = NavPlacement.frame(tabs, width, height, inset, density)

        assertThat(frame.y).isLessThan(tabs.top)
        assertThat(frame.y + frame.height).isAtLeast(tabs.bottom)
    }

    @Test
    fun `si la pastilla real llega mas abajo, la barra baja para taparla`() {
        val low = Bounds(60, 2300, 1020, 2390)
        val frame = NavPlacement.frame(low, width, height, inset, density)

        assertThat(frame.y + frame.height).isAtLeast(low.bottom)
        assertThat(frame.y + frame.height).isAtMost(height)
    }

    @Test
    fun `siempre hay sitio para los iconos aunque las pestañas esten muy abajo`() {
        val frame = NavPlacement.frame(Bounds(60, 2330, 1020, 2335), width, height, inset, density)

        assertThat(frame.height).isAtLeast((56 * density).toInt())
    }

    @Test
    fun `sin medida de la barra real hay una barra de tamaño normal abajo`() {
        val frame = NavPlacement.frame(null, width, height, inset, density)

        assertThat(frame.y + frame.height).isEqualTo(height - inset)
        assertThat(frame.height).isEqualTo((72 * density).toInt())
    }
}
