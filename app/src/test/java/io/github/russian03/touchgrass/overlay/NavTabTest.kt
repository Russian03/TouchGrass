package io.github.russian03.touchgrass.overlay

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NavTabTest {

    @Test
    fun `el orden es el de la barra, de crear a TouchGrass`() {
        assertThat(NavTab.entries)
            .containsExactly(
                NavTab.Add,
                NavTab.Home,
                NavTab.Messages,
                NavTab.Search,
                NavTab.Profile,
                NavTab.TouchGrass,
            ).inOrder()
    }

    @Test
    fun `se encuentra por el nombre de las reglas`() {
        assertThat(NavTab.of("home")).isEqualTo(NavTab.Home)
        assertThat(NavTab.of("messages")).isEqualTo(NavTab.Messages)
        assertThat(NavTab.of("profile")).isEqualTo(NavTab.Profile)
    }

    @Test
    fun `un nombre desconocido o ausente no marca ningun boton`() {
        assertThat(NavTab.of("otro")).isNull()
        assertThat(NavTab.of(null)).isNull()
    }
}
