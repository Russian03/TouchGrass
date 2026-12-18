package io.github.russian03.touchgrass.data.rules

import com.google.common.truth.Truth.assertThat
import io.github.russian03.touchgrass.core.blocking.BlockDecision
import io.github.russian03.touchgrass.core.blocking.BlockExit
import io.github.russian03.touchgrass.core.blocking.BlockPolicy
import io.github.russian03.touchgrass.core.budget.BudgetPolicy
import io.github.russian03.touchgrass.core.budget.BudgetState
import io.github.russian03.touchgrass.core.budget.UnlockSession
import io.github.russian03.touchgrass.core.navigation.ViewerSession
import io.github.russian03.touchgrass.core.rules.Action
import io.github.russian03.touchgrass.core.rules.Rule
import io.github.russian03.touchgrass.core.rules.RuleEngine
import io.github.russian03.touchgrass.core.snapshot.ScreenSnapshot
import io.github.russian03.touchgrass.core.snapshot.ViewNode
import io.github.russian03.touchgrass.service.ShowConfirmation
import io.github.russian03.touchgrass.testing.FakeTime
import java.io.File
import org.junit.Test

/**
 * Cuándo salta la pausa de TikTok y adónde lleva «Volver atrás», con las reglas reales y encadenando las piezas
 * como el servicio. Instagram ya no usa pausa (ver `InstagramRulesTest`): solo se comprueba que el desbloqueo de una
 * app no deja libre a la otra.
 */
class BlockingFlowTest {

    private val engine =
        RuleEngine(listOf("instagram", "tiktok").map { RuleRepository.parse(File("$RULES/$it.json").readText()) })

    private val session = ViewerSession()
    private val time = FakeTime()

    /** Último saldo leído; por defecto, sin nada desbloqueado. */
    private var budget = BudgetState()

    /** Regla del último `Block`, como la guarda el servicio para las hojas que tapan la zona. */
    private var held: Rule? = null

    /**
     * Una mirada del servicio a [snapshot] a las [at]: apunta lugar y visor y decide sin pantalla visible y lejos de
     * cualquier salida.
     */
    private fun look(snapshot: ScreenSnapshot, at: Long): BlockDecision {
        BlockPolicy.track(engine, session, snapshot, at)
        val decision =
            BlockPolicy.decide(
                engine,
                snapshot,
                session.origin,
                session.scrolled,
                budget,
                time,
                overlayShowing = false,
                nowMs = at,
                leftAtMs = Long.MIN_VALUE / 2,
                held = held,
            )
        when (decision) {
            is BlockDecision.Block -> held = decision.rule
            is BlockDecision.Free, is BlockDecision.GoTo, is BlockDecision.NavBar, is BlockDecision.Exits -> held = null
            BlockDecision.Keep, is BlockDecision.SilentBack -> Unit
        }
        return decision
    }

    private fun ruleOf(decision: BlockDecision) = (decision as BlockDecision.Block).rule.id

    private fun exitOf(decision: BlockDecision) = (decision as BlockDecision.Block).rule.action

    // Una pantalla de Instagram cualquiera, para comprobar que no se mezclan las apps

    private fun igScreen(vararg ids: String, selected: String? = null) =
        ScreenSnapshot(IG, ids.map { ViewNode(it, selected = it == selected) })

    private val reelsTab =
        igScreen("feed_tab", "clips_tab", "direct_tab", "search_tab", "profile_tab", selected = "clips_tab")

    private val profile = igScreen("profile_viewpager", "profile_tab_layout", "clips_grid_recyclerview")

    // Pantallas de TikTok (identificadores y el texto de las pestañas de arriba)

    private val spanishTabs = listOf("Comunidad", "Siguiendo", "Tienda", "Para ti")

    /** Inicio de TikTok con las pestañas [names] y [selected] elegida. */
    private fun home(selected: String, names: List<String> = spanishTabs): ScreenSnapshot {
        val wanted = engine.texts(TT)[TAB].orEmpty()
        val tabNodes = names.map { ViewNode(TAB, selected = it == selected, text = it.takeIf { t -> t in wanted }) }
        return ScreenSnapshot(TT, tabNodes + ViewNode("viewpager"))
    }

    private val followingExit = Action.Click(target = TAB, text = listOf("Siguiendo", "Following"))

    // TikTok

    @Test
    fun `Para ti salta y lleva a Siguiendo`() {
        val decision = look(home("Para ti"), at = 0)
        assertThat(ruleOf(decision)).isEqualTo("for_you_tab")
        assertThat(exitOf(decision)).isEqualTo(followingExit)
    }

    @Test
    fun `For You en inglés salta`() {
        val decision = look(home("For You", names = listOf("Following", "For You")), at = 0)
        assertThat(ruleOf(decision)).isEqualTo("for_you_tab")
        assertThat(exitOf(decision)).isEqualTo(followingExit)
    }

    @Test
    fun `la salida de Para ti solo pulsa la pestaña Siguiendo`() {
        val exit = exitOf(look(home("Para ti"), at = 0)) as Action.Click
        listOf("Siguiendo", "Following").forEach { assertThat(BlockExit.matchesById(exit, it)).isTrue() }
        listOf("Para ti", "Comunidad", "Tienda", "For You", "Siguiendo 12", null).forEach {
            assertThat(BlockExit.matchesById(exit, it)).isFalse()
        }
    }

    @Test
    fun `Following en inglés queda libre`() {
        val s = home("Following", names = listOf("Following", "For You"))
        assertThat(look(s, at = 0)).isEqualTo(BlockDecision.Free(null))
    }

    @Test
    fun `tras salir de Para ti a Siguiendo no vuelve a saltar`() {
        assertThat(look(home("Para ti"), at = 0)).isInstanceOf(BlockDecision.Block::class.java)
        assertThat(look(home("Siguiendo"), at = 1_500)).isEqualTo(BlockDecision.Free(null))
    }

    @Test
    fun `Comunidad salta y lleva a Siguiendo`() {
        val decision = look(home("Comunidad"), at = 0)
        assertThat(ruleOf(decision)).isEqualTo("community_tab")
        assertThat(exitOf(decision)).isEqualTo(followingExit)
    }

    @Test
    fun `Siguiendo queda libre`() {
        assertThat(look(home("Siguiendo"), at = 0)).isEqualTo(BlockDecision.Free(null))
    }

    @Test
    fun `fallo conocido - Community en inglés queda libre`() {
        // Fallo conocido, pendiente de arreglar: la regla solo reconoce «Comunidad».
        val decision = look(home("Community", names = listOf("Community", "Following", "For You")), at = 0)
        assertThat(decision).isEqualTo(BlockDecision.Free(null))
    }

    @Test
    fun `el origen de Instagram no deja libre nada en TikTok`() {
        look(profile, at = 0)
        assertThat(ruleOf(look(home("Para ti"), at = 100))).isEqualTo("for_you_tab")
    }

    // Comentarios (TikTok 47.7.3: al abrirlos, lo único que se ve es la hoja)

    private val commentsTt =
        ScreenSnapshot(TT, listOf("v3k", "pyh", "ek4", "btm", "env", "ly5", "m5h", "el7", "n13", "uac").map(::ViewNode))

    @Test
    fun `los comentarios de Para ti siguen bloqueados y salen a Siguiendo`() {
        look(home("Para ti"), at = 0)
        val decision = look(commentsTt, at = 100)
        assertThat(ruleOf(decision)).isEqualTo("for_you_tab")
        assertThat(exitOf(decision)).isEqualTo(followingExit)
    }

    @Test
    fun `una pantalla vacia mientras se abren los comentarios no quita la regla`() {
        look(home("Para ti"), at = 0)
        assertThat(ruleOf(look(ScreenSnapshot(TT, emptyList()), at = 100))).isEqualTo("for_you_tab")
        assertThat(ruleOf(look(commentsTt, at = 200))).isEqualTo("for_you_tab")
    }

    @Test
    fun `una pantalla vacia sin regla anterior queda libre`() {
        assertThat(look(ScreenSnapshot(TT, emptyList()), at = 0)).isEqualTo(BlockDecision.Free(null))
    }

    @Test
    fun `los comentarios de Comunidad siguen bloqueados`() {
        look(home("Comunidad"), at = 0)
        assertThat(ruleOf(look(commentsTt, at = 100))).isEqualTo("community_tab")
    }

    @Test
    fun `los comentarios de Siguiendo quedan libres`() {
        look(home("Siguiendo"), at = 0)
        assertThat(look(commentsTt, at = 100)).isEqualTo(BlockDecision.Free(null))
    }

    @Test
    fun `los comentarios de una app no heredan la regla de la otra`() {
        look(reelsTab, at = 0)
        assertThat(look(commentsTt, at = 100)).isEqualTo(BlockDecision.Free(null))
    }

    @Test
    fun `al cerrar los comentarios sobre una zona libre no se bloquea`() {
        look(home("Para ti"), at = 0)
        look(commentsTt, at = 100)
        assertThat(look(home("Siguiendo"), at = 200)).isEqualTo(BlockDecision.Free(null))
        assertThat(look(commentsTt, at = 300)).isEqualTo(BlockDecision.Free(null))
    }

    // Desbloqueo

    @Test
    fun `un desbloqueo de Instagram la deja libre pero no a TikTok`() {
        val now = time.now()
        val unlock =
            UnlockSession(
                packageName = IG,
                minutes = 5,
                startWallMs = now.wallMs - 60_000,
                startElapsedMs = now.elapsedMs - 60_000,
                bootCount = now.bootCount,
            )
        budget = BudgetState(limitMinutes = 10, usedMinutes = 5, unlock = unlock)
        val remaining = BudgetPolicy.unlockRemainingMs(unlock, now)
        assertThat(remaining).isEqualTo(4 * 60_000)
        assertThat(look(reelsTab, at = 0)).isEqualTo(BlockDecision.Free(remaining))
        assertThat(ruleOf(look(home("Para ti"), at = 100))).isEqualTo("for_you_tab")
    }

    // Confirmación

    private val confirmation = ShowConfirmation()

    /** Si la pausa se pondría tras la mirada a [snapshot] a las [at]. */
    private fun confirmed(snapshot: ScreenSnapshot, at: Long): Boolean {
        val key =
            when (val decision = look(snapshot, at)) {
                is BlockDecision.Block -> decision.confirmationKey
                is BlockDecision.SilentBack -> decision.confirmationKey
                else -> error("no hay nada que confirmar: $decision")
            }
        return confirmation.onMatch(key, at)
    }

    @Test
    fun `la misma regla en dos miradas no se confirma antes de tiempo`() {
        assertThat(confirmed(home("Para ti"), at = 0)).isFalse()
        assertThat(confirmed(home("Para ti"), at = ShowConfirmation.CONFIRM_MS - 1)).isFalse()
    }

    @Test
    fun `la misma regla en dos miradas se confirma a tiempo`() {
        assertThat(confirmed(home("Para ti"), at = 0)).isFalse()
        assertThat(confirmed(home("Para ti"), at = ShowConfirmation.CONFIRM_MS)).isTrue()
    }

    @Test
    fun `si cambia la regla entre miradas la espera vuelve a empezar`() {
        assertThat(confirmed(home("Para ti"), at = 0)).isFalse()
        assertThat(confirmed(home("Comunidad"), at = 60)).isFalse()
        assertThat(confirmed(home("Comunidad"), at = ShowConfirmation.CONFIRM_MS)).isFalse()
        assertThat(confirmed(home("Comunidad"), at = 60 + ShowConfirmation.CONFIRM_MS)).isTrue()
    }

    // Salida

    /** Lo que hace «Volver atrás» con la acción de [decision], en orden, si pulsar da [clickWorks]. */
    private fun leave(decision: BlockDecision, clickWorks: Boolean): List<String> {
        val calls = mutableListOf<String>()
        BlockExit.perform(
            exitOf(decision),
            click = {
                calls += "click"
                clickWorks
            },
            back = {
                calls += "back"
                true
            },
        )
        return calls
    }

    @Test
    fun `en TikTok se pulsa el destino`() {
        listOf(home("Para ti"), home("Comunidad")).forEach {
            assertThat(leave(look(it, at = 0), clickWorks = true)).containsExactly("click")
        }
    }

    @Test
    fun `si no se encuentra el destino se hace atrás`() {
        listOf(home("Para ti"), home("Comunidad")).forEach {
            assertThat(leave(look(it, at = 0), clickWorks = false)).containsExactly("click", "back").inOrder()
        }
    }

    private companion object {
        const val RULES = "src/main/assets/rules"
        const val IG = "com.instagram.android"
        const val TT = "com.zhiliaoapp.musically"
        const val TAB = "android:id/text1"
    }
}
