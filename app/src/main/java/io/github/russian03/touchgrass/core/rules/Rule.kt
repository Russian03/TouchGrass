package io.github.russian03.touchgrass.core.rules

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Conjunto de reglas para una app, cargado desde `assets/rules/<app>.json`. */
@Serializable
data class RuleSet(
    val version: Int,
    val packageName: String,
    val rules: List<Rule>,
    val places: List<Place> = emptyList(),
    /** Nombre de la app que se muestra al usuario (p. ej. "Instagram"). */
    val name: String = packageName,
    /** Lo que se bloquea, tal como se muestra al usuario (p. ej. "Reels"). */
    val blocks: String = "",
)

/**
 * Pantalla de la app que sirve de punto de partida (p. ej. un perfil o un chat). TouchGrass
 * recuerda el último lugar por el que ha pasado el usuario para saber de dónde viene cuando
 * abre algo, ya que el visor de Reels es el mismo venga de donde venga.
 */
@Serializable
data class Place(val id: String, val match: Match)

/**
 * Zona bloqueada. Si se cumple [match], se tapa la pantalla; [action] es lo que se hace
 * cuando el usuario pulsa "Volver atrás". [allowFrom] la deja libre si el usuario llega
 * desde ciertos lugares, y [pager] es la vista paginada en la que se cuenta el scroll.
 * [coveredBy] es una hoja que puede tapar la zona (p. ej. los comentarios, que al abrirse son
 * lo único que se ve): si la regla casaba en la mirada anterior y ahora solo se ve esa hoja,
 * sigue bloqueando. Por sí sola no bloquea. Con [silentBack] no se muestra
 * pausa: el servicio cierra lo que haya abierto con un atrás silencioso (la vista previa al
 * mantener pulsado, o su menú). Con [goTo] la pantalla no está permitida: no hay pausa, se lleva al usuario
 * a otro sitio («following» o «search») y [action] solo es obligatoria por el formato. Con [navBar] la pantalla
 * es la de «Siguiendo», y se le pone la barra de navegación propia; los [shields] son vistas (p. ej. la flecha de
 * volver) sobre las que se pone un escudo transparente que no deja tocarlas. [exits] son botones que sacan de la pantalla (la flecha de volver de la búsqueda, la cruz de crear): se les
 * pone encima un escudo que, al tocarlo, pone la pantalla de espera antes de que la app cambie y luego pulsa el botón.
 * [navTab] es el botón de esa barra que corresponde a la pantalla (`home`, `messages` o `profile`): se marca
 * y ya no se puede volver a pulsar. [anchors] son las pestañas reales de la app, que se miden para poner la barra propia justo sobre la
 * de la app. [onlyFrom], si no está vacía,
 * limita la regla a cuando el usuario viene de esos lugares.
 */
@Serializable
data class Rule(
    val id: String,
    val description: String,
    val match: Match,
    val action: Action,
    val allowFrom: List<Allowance> = emptyList(),
    val pager: String? = null,
    val coveredBy: Match? = null,
    val silentBack: Boolean = false,
    val goTo: String? = null,
    val navBar: Boolean = false,
    val navTab: String? = null,
    val shields: List<String> = emptyList(),
    val anchors: List<String> = emptyList(),
    val exits: List<String> = emptyList(),
    val onlyFrom: List<String> = emptyList(),
)

/** Permite la regla si se llega desde [place]; con [untilScroll], solo hasta pasar de página. */
@Serializable
data class Allowance(val place: String, val untilScroll: Boolean = false)

/** La regla se cumple si se cumplen todas las condiciones de [allOf] y ninguna de [noneOf]. */
@Serializable
data class Match(val allOf: List<Condition>, val noneOf: List<Condition> = emptyList()) {
    init {
        require(allOf.isNotEmpty()) { "Una regla necesita al menos una condición en allOf" }
    }
}

/**
 * Existe una vista visible con [viewId] y, si se indica, con ese estado de selección y uno
 * de los textos de [text]. El texto sirve para vistas que comparten identificador, como las
 * pestañas de TikTok («Para ti», «Siguiendo»…).
 */
@Serializable
data class Condition(
    val viewId: String,
    val selected: Boolean? = null,
    val text: List<String> = emptyList(),
    /** Si se indica, la vista debe tener (o no) el foco de entrada. */
    val focused: Boolean? = null,
)

@Serializable
sealed interface Action {
    /** Pulsar "atrás". */
    @Serializable
    @SerialName("back")
    data object Back : Action

    /**
     * Pulsar la vista [target] (p. ej. la pestaña de Inicio). Con [text], la que tenga uno de
     * esos textos; sin [target], cualquier vista cuyo texto o descripción sea uno de [text]
     * (p. ej. la pestaña «Mensajes» de TikTok, que no tiene un identificador estable). Si no
     * existe, se hace "atrás".
     */
    @Serializable
    @SerialName("click")
    data class Click(val target: String? = null, val text: List<String> = emptyList()) : Action {
        init {
            require(target != null || text.isNotEmpty()) { "Un click necesita target o text" }
        }
    }
}
