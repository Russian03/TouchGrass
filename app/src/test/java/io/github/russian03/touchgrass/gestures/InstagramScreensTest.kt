package io.github.russian03.touchgrass.gestures

import com.google.common.truth.Truth.assertThat
import io.github.russian03.touchgrass.core.snapshot.ScreenSnapshot
import io.github.russian03.touchgrass.core.snapshot.ViewNode
import org.junit.Test

class InstagramScreensTest {

    private val tabs = arrayOf("feed_tab", "clips_tab", "direct_tab", "search_tab", "profile_tab")

    private fun screen(vararg ids: String, selected: String? = null) =
        ScreenSnapshot("com.instagram.android", (tabs + ids).map { ViewNode(it, selected = it == selected) })

    private val home = screen("android:id/list", "action_bar_title_view", selected = "feed_tab")
    private val reels = screen("clips_viewer_view_pager", selected = "clips_tab")
    private val inbox = screen("android:id/list", selected = "direct_tab")
    private val explore = screen("grid_card_layout_container", selected = "search_tab")
    private val myProfile = screen("profile_viewpager", selected = "profile_tab")

    @Test
    fun `la busqueda se reconoce en la cuadricula y con la barra de busqueda`() {
        assertThat(isSearchScreen(explore)).isTrue()
        assertThat(isSearchScreen(screen("action_bar_search_edit_text", "action_bar_button_back"))).isTrue()
    }

    @Test
    fun `Inicio y Reels no son la busqueda`() {
        assertThat(isSearchScreen(home)).isFalse()
        assertThat(isSearchScreen(reels)).isFalse()
    }

    @Test
    fun `las cinco portadas bloquean el deslizamiento`() {
        listOf(home, reels, inbox, explore, myProfile).forEach { assertThat(isMainScreen(it)).isTrue() }
    }

    @Test
    fun `Inicio recien abierto sin pestaña marcada tambien`() {
        assertThat(isMainScreen(screen("android:id/list"))).isTrue()
    }

    @Test
    fun `lo que abre el boton mas bloquea aunque no tenga pestañas`() {
        listOf(
            "quick_capture_root_container",
            "gallery_container_coordinator",
            "gallery_coordinator",
            "cam_dest_live",
        ).forEach { id ->
            val create = ScreenSnapshot("com.instagram.android", listOf(ViewNode(id)))

            assertThat(isMainScreen(create)).isTrue()
        }
    }

    @Test
    fun `dentro de un post del perfil se puede deslizar`() {
        val post = screen("android:id/list", "action_bar_button_back", selected = "profile_tab")

        assertThat(isMainScreen(post)).isFalse()
    }

    @Test
    fun `en un chat, una historia, buscando o en Siguiendo se puede deslizar`() {
        assertThat(isMainScreen(screen("thread_fragment_container", selected = "direct_tab"))).isFalse()
        assertThat(isMainScreen(screen("reel_viewer_root"))).isFalse()
        assertThat(isMainScreen(screen("action_bar_search_edit_text", selected = "search_tab"))).isFalse()
        assertThat(isMainScreen(screen("action_bar_title", "action_bar_button_back"))).isFalse()
    }
}
