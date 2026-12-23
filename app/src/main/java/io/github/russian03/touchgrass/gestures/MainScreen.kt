package io.github.russian03.touchgrass.gestures

import io.github.russian03.touchgrass.core.snapshot.ScreenSnapshot

/** Vistas que solo salen dentro de algo: un post, una historia, un chat, una hoja o un menú. */
private val INSIDE =
    listOf(
        "bottom_sheet_container",
        "reel_viewer_root",
        "thread_fragment_container",
        "action_bar_button_back",
        "context_menu_options_list",
        "saved_view_pager",
    )

/** Vistas de lo que abre el botón +: cámara de historia y reel, directo y las galerías. */
private val CREATE =
    listOf(
        "quick_capture_root_container",
        "gallery_container_coordinator",
        "gallery_coordinator",
        "unified_camera_options_holder_horizontal_scroll_view",
        "cam_dest_feed",
        "cam_dest_story",
        "cam_dest_clips",
        "cam_dest_live",
    )

/**
 * Si es la búsqueda (la cuadrícula o la barra con resultados): mantener pulsado un vídeo ahí abre una vista previa,
 * así que no se entregan las pulsaciones largas.
 */
internal fun isSearchScreen(screen: ScreenSnapshot): Boolean = screen.has("action_bar_search_edit_text") ||
    screen.has("search_tab", selected = true) &&
    screen.has("grid_card_layout_container")

/**
 * Si lo que se ve es la portada de una de las cinco pestañas (Inicio, Reels, Mensajes, Buscar o Perfil), que es
 * donde un deslizamiento lateral cambia de pestaña. Dentro de un post, un chat o un perfil ajeno no lo es.
 */
internal fun isMainScreen(screen: ScreenSnapshot): Boolean {
    if (INSIDE.any { screen.has(it) }) return false
    // No tienen las pestañas, pero un deslizamiento lateral también las cambia.
    if (CREATE.any { screen.has(it) }) return true
    if (!screen.has("feed_tab")) return false
    return when {
        screen.has("clips_tab", selected = true) -> true
        screen.has("direct_tab", selected = true) -> true
        screen.has("search_tab", selected = true) -> screen.has("grid_card_layout_container")
        screen.has("profile_tab", selected = true) -> screen.has("profile_viewpager")
        // Inicio: seleccionado, o recién abierto sin ninguna pestaña marcada.
        else ->
            screen.has("android:id/list") &&
                !screen.has("profile_viewpager") &&
                !screen.has("clips_viewer_view_pager")
    }
}
