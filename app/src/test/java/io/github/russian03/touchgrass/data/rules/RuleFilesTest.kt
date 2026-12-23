package io.github.russian03.touchgrass.data.rules

import com.google.common.truth.Truth.assertThat
import io.github.russian03.touchgrass.core.rules.RuleEngine
import io.github.russian03.touchgrass.core.snapshot.ScreenSnapshot
import io.github.russian03.touchgrass.core.snapshot.ViewNode
import io.github.russian03.touchgrass.overlay.NavTab
import java.io.File
import org.junit.Test

/** Comprueba que todos los JSON de reglas que se empaquetan en la app son válidos. */
class RuleFilesTest {

    private val rulesDir = File("src/main/assets/rules")

    @Test
    fun `todos los ficheros de reglas se parsean`() {
        val files = rulesDir.listFiles { f -> f.extension == "json" }.orEmpty()
        assertThat(files).isNotEmpty()
        files.forEach { file ->
            val set = RuleRepository.parse(file.readText())
            assertThat(set.rules).isNotEmpty()
            // El nombre se muestra al pedir tiempo: no puede quedarse en el paquete.
            assertThat(set.name).isNotEqualTo(set.packageName)
            assertThat(set.blocks).isNotEmpty()
            assertThat(set.rules.map { it.id }).containsNoDuplicates()
            assertThat(set.places.map { it.id }).containsNoDuplicates()
            val placeIds = set.places.map { it.id }
            set.rules.flatMap { it.allowFrom }.forEach { assertThat(placeIds).contains(it.place) }
        }
    }

    @Test
    fun `la hoja que tapa una zona no bloquea por si sola`() {
        // Capturas de zonas libres (TikTok 47.7.3): ninguna hoja `coveredBy` casa sin la regla.
        val engines = listOf("tiktok").map { RuleRepository.parse(File(rulesDir, "$it.json").readText()) }
        engines.forEach { set ->
            val engine = RuleEngine(listOf(set))
            val covering = set.rules.mapNotNull { it.coveredBy }
            assertThat(covering).isNotEmpty()
            covering.forEach { match ->
                val sheet = ScreenSnapshot(set.packageName, match.allOf.map { ViewNode(it.viewId) })
                assertThat(engine.evaluate(sheet)).isNull()
            }
        }
    }

    @Test
    fun `instagram lleva a Siguiendo y le pone la barra`() {
        val set = RuleRepository.parse(File(rulesDir, "instagram.json").readText())
        assertThat(set.packageName).isEqualTo("com.instagram.android")
        assertThat(
            set.rules.map {
                it.id
            },
        ).containsAtLeast("following_nav", "reels_tab", "explore_grid", "home_feed", "reels_viewer", "explore_peek")
    }

    @Test
    fun `tiktok bloquea Para ti y Comunidad`() {
        val set = RuleRepository.parse(File(rulesDir, "tiktok.json").readText())
        assertThat(set.packageName).isEqualTo("com.zhiliaoapp.musically")
        assertThat(set.rules.map { it.id }).containsAtLeast("for_you_tab", "community_tab")
    }

    @Test
    fun `solo lo abierto desde Buscar hace atras silencioso`() {
        val instagram = RuleRepository.parse(File(rulesDir, "instagram.json").readText())
        val tiktok = RuleRepository.parse(File(rulesDir, "tiktok.json").readText())
        val silent = instagram.rules.filter { it.silentBack }.map { it.id }
        assertThat(silent).containsExactly("reels_viewer", "explore_blank", "explore_peek", "explore_menu")
        assertThat(tiktok.rules.filter { it.silentBack }).isEmpty()
    }

    @Test
    fun `una regla sin silentBack no hace atras silencioso`() {
        val json =
            """{"version":1,"packageName":"p","rules":[{"id":"r","description":"d",""" +
                """"match":{"allOf":[{"viewId":"v"}]},"action":{"type":"back"}}]}"""
        assertThat(RuleRepository.parse(json).rules.single().silentBack).isFalse()
    }

    @Test
    fun `una regla sin goTo ni navBar no redirige ni pone la barra`() {
        val json =
            """{"version":1,"packageName":"p","rules":[{"id":"r","description":"d",""" +
                """"match":{"allOf":[{"viewId":"v"}]},"action":{"type":"back"}}]}"""
        val rule = RuleRepository.parse(json).rules.single()

        assertThat(rule.goTo).isNull()
        assertThat(rule.navBar).isFalse()
        assertThat(rule.shields).isEmpty()
        assertThat(rule.onlyFrom).isEmpty()
    }

    @Test
    fun `solo Instagram redirige y solo Siguiendo lleva la barra`() {
        val instagram = RuleRepository.parse(File(rulesDir, "instagram.json").readText())
        val tiktok = RuleRepository.parse(File(rulesDir, "tiktok.json").readText())

        assertThat(instagram.rules.filter { it.goTo != null }.map { it.id })
            .containsExactly("reels_tab", "explore_grid", "explore_grid_early", "home_feed")
        assertThat(instagram.rules.filter { it.navBar }.map { it.id })
            .containsExactly("following_nav", "inbox_nav", "profile_nav")
        assertThat(tiktok.rules.filter { it.goTo != null || it.navBar }).isEmpty()
    }

    @Test
    fun `todas las redirecciones llevan a Siguiendo`() {
        val instagram = RuleRepository.parse(File(rulesDir, "instagram.json").readText())

        assertThat(instagram.rules.mapNotNull { it.goTo }.toSet()).containsExactly("following")
    }

    @Test
    fun `la barra de Siguiendo tapa la flecha de volver`() {
        val rule = RuleRepository.parse(File(rulesDir, "instagram.json").readText()).rules.single {
            it.id ==
                "following_nav"
        }

        assertThat(rule.shields).containsExactly("action_bar_button_back")
        assertThat(rule.silentBack).isFalse()
    }

    @Test
    fun `cada barra propia marca su boton y solo ellas`() {
        val instagram = RuleRepository.parse(File(rulesDir, "instagram.json").readText())

        assertThat(instagram.rules.filter { it.navBar }.associate { it.id to it.navTab })
            .containsExactly("following_nav", "home", "inbox_nav", "messages", "profile_nav", "profile")
        // Todos los nombres de botón que usan las reglas existen en la barra.
        instagram.rules.mapNotNull { it.navTab }.forEach { assertThat(NavTab.of(it)).isNotNull() }
        assertThat(instagram.rules.filter { !it.navBar }.mapNotNull { it.navTab }).isEmpty()
    }

    @Test
    fun `las tres barras propias miden las pestañas reales`() {
        val instagram = RuleRepository.parse(File(rulesDir, "instagram.json").readText())

        instagram.rules.filter { it.navBar }.forEach {
            assertThat(it.anchors).containsExactly("feed_tab", "profile_tab")
        }
        assertThat(RuleEngine(listOf(instagram)).anchorIds("com.instagram.android"))
            .containsExactly("feed_tab", "profile_tab")
    }

    @Test
    fun `instagram ya no tiene pausas ni zonas con coveredBy`() {
        val instagram = RuleRepository.parse(File(rulesDir, "instagram.json").readText())
        val pausing = instagram.rules.filter { !it.silentBack && it.goTo == null && !it.navBar && it.exits.isEmpty() }

        assertThat(pausing).isEmpty()
        assertThat(instagram.rules.mapNotNull { it.coveredBy }).isEmpty()
    }
}
