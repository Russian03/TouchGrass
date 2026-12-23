package io.github.russian03.touchgrass.core.rules

import io.github.russian03.touchgrass.core.snapshot.ScreenSnapshot

class RuleEngine(ruleSets: List<RuleSet>) {

    private val rulesByPackage: Map<String, List<Rule>> =
        ruleSets.groupBy({ it.packageName }, { it.rules }).mapValues { (_, lists) -> lists.flatten() }

    private val placesByPackage: Map<String, List<Place>> =
        ruleSets.groupBy({ it.packageName }, { it.places }).mapValues { (_, lists) -> lists.flatten() }

    val packages: Set<String> get() = rulesByPackage.keys

    /** Vistas paginadas en las que se cuenta el scroll, por app. */
    fun pagers(packageName: String): Set<String> = rulesByPackage[packageName].orEmpty().mapNotNull { it.pager }.toSet()

    /**
     * Textos que las reglas de cada vista buscan, por app. Son los únicos que se leen de la
     * pantalla: el resto de textos no se guarda.
     */
    fun texts(packageName: String): Map<String, Set<String>> = (
        rulesByPackage[packageName].orEmpty().map { it.match } +
            rulesByPackage[packageName].orEmpty().mapNotNull { it.coveredBy } +
            placesByPackage[packageName].orEmpty().map { it.match }
        )
        .flatMap { it.allOf + it.noneOf }
        .filter { it.text.isNotEmpty() }
        .groupBy({ it.viewId }, { it.text })
        .mapValues { (_, lists) -> lists.flatten().toSet() }

    /** Vistas de [packageName] cuya posición se lee, para poner un escudo encima (solo ids y bordes, nunca contenido). */
    fun shieldIds(packageName: String): Set<String> =
        rulesByPackage[packageName].orEmpty().flatMap { it.shields + it.anchors + it.exits }.toSet()

    /** Pestañas reales de [packageName] cuya posición se mide para colocar la barra propia. */
    fun anchorIds(packageName: String): Set<String> =
        rulesByPackage[packageName].orEmpty().flatMap { it.anchors }.toSet()

    /**
     * Ids de las pestañas que bloquean con pausa en [packageName]: las que una regla pide seleccionadas y sin
     * texto. Sirven para silenciar al instante cuando el usuario las toca, antes de que la pausa aparezca. No
     * cuentan las reglas de atrás silencioso ni las que redirigen o ponen la barra.
     */
    fun pauseTabIds(packageName: String): Set<String> = rulesByPackage[packageName].orEmpty()
        .filter { !it.silentBack && it.goTo == null && !it.navBar && it.exits.isEmpty() }
        .flatMap { it.match.allOf }
        .filter { it.selected == true && it.text.isEmpty() }
        .map { it.viewId }
        .toSet()

    /** Si alguna regla de [packageName] redirige o pone la barra: sus cambios de pantalla se miran al momento. */
    fun redirects(packageName: String): Boolean =
        rulesByPackage[packageName].orEmpty().any { it.goTo != null || it.navBar || it.exits.isNotEmpty() }

    /** Primer lugar que se reconoce en [snapshot], o `null` si no es ninguno. */
    fun place(snapshot: ScreenSnapshot): String? =
        placesByPackage[snapshot.packageName].orEmpty().firstOrNull { snapshot.satisfies(it.match) }?.id

    /**
     * Primera regla que se cumple en [snapshot] y no está permitida por venir de [origin]
     * (con [scrolled] si el usuario ya ha pasado de página), o `null` si la pantalla está permitida.
     */
    fun evaluate(snapshot: ScreenSnapshot, origin: String? = null, scrolled: Boolean = false): Rule? =
        rulesByPackage[snapshot.packageName].orEmpty().firstOrNull { rule ->
            snapshot.satisfies(rule.match) &&
                (rule.onlyFrom.isEmpty() || origin in rule.onlyFrom) &&
                rule.allowFrom.none { it.place == origin && !(it.untilScroll && scrolled) }
        }

    /**
     * Si [snapshot] es la hoja que tapa [rule] (p. ej. los comentarios sobre un reel). Solo vale
     * para reglas de la misma app y nunca por sí sola: hace falta que [rule] casara antes. Una
     * pantalla sin nada legible cuenta como cubierta: es la hoja abriéndose (TikTok la entrega
     * vacía un instante) y no debe quitar la pausa.
     */
    fun covers(snapshot: ScreenSnapshot, rule: Rule): Boolean =
        rule in rulesByPackage[snapshot.packageName].orEmpty() &&
            rule.coveredBy?.let { snapshot.nodes.isEmpty() || snapshot.satisfies(it) } == true

    private fun ScreenSnapshot.satisfies(match: Match): Boolean =
        match.allOf.all { satisfies(it) } && match.noneOf.none { satisfies(it) }

    private fun ScreenSnapshot.satisfies(condition: Condition): Boolean =
        has(condition.viewId, condition.selected, condition.text, condition.focused)
}
