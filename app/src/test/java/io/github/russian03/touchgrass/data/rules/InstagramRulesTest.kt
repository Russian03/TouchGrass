package io.github.russian03.touchgrass.data.rules

import com.google.common.truth.Truth.assertThat
import io.github.russian03.touchgrass.core.blocking.BlockDecision
import io.github.russian03.touchgrass.core.blocking.BlockPolicy
import io.github.russian03.touchgrass.core.budget.BudgetState
import io.github.russian03.touchgrass.core.rules.RuleEngine
import io.github.russian03.touchgrass.core.snapshot.Bounds
import io.github.russian03.touchgrass.core.snapshot.ScreenSnapshot
import io.github.russian03.touchgrass.core.snapshot.ViewNode
import io.github.russian03.touchgrass.testing.FakeTime
import java.io.File
import org.junit.Test

/**
 * Reglas reales de Instagram contra pantallas capturadas en Instagram 454.0.0.54.77 (solo identificadores de
 * vista). Instagram solo se usa desde «Siguiendo»: lo demás redirige, salvo mensajes, perfil y la barra de búsqueda.
 */
class InstagramRulesTest {

    private val engine =
        RuleEngine(listOf(RuleRepository.parse(File("src/main/assets/rules/instagram.json").readText())))

    private fun screen(vararg ids: String, selected: String? = null) =
        ScreenSnapshot(IG, ids.map { ViewNode(it, selected = it == selected) })

    /** Ids reales; `*` marca el seleccionado. */
    private fun captured(ids: String) = ScreenSnapshot(
        IG,
        ids.split(",").map { ViewNode(it.removeSuffix("*"), selected = it.endsWith("*")) },
    )

    private val tabs = arrayOf("feed_tab", "clips_tab", "direct_tab", "search_tab", "profile_tab")

    private val homeTop = "profile_tab,search_tab,direct_tab,notification,clips_tab,feed_tab*,swipeable_tab_view_pager"

    /** Inicio en «Para ti»: cabecera clicable `action_bar_title_view`, historias y posts. */
    private val homeParaTi =
        captured(
            "$homeTop,action_bar_left_button,action_bar_title_view,title_text,android:id/list,outer_container," +
                "avatar_image_view,row_feed_profile_header,row_feed_photo_profile_name,media_option_button",
        )

    /** Inicio recién abierto: ninguna pestaña figura como seleccionada hasta que se pulsa una. */
    private val homeParaTiCold =
        captured(
            "profile_tab,search_tab,direct_tab,notification,clips_tab,feed_tab,swipeable_tab_view_pager," +
                "action_bar_left_button,action_bar_title_view,title_text,android:id/list,outer_container",
        )

    /** «Siguiendo» (y «Favoritos»): pantalla aparte con flecha de volver y sin barra de navegación. */
    private val following =
        ScreenSnapshot(
            IG,
            listOf(
                ViewNode("swipeable_tab_view_pager"),
                ViewNode("android:id/list"),
                ViewNode("action_bar_new_title_container"),
                ViewNode("action_bar_button_back"),
                ViewNode("action_bar_title", text = "Siguiendo"),
                ViewNode("video_container"),
                ViewNode("row_feed_profile_header"),
            ),
            boxes = mapOf("action_bar_button_back" to Bounds(0, 118, 156, 300)),
        )

    private val reelsTab = screen(*tabs, "clips_video_container", selected = "clips_tab")

    private val explore =
        screen(
            *tabs,
            "action_bar_search_edit_text",
            "grid_card_layout_container",
            "recycler_view",
            selected = "search_tab",
        )

    /** Reel o post abierto desde Buscar: el visor se suma a la cuadrícula, que sigue en el árbol. */
    private val viewerOverExplore =
        screen(
            *tabs,
            "grid_card_layout_container",
            "clips_viewer_view_pager",
            "clips_video_container",
            selected = "search_tab",
        )

    private val viewer =
        screen("clips_viewer_view_pager", "clips_video_container", "clips_author_username", "gesture_manager")

    /** Un tipo de vídeo que Instagram no etiqueta: solo `layout_container_parent`. */
    private val blank = screen("layout_container_parent")

    private val search = screen("action_bar_search_edit_text", "row_search_user_container", "search_section_container")

    private val inbox = screen(*tabs, "direct_inbox_container", selected = "direct_tab")

    private val chat = screen("message_list", "row_thread_composer_edittext", "thread_fragment_container")

    private val profile = screen("profile_viewpager", "profile_tab_layout", "clips_grid_recyclerview")

    private val feedMenu = captured("context_menu_options_list,context_menu_item,context_menu_item_label")

    private val peekIds =
        arrayOf("media_group", "indicator_container", "row_feed_profile_header", "row_feed_photo_profile_name")

    private val peekOverExplore =
        screen(*peekIds, *tabs, "action_bar_search_edit_text", "grid_card_layout_container", selected = "search_tab")

    private val peekOverProfile =
        screen(*peekIds, *tabs, "profile_viewpager", "profile_tab_layout", selected = "search_tab")

    private val storyViewer =
        captured("swipeable_tab_view_pager,reel_viewer_root,gesture_manager,message_composer_container")

    private fun idOf(snapshot: ScreenSnapshot, origin: String? = null, scrolled: Boolean = false) =
        engine.evaluate(snapshot, origin, scrolled)?.id

    // «Siguiendo»

    @Test
    fun `Siguiendo es la pantalla de la barra propia`() {
        assertThat(idOf(following)).isEqualTo("following_nav")
        assertThat(engine.evaluate(following)?.navBar).isTrue()
    }

    @Test
    fun `Favoritos también lleva la barra propia`() {
        val favorites = following.copy(
            nodes = following.nodes.map {
                if (it.text !=
                    null
                ) {
                    it.copy(text = "Favoritos")
                } else {
                    it
                }
            },
        )

        assertThat(idOf(favorites)).isEqualTo("following_nav")
    }

    @Test
    fun `la flecha de volver de Siguiendo lleva un escudo`() {
        val decision = decide(following)

        assertThat(decision).isEqualTo(
            BlockDecision.NavBar(engine.evaluate(following)!!, listOf(Bounds(0, 118, 156, 300))),
        )
    }

    @Test
    fun `Siguiendo es un lugar`() {
        assertThat(engine.place(following)).isEqualTo("following")
    }

    @Test
    fun `el menu del selector queda libre`() {
        assertThat(idOf(feedMenu, origin = "feed")).isNull()
    }

    // Pantallas no permitidas: a Siguiendo

    @Test
    fun `Inicio en Para ti lleva a Siguiendo`() {
        assertThat(idOf(homeParaTi, origin = "feed")).isEqualTo("home_feed")
        assertThat(engine.evaluate(homeParaTi)?.goTo).isEqualTo("following")
    }

    @Test
    fun `Inicio recien abierto sin pestaña marcada lleva a Siguiendo`() {
        assertThat(idOf(homeParaTiCold)).isEqualTo("home_feed")
    }

    @Test
    fun `una pantalla con flecha de volver no cuenta como Para ti`() {
        val withBack = captured("$homeTop,android:id/list,action_bar_button_back")

        assertThat(idOf(withBack)).isNull()
    }

    @Test
    fun `la pestaña Reels lleva a Siguiendo`() {
        assertThat(idOf(reelsTab)).isEqualTo("reels_tab")
        assertThat(engine.evaluate(reelsTab)?.goTo).isEqualTo("following")
    }

    @Test
    fun `la cuadricula de Buscar lleva a Siguiendo`() {
        assertThat(idOf(explore, origin = "explore")).isEqualTo("explore_grid")
        assertThat(engine.evaluate(explore)?.goTo).isEqualTo("following")
    }

    @Test
    fun `los resultados de busqueda quedan libres y no cambian el origen`() {
        assertThat(idOf(search, origin = "explore")).isNull()
        assertThat(engine.place(search)).isNull()
    }

    // Visores

    @Test
    fun `un reel abierto desde Buscar hace atras silencioso`() {
        assertThat(idOf(viewerOverExplore, origin = "explore")).isEqualTo("reels_viewer")
        assertThat(engine.evaluate(viewerOverExplore, origin = "explore")?.silentBack).isTrue()
    }

    @Test
    fun `el visor abierto desde cualquier otro sitio queda libre`() {
        listOf("following", "profile", "chat", "feed", "saved", "inbox", null).forEach {
            assertThat(idOf(viewer, origin = it)).isNull()
        }
    }

    @Test
    fun `el visor abierto desde Siguiendo queda libre aunque se pase de reel`() {
        assertThat(idOf(viewer, origin = "following", scrolled = true)).isNull()
    }

    @Test
    fun `una pantalla sin identificadores abierta desde Buscar hace atras silencioso`() {
        assertThat(idOf(blank, origin = "explore")).isEqualTo("explore_blank")
    }

    @Test
    fun `la pantalla sin identificadores solo cuenta viniendo de Buscar`() {
        listOf(null, "chat", "following", "profile").forEach { assertThat(idOf(blank, origin = it)).isNull() }
    }

    @Test
    fun `la pagina del buscador no cuenta como pantalla sin identificadores`() {
        assertThat(idOf(screen("layout_container_parent", "action_bar_search_edit_text"), origin = "explore")).isNull()
        assertThat(idOf(screen("layout_container_parent", "feed_tab"), origin = "explore")).isNull()
    }

    @Test
    fun `una historia abierta desde Siguiendo queda libre`() {
        assertThat(idOf(storyViewer, origin = "following")).isNull()
    }

    // Vista previa al mantener pulsado en Buscar

    @Test
    fun `mantener pulsado en Buscar hace atras silencioso`() {
        assertThat(idOf(peekOverExplore, origin = "explore")).isEqualTo("explore_peek")
    }

    @Test
    fun `mantener pulsado en un perfil abierto desde Buscar queda libre`() {
        assertThat(idOf(peekOverProfile, origin = "profile")).isNull()
    }

    @Test
    fun `la vista previa no cambia el lugar`() {
        assertThat(engine.place(peekOverExplore)).isEqualTo("explore")
    }

    // Lugares libres

    @Test
    fun `un chat y un perfil abierto desde Siguiendo quedan libres y sin barra`() {
        listOf(chat, profile).forEach { assertThat(idOf(it, origin = "following")).isNull() }
    }

    @Test
    fun `la bandeja de mensajes lleva la barra`() {
        assertThat(idOf(inbox, origin = "following")).isEqualTo("inbox_nav")
        assertThat(engine.evaluate(inbox)?.navBar).isTrue()
    }

    @Test
    fun `un chat abierto desde la bandeja no lleva barra`() {
        val chatOverInbox = screen(*tabs, "thread_fragment_container", "message_list", selected = "direct_tab")

        assertThat(idOf(chatOverInbox, origin = "chat")).isNull()
    }

    @Test
    fun `el perfil propio lleva la barra`() {
        val own = screen(*tabs, "profile_viewpager", "profile_tab_layout", selected = "profile_tab")

        assertThat(idOf(own)).isEqualTo("profile_nav")
    }

    @Test
    fun `un reel abierto desde el perfil propio no lleva la barra`() {
        val reelFromProfile =
            screen(*tabs, "profile_viewpager", "clips_viewer_view_pager", selected = "profile_tab")

        assertThat(idOf(reelFromProfile)).isNull()
    }

    @Test
    fun `con la barra de busqueda con el foco la cuadricula no redirige`() {
        val typing =
            explore.copy(
                nodes = explore.nodes.map {
                    if (it.viewId ==
                        "action_bar_search_edit_text"
                    ) {
                        it.copy(focused = true)
                    } else {
                        it
                    }
                },
            )

        assertThat(idOf(typing, origin = "explore")).isNull()
        assertThat(idOf(explore, origin = "explore")).isEqualTo("explore_grid")
    }

    @Test
    fun `la cuadricula a medio dibujar sin pestañas tambien lleva a Siguiendo`() {
        val early =
            screen(
                "swipeable_tab_view_pager",
                "explore_action_bar_right_button_stub",
                "action_bar_search_edit_text",
                "grid_card_layout_container",
            )

        assertThat(idOf(early, origin = "explore")).isEqualTo("explore_grid_early")
        assertThat(engine.evaluate(early)?.goTo).isEqualTo("following")
    }

    @Test
    fun `la cuadricula a medio dibujar con la busqueda con foco no redirige`() {
        val typing =
            screen(
                "explore_action_bar_right_button_stub",
                "action_bar_search_edit_text",
                "grid_card_layout_container",
            ).let { s ->
                s.copy(
                    nodes = s.nodes.map {
                        if (it.viewId ==
                            "action_bar_search_edit_text"
                        ) {
                            it.copy(focused = true)
                        } else {
                            it
                        }
                    },
                )
            }

        assertThat(idOf(typing, origin = "explore")).isNull()
    }

    @Test
    fun `la flecha de la busqueda lleva un escudo de salida`() {
        val typing =
            ScreenSnapshot(
                IG,
                listOf(
                    ViewNode("action_bar_search_edit_text", focused = true),
                    ViewNode("action_bar_button_back"),
                    ViewNode("row_search_user_container"),
                ),
                boxes = mapOf("action_bar_button_back" to Bounds(0, 100, 150, 250)),
            )

        val decision = decide(typing, origin = "explore")

        assertThat(decision).isInstanceOf(BlockDecision.Exits::class.java)
        assertThat((decision as BlockDecision.Exits).zones.single().viewId).isEqualTo("action_bar_button_back")
    }

    @Test
    fun `la cruz de crear lleva un escudo de salida`() {
        val camera =
            ScreenSnapshot(
                IG,
                listOf(ViewNode("camera_home_button"), ViewNode("camera_shutter_button"), ViewNode("cam_dest_feed")),
                boxes = mapOf("camera_home_button" to Bounds(20, 120, 140, 240)),
            )

        val decision = decide(camera, origin = "feed")

        assertThat(decision).isInstanceOf(BlockDecision.Exits::class.java)
        assertThat((decision as BlockDecision.Exits).zones.single().viewId).isEqualTo("camera_home_button")
    }

    @Test
    fun `Siguiendo no se confunde con la busqueda por tener la flecha de volver`() {
        assertThat(idOf(following)).isEqualTo("following_nav")
    }

    @Test
    fun `un foco en otra vista no libera la cuadricula`() {
        val other = explore.copy(
            nodes = explore.nodes.map {
                if (it.viewId ==
                    "recycler_view"
                ) {
                    it.copy(focused = true)
                } else {
                    it
                }
            },
        )

        assertThat(idOf(other, origin = "explore")).isEqualTo("explore_grid")
    }

    @Test
    fun `el visor no se confunde con ningun lugar`() {
        assertThat(engine.place(viewer)).isNull()
    }

    // Con tiempo pedido todo queda libre

    @Test
    fun `con un desbloqueo ninguna pantalla redirige ni pone la barra`() {
        val now = time.now()
        val unlock =
            io.github.russian03.touchgrass.core.budget.UnlockSession(
                packageName = IG,
                minutes = 5,
                startWallMs = now.wallMs - 60_000,
                startElapsedMs = now.elapsedMs - 60_000,
                bootCount = now.bootCount,
            )
        val budget = BudgetState(limitMinutes = 10, usedMinutes = 5, unlock = unlock)
        val remaining =
            io.github.russian03.touchgrass.core.budget.BudgetPolicy.unlockRemainingMs(unlock, now)

        listOf(following, inbox, homeParaTi, reelsTab, explore, viewerOverExplore).forEach {
            assertThat(decide(it, origin = "explore", budget = budget)).isEqualTo(BlockDecision.Free(remaining))
        }
    }

    @Test
    fun `sin desbloqueo las pantallas no permitidas redirigen sin esperar`() {
        listOf(homeParaTi, reelsTab, explore).forEach {
            assertThat(decide(it, origin = "feed")).isInstanceOf(BlockDecision.GoTo::class.java)
        }
        assertThat(decide(viewerOverExplore, origin = "explore")).isInstanceOf(BlockDecision.SilentBack::class.java)
    }

    private val time = FakeTime()

    private fun decide(
        snapshot: ScreenSnapshot,
        origin: String? = null,
        scrolled: Boolean = false,
        budget: BudgetState? = null,
    ) = BlockPolicy.decide(
        engine,
        snapshot,
        origin,
        scrolled,
        budget,
        time,
        overlayShowing = false,
        nowMs = 10_000,
        leftAtMs = Long.MIN_VALUE / 2,
    )

    private companion object {
        const val IG = "com.instagram.android"
    }
}
