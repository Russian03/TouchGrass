package io.github.russian03.touchgrass.overlay

/**
 * Los seis botones de la barra propia, en el orden en que se dibujan (el orden de este enum es el de la barra).
 * [id] es el nombre que usan las reglas (`navTab`) para decir qué botón marca cada pantalla.
 */
internal enum class NavTab(val id: String) {
    Add("add"),
    Home("home"),
    Messages("messages"),
    Search("search"),
    Profile("profile"),
    TouchGrass("touchgrass"),
    ;

    companion object {
        /** El botón con ese [id], o `null` si no hay ninguno (o es `null`). */
        fun of(id: String?): NavTab? = entries.firstOrNull { it.id == id }
    }
}
