package io.github.russian03.touchgrass.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import io.github.russian03.touchgrass.R
import io.github.russian03.touchgrass.core.blocking.BlockDecision
import io.github.russian03.touchgrass.core.blocking.BlockExit
import io.github.russian03.touchgrass.core.blocking.BlockPolicy
import io.github.russian03.touchgrass.core.blocking.FeedSwitch
import io.github.russian03.touchgrass.core.blocking.SilentBackGuard
import io.github.russian03.touchgrass.core.blocking.UnlockWatch
import io.github.russian03.touchgrass.core.budget.BudgetState
import io.github.russian03.touchgrass.core.navigation.ViewerSession
import io.github.russian03.touchgrass.core.rules.Action
import io.github.russian03.touchgrass.core.rules.Rule
import io.github.russian03.touchgrass.core.rules.RuleEngine
import io.github.russian03.touchgrass.core.snapshot.Bounds
import io.github.russian03.touchgrass.core.snapshot.ScreenSnapshot
import io.github.russian03.touchgrass.data.budget.BudgetRepository
import io.github.russian03.touchgrass.data.rules.RuleRepository
import io.github.russian03.touchgrass.data.stats.StatsRepository
import io.github.russian03.touchgrass.gestures.TouchSignal
import io.github.russian03.touchgrass.overlay.AudioSilencer
import io.github.russian03.touchgrass.overlay.BlockOverlay
import io.github.russian03.touchgrass.overlay.ExitShieldOverlay
import io.github.russian03.touchgrass.overlay.NavBarActions
import io.github.russian03.touchgrass.overlay.NavBarOverlay
import io.github.russian03.touchgrass.overlay.NavTab
import io.github.russian03.touchgrass.overlay.WaitOverlay
import io.github.russian03.touchgrass.overlay.openTouchGrass
import java.util.concurrent.Executors
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

@AndroidEntryPoint
class TouchGrassAccessibilityService : AccessibilityService() {

    @Inject lateinit var ruleRepository: RuleRepository

    @Inject lateinit var budget: BudgetRepository

    @Inject lateinit var stats: StatsRepository

    private lateinit var engine: RuleEngine
    private lateinit var overlay: BlockOverlay
    private lateinit var navBar: NavBarOverlay
    private lateinit var wait: WaitOverlay
    private lateinit var exitShield: ExitShieldOverlay
    private val session = ViewerSession()
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val confirmation = ShowConfirmation()
    private val handler = Handler(Looper.getMainLooper())
    private val evaluateRunnable = Runnable { evaluateCurrentScreen() }

    // Tras un cambio de pantalla el árbol de Instagram tarda un poco en actualizarse: se vuelve a mirar.
    private val followUpRunnable = Runnable { evaluateCurrentScreen() }
    private val followUpLateRunnable = Runnable { evaluateCurrentScreen() }

    // Al caducar un desbloqueo se vuelve a mirar la pantalla aunque Instagram no mande eventos.
    private val expiryRunnable = Runnable { scheduleEvaluation(0) }
    private val scope = MainScope()

    /** Último saldo leído; mientras no se ha leído, no hay nada desbloqueado. */
    private var budgetState: BudgetState? = null

    private var pendingSince: Long? = null
    private var launcher: String? = null
    private var leftAt = Long.MIN_VALUE / 2

    /**
     * Regla del último `Block`. Al abrir los comentarios el reel desaparece de lo que se lee y solo
     * queda la hoja: con esta regla se sigue bloqueando. Se olvida con `Free`, al salir y al apagar.
     */
    private var heldRule: Rule? = null

    /** Si en la última mirada solo se veía la hoja de comentarios sobre una zona bloqueada. */
    private var sheetShown = false

    /** Hay una salida pedida que aún no se ha hecho (ver [leave]). */
    private var leavePending = false

    /** Límite del atrás silencioso (ver [silentBack]). */
    private val silentBackGuard = SilentBackGuard()

    /** «Ir a Siguiendo» en dos pasos (ver [advanceFeedSwitch]). */
    private val feedSwitch = FeedSwitch()
    private val feedSwitchRunnable = Runnable { advanceFeedSwitch() }

    /** Miradas seguidas sin ventana activa mientras hay capa (ver [evaluateCurrentScreen]). */
    private var nullRoots = 0

    /** El panel de notificaciones está abierto: la capa no debe verse encima (ver [checkShade]). */
    private var shadeOpen = false
    private val shadeRunnable = Runnable { checkShade() }

    /** Avisa una sola vez cuando se acaba el tiempo pedido. */
    private val unlockWatch = UnlockWatch()

    /** Trayecto en marcha desde un botón de la barra propia (ver [startTrip]); `null` si no hay. */
    private var trip: Trip? = null

    /** Cuántas miradas seguidas hace que se espera a que «Para ti» deje ver el selector (ver [goFollowingWhenHome]). */
    private var homeWaits = 0
    private val followFromTabRunnable = Runnable { goFollowingWhenHome() }
    private var lastRedirectAt = Long.MIN_VALUE / 2

    /** Hasta cuándo la cuadrícula de Buscar no redirige: se acaba de abrir la barra de búsqueda y aún no tiene el foco. */
    private var searchUntil = Long.MIN_VALUE / 2

    /** Tras pulsar la flecha de la búsqueda se sigue saliendo (resultados, escribir, cuadrícula) hasta «Siguiendo». */
    private var searchExitUntil = Long.MIN_VALUE / 2
    private var lastExitAt = Long.MIN_VALUE / 2

    /** Dónde se vio por última vez la barra real de la app (las pestañas), para poner la propia encima. */
    private var realNav: Bounds? = null

    /** Desde cuándo se está llevando al usuario a «Siguiendo» (con la pantalla de espera puesta); `null` si no. */
    private var redirectingSince: Long? = null

    /** Cuándo se vio por primera vez «Siguiendo» al volver: la espera aguanta [FOLLOWING_SETTLE_MS] desde ahí. */
    private var followingSeenAt: Long? = null

    private var lastEvalAt = 0L

    /** Si «Sin deslizar» sabe que hay tiempo pedido, y cuándo se le avisó por última vez. */
    private var freeAnnounced = false
    private var freeSentAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        engine = RuleEngine(ruleRepository.load())
        val silencer = AudioSilencer(this)
        overlay = BlockOverlay(this, silencer)
        navBar = NavBarOverlay(this)
        realNav = loadRealNav()
        wait = WaitOverlay(this)
        exitShield = ExitShieldOverlay(this)
        launcher = defaultLauncher()
        // Además de Instagram se escucha al launcher, solo para saber al momento que el usuario
        // ha salido a Inicio o a Recientes: de su pantalla no se lee nada.
        serviceInfo =
            serviceInfo.apply {
                // Para saber si el panel de notificaciones está abierto aunque no sea la ventana activa.
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                packageNames = (engine.packages + listOfNotNull(launcher, SYSTEM_UI)).toTypedArray()
            }
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // El servicio está siempre en marcha (también tras reiniciar): desde aquí empiezan las
        // estadísticas y se programa el aviso del resumen mensual.
        scope.launch {
            stats.start()
            // Si se había quitado, los días sin protección quedan marcados.
            stats.markProtectionOn()
        }
        forgetMonthlyReport()
        // Los desbloqueos se piden desde la app, en otro proceso: llegan por el DataStore.
        scope.launch {
            budget.state.collect {
                budgetState = it
                scheduleEvaluation(0)
                // El límite de cada día, para enseñar el de cada mes en las estadísticas.
                if (it.onboardingDone) stats.recordLimit(it.limitMinutes)
            }
        }
    }

    /**
     * Al apagar la pantalla se quita la de bloqueo (si no, taparía el bloqueo del móvil) y se
     * cancela cualquier mirada pendiente, para que no vuelva a ponerla con el móvil apagado.
     */
    private val screenReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        handler.removeCallbacks(evaluateRunnable)
                        pendingSince = null
                        confirmation.reset()
                        heldRule = null
                        overlay.hideKeepingSilence()
                        hideNavNow()
                        exitShield.hide()
                    }
                    // Encendido sin pedir desbloqueo (p. ej. con retardo de bloqueo), o desbloqueado:
                    // si sigue el reel, la pantalla vuelve; si no, vuelve el sonido.
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> scheduleEvaluation(0)
                }
            }
        }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val packageName = event.packageName?.toString()
        if (packageName != null && packageName == launcher) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) onLeftApp()
            return
        }
        if (packageName == SYSTEM_UI) {
            // Panel de notificaciones o ajustes rápidos: de su pantalla no se lee nada, solo se mira de nuevo.
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                ::navBar.isInitialized &&
                (navBar.isShowing || shadeOpen)
            ) {
                checkShade()
            }
            return
        }
        if (!::engine.isInitialized || packageName !in engine.packages) return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
            !overlay.isShowing &&
            isPauseTab(event, packageName!!)
        ) {
            // El usuario acaba de tocar una pestaña bloqueada (p. ej. Reels): el vídeo empieza a sonar ya, y
            // la pausa tarda un momento. Se silencia al instante; si no resulta bloqueada, vuelve el sonido.
            overlay.silenceEarly()
        }
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && overlay.isShowing) {
            // Solo llegan toques a la app mientras la pantalla aparece: el usuario se está yendo
            // (p. ej. a otra pestaña). Se mira enseguida para quitarla antes de que se vea más.
            scheduleEvaluation(CLICK_SETTLE_MS)
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && trackPager(event, packageName!!)) {
            // El usuario acaba de pasar al siguiente reel: no se espera a que la pantalla se calme.
            scheduleEvaluation(0)
            return
        }
        if (isNavigation(event) && engine.redirects(packageName!!)) {
            // Un cambio de pantalla (un toque o una ventana nueva) puede dejar a la vista una pantalla no permitida:
            // se mira al momento, sin esperar a que se calme, y otra vez en unos instantes, por si el árbol aún es
            // el viejo. El resto de eventos sigue el ritmo de siempre (abajo).
            val sinceLast = SystemClock.elapsedRealtime() - lastEvalAt
            scheduleEvaluation((LEADING_EVAL_MIN_MS - sinceLast).coerceAtLeast(0))
            scheduleFollowUps()
            return
        }
        // Instagram emite decenas de eventos por segundo: se evalúa cuando la pantalla se calma,
        // pero sin esperar más de MAX_WAIT_MS (con un vídeo en marcha nunca llega a calmarse).
        val now = SystemClock.elapsedRealtime()
        if (pendingSince == null) pendingSince = now
        val waited = now - pendingSince!!
        val redirecting = engine.redirects(packageName!!)
        val debounce = if (redirecting) FAST_DEBOUNCE_MS else DEBOUNCE_MS
        val maxWait = if (redirecting) FAST_MAX_WAIT_MS else MAX_WAIT_MS
        scheduleEvaluation(debounce.coerceAtMost(maxWait - waited).coerceAtLeast(0))
    }

    /**
     * El usuario ha salido a Inicio o a Recientes: la pantalla de bloqueo se quita al momento y,
     * mientras dura la animación de salida (en la que Instagram aún parece estar delante), no
     * vuelve a ponerse.
     */
    private fun onLeftApp() {
        handler.removeCallbacks(evaluateRunnable)
        pendingSince = null
        trip = null
        redirectingSince = null
        confirmation.reset()
        heldRule = null
        leftAt = SystemClock.elapsedRealtime()
        overlay.hide()
        releaseNav()
        exitShield.hide()
        hideWait()
    }

    /** App de inicio del móvil (la que también muestra Recientes), o `null` si no se encuentra. */
    private fun defaultLauncher(): String? = packageManager
        .resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        ?.activityInfo
        ?.packageName
        ?.takeIf { it != "android" }

    private fun scheduleEvaluation(delayMs: Long) {
        handler.removeCallbacks(evaluateRunnable)
        handler.postDelayed(evaluateRunnable, delayMs)
    }

    /**
     * Las versiones anteriores avisaban del resumen del mes con una alarma y un canal de avisos.
     * Ya no existen: se cancela la alarma que pudiera quedar y se borra el canal. Si no hay nada,
     * no hace nada.
     */
    private fun forgetMonthlyReport() {
        val receiver = Intent().setComponent(ComponentName(this, LEGACY_REPORT_RECEIVER))
        PendingIntent.getBroadcast(
            this,
            LEGACY_REPORT_REQUEST,
            receiver,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )?.let { alarm ->
            getSystemService(AlarmManager::class.java).cancel(alarm)
            alarm.cancel()
        }
        getSystemService(NotificationManager::class.java).deleteNotificationChannel(LEGACY_REPORT_CHANNEL)
    }

    override fun onInterrupt() = Unit

    /**
     * Android lo llama al desactivar TouchGrass en Accesibilidad, pero también al desvincularlo por
     * su cuenta (al cerrar la app, al actualizarla…). Solo lo primero cuenta como quitar la
     * protección: entonces se apunta y se espera a que quede guardado (con tope), porque el proceso
     * puede acabar ya. Si sigue activado en el ajuste, es un corte y no se apunta nada.
     */
    override fun onUnbind(intent: Intent?): Boolean {
        if (!AccessibilityStatus.isEnabledInSettings(this)) {
            runBlocking { withTimeoutOrNull(UNBIND_SAVE_TIMEOUT_MS) { stats.markProtectionOff() } }
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        scope.cancel()
        handler.removeCallbacks(evaluateRunnable)
        handler.removeCallbacks(expiryRunnable)
        reader.shutdownNow()
        handler.removeCallbacks(feedSwitchRunnable)
        handler.removeCallbacks(shadeRunnable)
        handler.removeCallbacks(followUpRunnable)
        handler.removeCallbacks(followUpLateRunnable)
        if (::overlay.isInitialized) {
            unregisterReceiver(screenReceiver)
            overlay.release()
            navBar.release()
            exitShield.hide()
            hideWait()
        }
        super.onDestroy()
    }

    /**
     * Cuenta los cambios de página del visor para saber si el usuario ha pasado al siguiente reel.
     * Devuelve `true` justo cuando lo hace.
     */
    private fun trackPager(event: AccessibilityEvent, packageName: String): Boolean {
        val viewId = event.source?.viewIdResourceName?.substringAfter(":id/") ?: return false
        if (viewId !in engine.pagers(packageName)) return false
        val before = session.scrolled
        session.onPagerScrolled(SystemClock.elapsedRealtime())
        return !before && session.scrolled
    }

    /** Lee la pantalla en un hilo aparte: leer el árbol de Instagram son cientos de llamadas y bloqueaba el dibujo. */
    private val reader = Executors.newSingleThreadExecutor()
    private var reading = false
    private var readAgain = false

    /** Sube cada vez que se quita algo desde fuera (salir, apagar, tocar...): una lectura vieja ya no vale. */
    private var generation = 0

    /** Lo que se ha leído de la pantalla, listo para decidir en el hilo principal. */
    private sealed interface Read {
        data object NoRoot : Read

        data object VolumePanel : Read

        data object NotWatched : Read

        data class Screen(val root: AccessibilityNodeInfo, val packageName: String, val snapshot: ScreenSnapshot) :
            Read
    }

    private fun evaluateCurrentScreen() {
        pendingSince = null
        lastEvalAt = SystemClock.elapsedRealtime()
        // Con la pantalla apagada o el móvil bloqueado no se pone nada (taparía la pantalla de
        // bloqueo del móvil) y, si estaba puesta, se quita sin devolver el sonido. La mirada
        // periódica lo detecta incluso antes de que llegue el aviso de pantalla apagada.
        if (!power.isInteractive || keyguard.isKeyguardLocked) {
            confirmation.reset()
            heldRule = null
            if (overlay.isShowing) overlay.hideKeepingSilence()
            hideNavNow()
            return
        }
        if (shadeOpen) {
            // Con el panel de notificaciones abierto no hay capa (ni se vuelve a poner por encima), pero el
            // vídeo de debajo sigue en silencio hasta que el panel se cierre.
            hideNavNow()
            return
        }
        // Una lectura a la vez: si llega otra petición mientras se lee, se vuelve a leer al acabar.
        if (reading) {
            readAgain = true
            return
        }
        reading = true
        val startedAt = generation
        reader.execute {
            val read = runCatching { readScreen() }.getOrDefault(Read.NoRoot)
            handler.post {
                reading = false
                if (startedAt != generation) {
                    // Algo quitó la capa mientras se leía: lo leído ya es viejo. Se vuelve a leer.
                    scheduleEvaluation(0)
                } else {
                    applyRead(read)
                    if (readAgain) {
                        readAgain = false
                        scheduleEvaluation(0)
                    }
                }
            }
        }
    }

    /** La parte pesada: ventana de la app y su árbol. Se hace fuera del hilo principal. */
    private fun readScreen(): Read {
        val root = appRoot() ?: return Read.NoRoot
        val pkg = root.packageName?.toString() ?: return Read.NotWatched
        if (pkg !in engine.packages) return if (isVolumePanel(root)) Read.VolumePanel else Read.NotWatched
        return Read.Screen(
            root,
            pkg,
            SnapshotBuilder.build(root, engine.texts(pkg), engine.shieldIds(pkg)),
        )
    }

    /** Decide y actúa con lo leído, en el hilo principal. */
    private fun applyRead(read: Read) {
        if (!power.isInteractive || keyguard.isKeyguardLocked || shadeOpen) return
        if (read !is Read.NoRoot) nullRoots = 0
        when (read) {
            // A veces la ventana activa no está disponible un instante: entonces no se cambia nada.
            Read.NoRoot -> {
                // Con la barra puesta no puede quedarse congelada: se sigue mirando y, si la ventana no vuelve en
                // un momento, se quita.
                if (wait.isShowing) {
                    // Durante el cambio de pestaña la ventana de Instagram falta un instante: la barra se queda y la
                    // espera ya tiene su propio tope.
                    scheduleEvaluation(NAV_POLL_MS)
                } else if (navBar.isShowing) {
                    if (++nullRoots >= MAX_NULL_ROOTS) hideNavNow() else scheduleEvaluation(NAV_POLL_MS)
                }
            }
            Read.VolumePanel -> {
                // El panel de volumen es una ventana del sistema (en Xiaomi, `miui.systemui.plugin`, a pantalla
                // completa): no es salir de la app. La barra se queda.
                if (navBar.isShowing || wait.isShowing) scheduleEvaluation(NAV_POLL_MS)
            }
            Read.NotWatched -> {
                // Solo recibimos eventos de Instagram: si el usuario se ha ido, la pantalla no debe quedarse.
                confirmation.reset()
                heldRule = null
                overlay.hide()
                releaseNav()
                redirectingSince = null
                exitShield.hide()
                hideWait()
            }
            is Read.Screen -> applyScreen(read.root, read.packageName, read.snapshot)
        }
    }

    private fun applyScreen(root: AccessibilityNodeInfo, packageName: String, snapshot: ScreenSnapshot) {
        val now = SystemClock.elapsedRealtime()
        BlockPolicy.track(engine, session, snapshot, now)
        // La barra se deja preparada (invisible) para que, al hacer falta, salga al instante y sin tirones.
        if (engine.redirects(packageName)) navBar.prepare(realNav)

        val decided =
            BlockPolicy.decide(
                engine,
                snapshot,
                session.origin,
                session.scrolled,
                budgetState,
                budget::now,
                overlay.isShowing,
                now,
                leftAt,
                heldRule,
            )
        // Tras pedir la barra de búsqueda, la cuadrícula puede seguir en el árbol mientras se escribe: no se redirige.
        val decision =
            if (decided is BlockDecision.GoTo && decided.rule.id == EXPLORE_GRID_RULE && now < searchUntil) {
                BlockDecision.Free()
            } else {
                decided
            }
        sheetShown = BlockPolicy.isOverSheet(engine, snapshot, session.origin, session.scrolled, heldRule)
        // Se acaba el tiempo pedido: a «Siguiendo» desde donde se esté, con un aviso.
        val remaining = BlockPolicy.unlockRemainingMs(budgetState, packageName, budget::now)
        remaining?.let(::scheduleExpiry)
        if (engine.redirects(packageName)) announceFree(remaining, now)
        if (engine.redirects(packageName) && unlockWatch.justExpired(packageName, remaining)) {
            Toast.makeText(this, R.string.time_over, Toast.LENGTH_LONG).show()
            redirectingSince = now
            syncWait()
            hideNav()
            wait.afterDrawn { goFollowing() }
            scheduleEvaluation(TRIP_STEP_MS)
            return
        }
        if (trip?.let { now - it.startedAt > TRIP_MS } == true) endTrip()
        rememberRealNav(packageName, snapshot)
        // Tras el último botón del trayecto se espera a que cambie la pantalla (ya no es Inicio ni Siguiendo) y se
        // quita la espera al momento; si no cambia, a los pocos segundos.
        trip?.let { current ->
            val clickedAt = current.finalClickAt ?: return@let
            val stillOld = decision is BlockDecision.GoTo || decision is BlockDecision.NavBar && isFollowing(decision)
            // Mensajes y perfil acaban al verse su barra; mientras carga (una pantalla de paso, sin reconocer) la espera
            // y la barra se quedan. Crear y Buscar no tienen barra: basta con que ya no sea la pantalla de antes.
            val arrived =
                if (current.target == NavTab.Messages || current.target == NavTab.Profile) {
                    decision is BlockDecision.NavBar && NavTab.of(decision.rule.navTab) == current.target
                } else {
                    !stillOld
                }
            if (now - clickedAt > TRIP_ARRIVE_MAX_MS || now - clickedAt > TRIP_ARRIVE_MIN_MS && arrived) endTrip()
        }
        updateRedirecting(decision, remaining, now)
        syncWait()
        // Un botón de la barra propia lleva a otra pantalla: hasta llegar, ni se redirige ni se pone la barra.
        if (trip != null && (decision is BlockDecision.GoTo || decision is BlockDecision.NavBar)) {
            hideNav()
            advanceTrip(root, SystemClock.elapsedRealtime())
            return
        }
        // Mientras se lleva a «Siguiendo» desde mensajes o perfil, la barra de esas pantallas no vuelve a aparecer.
        if (decision !is BlockDecision.NavBar || redirectingSince != null && !isFollowing(decision)) hideNav()
        if (decision !is BlockDecision.Exits) exitShield.hide()
        when (decision) {
            is BlockDecision.Free -> {
                // Con un desbloqueo en marcha se sigue la navegación, pero no se bloquea nada.
                decision.unlockRemainingMs?.let(::scheduleExpiry)
                confirmation.reset()
                heldRule = null
                silentBackGuard.reset()
                overlay.hide()
                recoverRedirect(snapshot, now)
            }
            is BlockDecision.NavBar -> {
                confirmation.reset()
                heldRule = null
                silentBackGuard.reset()
                overlay.hide()
                if (redirectingSince != null) {
                    scheduleEvaluation(NAV_POLL_MS)
                    return
                }
                // Los botones miran la pantalla de ahora, no la de cuando se puso la barra (que no se rehace al cambiar).
                navOnFollowing = isFollowing(decision)
                navBar.show(
                    decision.shields,
                    NavBarActions(
                        // Desde mensajes o perfil se pasa antes por Inicio, que es donde está el «+».
                        onAdd = { startTrip(Trip(if (navOnFollowing) null else HOME_TAB, ADD_ID, NavTab.Add)) },
                        onMessages = { startTrip(Trip(MESSAGES_TAB, null, NavTab.Messages)) },
                        onHome = { if (!navOnFollowing) startFollowing() },
                        onSearch = { startTrip(Trip(SEARCH_TAB, SEARCH_BAR_ID, NavTab.Search)) },
                        onProfile = { startTrip(Trip(PROFILE_TAB, null, NavTab.Profile)) },
                        onTouchGrass = {
                            openTouchGrass(this)
                            hideNav()
                        },
                    ),
                    tab = NavTab.of(decision.rule.navTab),
                    over = realNav,
                )
            }
            is BlockDecision.Exits -> {
                confirmation.reset()
                heldRule = null
                silentBackGuard.reset()
                overlay.hide()
                if (decision.rule.id == SEARCH_EXIT_RULE && now < searchExitUntil) {
                    // Instagram devolvió a una pantalla intermedia de la búsqueda: se sigue saliendo.
                    if (now - lastExitAt > EXIT_AGAIN_MS) onExitTap(decision.rule)
                    scheduleEvaluation(NAV_POLL_MS)
                } else {
                    exitShield.show(decision.zones) { onExitTap(decision.rule) }
                }
            }
            is BlockDecision.GoTo -> {
                confirmation.reset()
                heldRule = null
                overlay.hide()
                redirect(now)
            }
            BlockDecision.Keep -> {
                // Tras «Volver atrás» con los comentarios abiertos el reel sigue delante y la app puede
                // no mandar eventos: se vuelve a mirar cuando acabe el enfriamiento.
                if (!overlay.isShowing) scheduleEvaluation(BlockPolicy.cooldownRemainingMs(now, leftAt))
            }
            is BlockDecision.Block -> {
                heldRule = decision.rule
                // El reel no debe oírse mientras se confirma: se silencia ya (si no se confirma, vuelve el sonido).
                overlay.silenceEarly()
                // Se vuelve a mirar en un momento: si sigue igual, entonces se pone.
                if (!confirmation.onMatch(decision.confirmationKey, now)) {
                    scheduleEvaluation(confirmation.remainingMs(now))
                } else {
                    confirmation.reset()
                    overlay.show(
                        onLeave = { leave(decision.rule, packageName) },
                        // Solo cuenta si ha llegado a aparecer del todo (no si se ha ido mientras aparecía).
                        onSettled = { scope.launch { stats.recordBlock(packageName) } },
                    )
                }
            }
            is BlockDecision.SilentBack -> silentBack(decision, now)
        }

        // Mientras se ve la pantalla se sigue mirando la de debajo: así se quita al salir de
        // Instagram o al hacer atrás, aunque el sistema no nos avise con ningún evento.
        if (overlay.isShowing) {
            handler.postDelayed(evaluateRunnable, OVERLAY_POLL_MS)
        } else if (navBar.isShowing || trip != null || redirectingSince != null) {
            handler.postDelayed(evaluateRunnable, NAV_POLL_MS)
        }
    }

    /** Programa dos miradas más tras un cambio de pantalla, por si la primera ve aún el árbol viejo. */
    private fun scheduleFollowUps() {
        handler.removeCallbacks(followUpRunnable)
        handler.removeCallbacks(followUpLateRunnable)
        handler.postDelayed(followUpRunnable, FOLLOW_UP_MS)
        handler.postDelayed(followUpLateRunnable, FOLLOW_UP_LATE_MS)
    }

    /** Si [event] es un cambio de pantalla (un toque o una ventana nueva), no un cambio de contenido o un scroll. */
    private fun isNavigation(event: AccessibilityEvent): Boolean =
        event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED

    /** Si [event] es el toque de una pestaña que bloquea con pausa (la que mira alguna regla marcada como seleccionada). */
    private fun isPauseTab(event: AccessibilityEvent, packageName: String): Boolean {
        val id = event.source?.viewIdResourceName ?: return false
        return engine.pauseTabIds(packageName).any { id.endsWith(":id/$it") }
    }

    /**
     * Raíz de la ventana de la app que hay debajo: la ventana de aplicación de más arriba (Instagram, su menú
     * emergente, o la de otra app si el usuario se ha ido a otra). Las ventanas del sistema (notificaciones
     * emergentes, panel de volumen, la propia capa o pausa de TouchGrass) no cuentan: con la lista de ventanas
     * activada pueden ser la «ventana activa» sin que el usuario haya salido de la app. El panel de
     * notificaciones se vigila aparte ([checkShade]).
     */
    private fun appRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        val pkg = active?.packageName?.toString()
        // Lo normal (la ventana activa es la de la app): sin tocar la lista de ventanas, que cuesta más.
        if (active != null && pkg != packageName && pkg != SYSTEM_UI && pkg != MIUI_SYSTEM_UI_PLUGIN) return active
        return windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.root ?: active
    }

    /**
     * Mira si el panel de notificaciones está abierto y, si lo está, quita la capa y vuelve a mirar cada
     * [SHADE_POLL_MS] hasta que se cierre. Con la capa puesta (que tiene el foco) el panel no pasa a ser la
     * ventana activa, así que no basta con mirar la ventana activa. No lee nada del panel: solo si su vista
     * `notification_panel` se ve.
     */
    private fun checkShade() {
        handler.removeCallbacks(shadeRunnable)
        shadeOpen = isShadeVisible()
        if (shadeOpen) {
            // La barra se quita mientras el panel esté abierto (se dibujaría encima).
            hideNavNow()
            handler.postDelayed(shadeRunnable, SHADE_POLL_MS)
        } else {
            scheduleEvaluation(0)
        }
    }

    private fun isShadeVisible(): Boolean = windows.any { window ->
        window.type == AccessibilityWindowInfo.TYPE_SYSTEM &&
            window.root?.let { root ->
                root.packageName?.toString() == SYSTEM_UI &&
                    root.findAccessibilityNodeInfosByViewId("$SYSTEM_UI:id/$SHADE_PANEL_ID").any { it.isVisibleToUser }
            } == true
    }

    /** Si [root] es el panel de volumen del sistema (tiene su vista `volume_dialog`, en AOSP y en MIUI). */
    private fun isVolumePanel(root: AccessibilityNodeInfo): Boolean =
        root.findAccessibilityNodeInfosByViewId("${root.packageName}:id/$VOLUME_DIALOG_ID").isNotEmpty()

    /** Apunta dónde está la barra real de la app, si en esta pantalla se ven sus pestañas (se mide su caja, nada más). */
    private fun rememberRealNav(packageName: String, snapshot: ScreenSnapshot) {
        val boxes = engine.anchorIds(packageName).mapNotNull { snapshot.boxes[it] }
        if (boxes.size < 2) return
        val measured =
            Bounds(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
        val metrics = resources.displayMetrics
        val plausible =
            measured.bottom > metrics.heightPixels * NAV_MIN_BOTTOM &&
                measured.right - measured.left > metrics.widthPixels * NAV_MIN_WIDTH &&
                measured.height in
                (NAV_MIN_HEIGHT_DP * metrics.density).toInt()..(NAV_MAX_HEIGHT_DP * metrics.density).toInt()
        if (!plausible) return
        val tolerance = NAV_TOLERANCE_DP * metrics.density
        fun close(a: Bounds, b: Bounds) = abs(a.left - b.left) <= tolerance &&
            abs(a.top - b.top) <= tolerance &&
            abs(a.right - b.right) <= tolerance &&
            abs(a.bottom - b.bottom) <= tolerance
        val known = realNav
        when {
            known == null -> accept(measured)
            close(known, measured) -> navCandidate = null
            // Un valor distinto solo vale si se repite: durante una animación las pestañas pasan por sitios intermedios.
            navCandidate?.let { close(it, measured) } == true -> accept(measured)
            else -> navCandidate = measured
        }
    }

    private var navCandidate: Bounds? = null

    /** Si la barra propia está sobre «Siguiendo» (y no sobre mensajes o perfil); lo leen sus botones al pulsarse. */
    private var navOnFollowing = false

    private fun accept(bounds: Bounds) {
        realNav = bounds
        navCandidate = null
        getSharedPreferences(NAV_PREFS, MODE_PRIVATE).edit()
            .putString(
                NAV_KEY,
                "${resources.displayMetrics.widthPixels},${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}",
            )
            .apply()
    }

    /** La última posición medida de la barra real, si se guardó con este mismo ancho de pantalla. */
    private fun loadRealNav(): Bounds? {
        val parts = getSharedPreferences(NAV_PREFS, MODE_PRIVATE).getString(NAV_KEY, null)?.split(",")
            ?.mapNotNull { it.toIntOrNull() } ?: return null
        if (parts.size != 5 || parts[0] != resources.displayMetrics.widthPixels) return null
        return Bounds(parts[1], parts[2], parts[3], parts[4])
    }

    /** Cuándo fue el último atrás de recuperación (ver [recoverRedirect]). */
    private var lastRecoverAt = Long.MIN_VALUE / 2

    /**
     * Si se lleva a «Siguiendo» y la pantalla se queda en otra libre sin que nada avance (p. ej. un visor de historias
     * abierto sin querer), un atrás la cierra: al volver a Inicio se vuelve a redirigir.
     */
    private fun recoverRedirect(snapshot: ScreenSnapshot, now: Long) {
        if (redirectingSince == null || trip != null || feedSwitch.isActive) return
        if (snapshot.has(FEED_MENU_ID)) return
        if (now - lastRedirectAt < RECOVER_AFTER_MS || now - lastRecoverAt < RECOVER_AFTER_MS) return
        lastRecoverAt = now
        pressBack()
    }

    /** Quita la pantalla de espera y su tope: si el tope se quedara pendiente, mataría la siguiente espera. */
    private fun hideWait() {
        handler.removeCallbacks(waitWatchdog)
        wait.hide()
    }

    /** Si [decision] es la de «Siguiendo» (la única pantalla a la que se llega, no de la que se sale). */
    private fun isFollowing(decision: BlockDecision.NavBar): Boolean = decision.rule.id == FOLLOWING_RULE

    /**
     * Se ha tocado un botón de salida de [rule] (flecha de la búsqueda, cruz de crear): la pantalla de espera sale
     * al momento, antes de que Instagram cambie, y después se hace lo que dice la regla (pulsar el botón o un atrás).
     */
    private fun onExitTap(rule: Rule) {
        if (appRoot() == null) return
        val tappedAt = SystemClock.elapsedRealtime()
        lastExitAt = tappedAt
        if (rule.id == SEARCH_EXIT_RULE) {
            searchExitUntil = tappedAt + SEARCH_EXIT_MS
            searchUntil = Long.MIN_VALUE / 2
        }
        redirectingSince = tappedAt
        syncWait()
        exitShield.hide()
        val action = rule.action
        // Solo cuando la espera ya se ve se toca el botón de Instagram: si no, empezaría a moverse antes.
        wait.afterDrawn {
            val root = appRoot()
            // La cruz de crear no responde a un clic accesible: se cierra con un atrás, como el botón del móvil.
            if (root == null || action !is Action.Click || !clickNode(root, action)) pressBack()
            scheduleEvaluation(TRIP_POLL_MS)
        }
    }

    /** El botón de la casa de la barra de mensajes: a «Siguiendo» con la pantalla de espera puesta. */
    private fun startFollowing() {
        redirectingSince = SystemClock.elapsedRealtime()
        // Primero se pone la espera y después se quita la barra: nunca hay un hueco entre las dos.
        syncWait()
        hideNav()
        wait.afterDrawn { goFollowing() }
        scheduleEvaluation(TRIP_STEP_MS)
    }

    /**
     * Apunta si se está llevando al usuario a «Siguiendo»: empieza al redirigir y acaba al llegar, al pedir tiempo o
     * pasado [WAIT_MAX_MS] (para que la pantalla de espera nunca se quede).
     */
    private fun updateRedirecting(decision: BlockDecision, remaining: Long?, now: Long) {
        val since = redirectingSince
        val arrived = decision is BlockDecision.NavBar && isFollowing(decision) && trip == null
        if (!arrived) {
            followingSeenAt = null
        } else if (followingSeenAt == null) {
            followingSeenAt = now
        }
        redirectingSince = when {
            remaining != null -> null
            since != null && now - since > WAIT_MAX_MS -> null
            // Instagram aún desliza «Siguiendo» al entrar: la espera se queda hasta que acabe esa animación.
            arrived -> if (since != null && now - (followingSeenAt ?: now) < FOLLOWING_SETTLE_MS) since else null
            decision is BlockDecision.GoTo && trip == null -> since ?: now
            else -> since
        }
    }

    /**
     * Si hay un trayecto o una redirección en marcha, pone la pantalla de espera (blanca, con una ruedita) por encima
     * de la barra propia, que se queda debajo, quieta y marcando el destino; si no, la quita.
     */
    private fun syncWait() {
        if (trip != null || redirectingSince != null) {
            if (!wait.isShowing) {
                handler.postDelayed(waitWatchdog, WAIT_MAX_MS)
            }
            // Con foco para tragarse el atrás, salvo al ir a escribir en Buscar (el teclado necesita el foco).
            // La marca de la barra se desliza hacia donde se va: el botón del trayecto o, si no, «Siguiendo».
            val destination = trip?.target ?: NavTab.Home
            navBar.freeze(destination, realNav)
            wait.show(blockBack = trip?.last != SEARCH_BAR_ID, height = navBar.top(realNav))
        } else if (wait.isShowing) {
            handler.removeCallbacks(waitWatchdog)
            hideWait()
        }
    }

    /** Si la pantalla de espera lleva demasiado, se quita sea cual sea el motivo: nunca debe quedarse puesta. */
    private val waitWatchdog = Runnable {
        trip = null
        redirectingSince = null
        hideWait()
        scheduleEvaluation(0)
    }

    /** Quita la barra de navegación propia, salvo mientras se ve la pantalla de espera: ahí se queda quieta debajo. */
    private fun hideNav() {
        generation++
        if (!wait.isShowing) navBar.hide()
    }

    /** Quita la barra aunque haya pantalla de espera (pantalla apagada, panel de notificaciones, otra app...). */
    private fun hideNavNow() {
        generation++
        navBar.hide()
    }

    /** Quita la ventana de la barra del todo: al salir de la app no debe quedar ninguna ventana puesta. */
    private fun releaseNav() {
        generation++
        navBar.release()
    }

    /** Lleva a «Siguiendo» una pantalla no permitida, sin repetirse mientras ya está en marcha (ver [goFollowing]). */
    private fun redirect(now: Long) {
        if (feedSwitch.isActive || now - lastRedirectAt < REDIRECT_GAP_MS) return
        lastRedirectAt = now
        wait.afterDrawn { goFollowing() }
    }

    /** «Ir a Siguiendo»: si no se está en Inicio, primero se va a Inicio; luego dos pasos (ver [advanceFeedSwitch]). */
    private fun goFollowing() {
        homeWaits = 0
        goFollowingWhenHome()
    }

    /** Desde Reels, Buscar o un chat no hay selector de cabecera: primero se va a Inicio y se espera a que salga. */
    private fun goFollowingWhenHome() {
        handler.removeCallbacks(followFromTabRunnable)
        lastRedirectAt = SystemClock.elapsedRealtime()
        val root = appRoot() ?: return
        if (isVisible(root, FEED_SELECTOR_ID)) {
            feedSwitch.start(SystemClock.elapsedRealtime())
            advanceFeedSwitch()
            return
        }
        if (homeWaits == 0) clickVisible(root, HOME_TAB)
        if (++homeWaits < HOME_WAITS) handler.postDelayed(followFromTabRunnable, FEED_SWITCH_POLL_MS)
    }

    /** Un trayecto desde la barra propia: ir a [tab] (o solo atrás hasta Inicio) y, al llegar, pulsar [last]. */
    private class Trip(val tab: String?, val last: String?, val target: NavTab) {
        var startedAt = 0L
        var lastStepAt = Long.MIN_VALUE / 2
        var backed = false
        var tabClickedAt: Long? = null

        /** Cuándo se pulsó el último botón del trayecto: desde ahí se espera a que llegue la pantalla. */
        var finalClickAt: Long? = null
    }

    /** Acaba el trayecto: lo que se vio de paso (Inicio) no es una redirección pendiente, y la espera se quita. */
    private fun endTrip() {
        trip = null
        redirectingSince = null
        syncWait()
    }

    private fun startTrip(newTrip: Trip) {
        newTrip.startedAt = SystemClock.elapsedRealtime()
        trip = newTrip
        // Primero se pone la espera y después se quita la barra: nunca hay un hueco entre las dos.
        syncWait()
        hideNav()
        scheduleEvaluation(0)
    }

    /**
     * Un paso del trayecto: pulsa la pestaña (o el botón final) si se ve; si no se ve ninguna (estamos en
     * «Siguiendo», que no tiene barra), hace un atrás hasta Inicio, una sola vez. Con tope de [TRIP_MS].
     */
    private fun advanceTrip(root: AccessibilityNodeInfo, now: Long) {
        val current = trip ?: return
        if (now - current.startedAt > TRIP_MS) {
            endTrip()
            return
        }
        if (current.finalClickAt != null) {
            scheduleEvaluation(TRIP_POLL_MS)
            return
        }
        // Hasta que la pantalla de espera no se ve, no se toca nada de Instagram.
        if (!wait.isDrawn) {
            scheduleEvaluation(DRAW_POLL_MS)
            return
        }
        if (now - current.lastStepAt >= TRIP_STEP_MS) {
            val tab = current.tab
            val last = current.last
            val tabDone = tab == null || current.tabClickedAt != null
            when {
                tabDone && last != null && clickVisible(root, last) -> {
                    current.lastStepAt = now
                    if (last == SEARCH_BAR_ID) searchUntil = now + SEARCH_GRACE_MS
                    current.finalClickAt = now
                }
                !tabDone && clickVisible(root, tab) -> {
                    current.lastStepAt = now
                    current.tabClickedAt = now
                    if (last == null) current.finalClickAt = now
                }
                !current.backed && !tabDone -> goBackFromFollowing(current, now)
                !current.backed && tab == null -> goBackFromFollowing(current, now)
            }
        }
        scheduleEvaluation(TRIP_POLL_MS)
    }

    /** Atrás desde «Siguiendo» hacia Inicio, una vez, soltando antes el foco de la barra. */
    private fun goBackFromFollowing(current: Trip, now: Long) {
        current.backed = true
        current.lastStepAt = now
        handler.postDelayed({ pressBack() }, FOCUS_RELEASE_MS)
    }

    /** Un atrás propio: la pantalla de espera, que se traga los del usuario, suelta el foco para dejarlo pasar. */
    private fun pressBack() {
        wait.passBack { performGlobalAction(GLOBAL_ACTION_BACK) }
    }

    private fun isVisible(root: AccessibilityNodeInfo, id: String): Boolean = root
        .findAccessibilityNodeInfosByViewId(SnapshotBuilder.resourceName("${root.packageName}", id))
        .any { it.isVisibleToUser }

    /** Pulsa la vista [id] solo si se ve; `false` si no. */
    private fun clickVisible(root: AccessibilityNodeInfo, id: String): Boolean = root
        .findAccessibilityNodeInfosByViewId(SnapshotBuilder.resourceName("${root.packageName}", id))
        .firstOrNull { it.isVisibleToUser }
        ?.let(::clickableSelfOrParent)
        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true

    /**
     * Cambia Inicio de «Para ti» a «Siguiendo» (Instagram 454): pulsa el selector de la cabecera y,
     * cuando sale el menú (otra ventana, que pasa a ser la activa), pulsa «Siguiendo». Se mira cada
     * [FEED_SWITCH_POLL_MS] mientras haya salida en marcha. No cuenta en las estadísticas.
     */
    private fun advanceFeedSwitch() {
        handler.removeCallbacks(feedSwitchRunnable)
        if (!feedSwitch.isActive) return
        val root = appRoot()
        if (root != null) {
            val pkg = root.packageName.toString()
            val menuShown = root.findAccessibilityNodeInfosByViewId(
                SnapshotBuilder.resourceName(pkg, FEED_MENU_ID),
            ).isNotEmpty()
            when (feedSwitch.next(SystemClock.elapsedRealtime(), menuShown)) {
                FeedSwitch.Step.OpenMenu -> clickNode(root, Action.Click(target = FEED_SELECTOR_ID))
                FeedSwitch.Step.PickFollowing -> pickFollowing(root, pkg)
                FeedSwitch.Step.None -> Unit
            }
        }
        if (feedSwitch.isActive) handler.postDelayed(feedSwitchRunnable, FEED_SWITCH_POLL_MS)
    }

    /** Pulsa «Siguiendo» en el menú del selector (texto exacto, no «contiene»). */
    private fun pickFollowing(root: AccessibilityNodeInfo, packageName: String) {
        root.findAccessibilityNodeInfosByViewId(SnapshotBuilder.resourceName(packageName, FEED_MENU_ITEM_ID))
            .firstOrNull { item ->
                FOLLOWING_LABELS.any {
                    BlockExit.matchesText(it, item.text?.toString(), item.contentDescription?.toString())
                }
            }
            ?.let(::clickableSelfOrParent)
            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /**
     * Regla `silentBack` (vista previa o menú de Buscar): sin pausa, un atrás que cierra lo que
     * haya abierto, tanto si el dedo sigue abajo como si ya soltó. Se hace solo si la regla sigue
     * casando en una segunda mirada (la confirmación: si el usuario soltó y ya se ve la
     * cuadrícula, no hay atrás, que lo sacaría de Buscar). [silentBackGuard] evita el bucle si la
     * app no se cierra. No cuenta en las estadísticas.
     */
    private fun silentBack(decision: BlockDecision.SilentBack, now: Long) {
        // Otra pausa o una salida pendiente tienen prioridad: no se mezcla un atrás con ellas.
        if (overlay.isShowing || leavePending) return
        if (!confirmation.onMatch(decision.confirmationKey, now)) {
            scheduleEvaluation(confirmation.remainingMs(now))
            return
        }
        confirmation.reset()
        if (silentBackGuard.tryAcquire(now)) {
            pressBack()
        }
        // Si sigue igual tras el atrás, se vuelve a mirar cuando acabe el enfriamiento (hasta el tope).
        if (!silentBackGuard.isExhausted) scheduleEvaluation(silentBackGuard.remainingMs(now))
    }

    /**
     * Le dice a «Sin deslizar» (otro servicio, en otro proceso) cuánto tiempo pedido queda, para que no actúe
     * mientras dura. Se repite cada pocos segundos por si se conecta a mitad, y al acabar avisa de que ya no hay.
     */
    private fun announceFree(remainingMs: Long?, now: Long) {
        val free = remainingMs != null && remainingMs > 0
        if (!free && !freeAnnounced) return
        if (free && freeAnnounced && now - freeSentAt < FREE_RESEND_MS) return
        freeAnnounced = free
        freeSentAt = now
        sendBroadcast(
            Intent(TouchSignal.FREE)
                .setPackage(packageName)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(TouchSignal.EXTRA_MS, remainingMs ?: 0L),
        )
    }

    /** Deja programada otra evaluación para cuando caduque el desbloqueo al que le quedan [remainingMs]. */
    private fun scheduleExpiry(remainingMs: Long) {
        handler.removeCallbacks(expiryRunnable)
        handler.postDelayed(expiryRunnable, remainingMs + EXPIRY_MARGIN_MS)
    }

    /**
     * Saca al usuario de la zona bloqueada cuando lo pide desde la pantalla de bloqueo. Con los
     * comentarios abiertos, el primer atrás solo los cierra y el reel sigue delante: se cierran y,
     * un momento después, se hace la salida normal sobre lo que queda (un solo toque basta).
     *
     * La acción se hace un instante DESPUÉS: la pausa aún tiene el foco y un atrás lo recibiría
     * ella misma (su botón atrás vuelve a llamar aquí) en lugar de la app. Se ignora una salida
     * mientras hay otra pendiente.
     */
    private fun leave(rule: Rule, packageName: String) {
        if (leavePending) return
        leavePending = true
        leftAt = SystemClock.elapsedRealtime()
        heldRule = null
        // Se usa lo visto en la última mirada: leer la pantalla aquí retrasaría quitar la pausa.
        val sheetOpen = sheetShown
        sheetShown = false
        handler.postDelayed(
            {
                leavePending = false
                leftAt = SystemClock.elapsedRealtime()
                if (sheetOpen) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    exitWhenSheetClosed(rule, packageName, startedAt = SystemClock.elapsedRealtime())
                } else {
                    exit(rule)
                }
            },
            FOCUS_RELEASE_MS,
        )
        scope.launch { stats.recordLeave(packageName) }
    }

    /**
     * Hace la salida normal cuando la hoja ya se ha cerrado, no a ciegas: un atrás durante su
     * cierre se perdería y el usuario se quedaría en el reel. Mira cada [SHEET_POLL_MS] tras un
     * mínimo de [SHEET_CLOSE_MS] y, como tope, sale pasados [SHEET_CLOSE_MAX_MS].
     */
    private fun exitWhenSheetClosed(rule: Rule, packageName: String, startedAt: Long, first: Boolean = true) {
        val delay = if (first) SHEET_CLOSE_MS else SHEET_POLL_MS
        handler.postDelayed(
            {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                val closed =
                    appRoot()
                        ?.let { !engine.covers(SnapshotBuilder.build(it, engine.texts(packageName)), rule) } == true
                if (closed || elapsed >= SHEET_CLOSE_MAX_MS) {
                    leftAt = SystemClock.elapsedRealtime()
                    exit(rule)
                } else {
                    exitWhenSheetClosed(rule, packageName, startedAt, first = false)
                }
            },
            delay,
        )
    }

    private fun exit(rule: Rule) {
        val root = appRoot()
        // Si no encuentra a dónde ir, al menos vuelve atrás.
        BlockExit.perform(
            rule.action,
            click = { action -> root?.let { clickNode(it, action) } == true },
            back = { performGlobalAction(GLOBAL_ACTION_BACK) },
        )
    }

    /** Pulsa la vista que busca [action] (o su primer padre pulsable); `false` si no la encuentra. */
    private fun clickNode(root: AccessibilityNodeInfo, action: Action.Click): Boolean = clickTarget(root, action)
        ?.let(::clickableSelfOrParent)
        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true

    private fun clickableSelfOrParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        BlockExit.clickableSelfOrParent(node, parent = { it.parent }, isClickable = { it.isClickable })

    /** Vista que pulsar para [action]: por identificador o, sin él, por texto o descripción exactos. */
    private fun clickTarget(root: AccessibilityNodeInfo, action: Action.Click): AccessibilityNodeInfo? {
        val target = action.target
        if (target != null) {
            return root.findAccessibilityNodeInfosByViewId(SnapshotBuilder.resourceName("${root.packageName}", target))
                .firstOrNull { BlockExit.matchesById(action, it.text?.toString()) }
        }
        // La búsqueda por texto también encuentra vistas que solo lo contienen: se exige que sea igual.
        return action.text.asSequence()
            .flatMap { text -> root.findAccessibilityNodeInfosByText(text).asSequence().map { text to it } }
            .firstOrNull { (text, node) ->
                BlockExit.matchesText(text, node.text?.toString(), node.contentDescription?.toString())
            }
            ?.second
    }

    private companion object {
        const val DEBOUNCE_MS = 150L

        /** Con reglas que redirigen, el contenido se mira antes: cada décima cuenta para que la espera aparezca a tiempo. */
        const val FAST_DEBOUNCE_MS = 50L
        const val FAST_MAX_WAIT_MS = 120L
        const val MAX_WAIT_MS = 300L
        const val OVERLAY_POLL_MS = 200L

        /** Con la barra puesta se mira a menudo: debe irse al momento al cambiar de pantalla. */
        const val NAV_POLL_MS = 150L

        /** Entre dos redirecciones a «Siguiendo» (la anterior aún está en marcha). */
        const val REDIRECT_GAP_MS = 800L

        /** Lo máximo que dura un trayecto desde la barra propia, lo que se espera entre pasos y tras pulsar. */
        const val TRIP_MS = 4_000L
        const val TRIP_STEP_MS = 250L
        const val TRIP_POLL_MS = 100L

        /** Cada cuánto se mira si la pantalla de espera ya se ve, antes de tocar nada de Instagram. */
        const val DRAW_POLL_MS = 25L
        const val TRIP_ARRIVE_MIN_MS = 120L
        const val TRIP_ARRIVE_MAX_MS = 3_000L

        /** Miradas esperando a Inicio antes de rendirse (cada [FEED_SWITCH_POLL_MS]). */
        const val HOME_WAITS = 30

        // Instagram 454: pestañas, botón de crear de la cabecera de Inicio y barra de búsqueda de Buscar.
        const val HOME_TAB = "feed_tab"
        const val MESSAGES_TAB = "direct_tab"
        const val SEARCH_TAB = "search_tab"
        const val PROFILE_TAB = "profile_tab"
        const val ADD_ID = "action_bar_left_button"
        const val SEARCH_BAR_ID = "action_bar_search_edit_text"
        const val EXPLORE_GRID_RULE = "explore_grid"
        const val SEARCH_EXIT_RULE = "search_exit"

        /** Cuánto se sigue saliendo de la búsqueda tras pulsar su flecha. */
        const val SEARCH_EXIT_MS = 4_000L

        /** Lo mínimo entre dos pulsaciones propias de la flecha. */
        const val EXIT_AGAIN_MS = 350L
        const val NAV_PREFS = "nav_geometry"
        const val NAV_KEY = "real_nav"
        const val NAV_MIN_BOTTOM = 0.7
        const val NAV_MIN_WIDTH = 0.5
        const val NAV_MIN_HEIGHT_DP = 24
        const val NAV_MAX_HEIGHT_DP = 110
        const val NAV_TOLERANCE_DP = 3
        const val FOLLOWING_RULE = "following_nav"

        /** Lo máximo que dura la pantalla de espera de una redirección. */
        const val WAIT_MAX_MS = 6_000L

        /** Lo que dura la animación con la que Instagram entra en «Siguiendo»: la espera aguanta hasta que acaba. */
        const val FOLLOWING_SETTLE_MS = 450L

        /** Lo que se espera, con la redirección sin avanzar, antes de un atrás de recuperación. */
        const val RECOVER_AFTER_MS = 1_500L

        /** Lo que se deja escribir en Buscar sin volver a Siguiendo, tras abrir la barra de búsqueda. */
        const val SEARCH_GRACE_MS = 2_500L

        /** Con la barra puesta se mira más a menudo: debe irse al momento al cambiar de pantalla. */
        const val LEADING_EVAL_MIN_MS = 80L
        const val FOLLOW_UP_MS = 80L
        const val FOLLOW_UP_LATE_MS = 300L
        const val SYSTEM_UI = "com.android.systemui"
        const val MIUI_SYSTEM_UI_PLUGIN = "miui.systemui.plugin"

        /** Miradas seguidas sin ventana activa tras las que se quita la capa de Inicio (~0,5 s). */
        const val MAX_NULL_ROOTS = 5

        const val VOLUME_DIALOG_ID = "volume_dialog"

        /** Vista del panel de notificaciones de Android y cada cuánto se mira si se ha cerrado. */
        const val SHADE_PANEL_ID = "notification_panel"
        const val SHADE_POLL_MS = 300L

        /** Cada cuánto se mira si ya salió el menú del selector de Inicio al ir a «Siguiendo». */
        const val FEED_SWITCH_POLL_MS = 100L

        // Instagram 454: cabecera clicable de Inicio y menú del selector (capturas del plan 07, T1).
        const val FEED_SELECTOR_ID = "action_bar_title_view"
        const val FEED_MENU_ID = "context_menu_options_list"
        const val FEED_MENU_ITEM_ID = "context_menu_item"
        val FOLLOWING_LABELS = listOf("Siguiendo", "Following")

        /** Mínimo que se espera tras el atrás que cierra la hoja de comentarios, antes de mirar si ya se cerró. */
        const val SHEET_CLOSE_MS = 200L

        /** Cada cuánto se mira si la hoja ya se cerró, y lo máximo que se espera. */
        const val SHEET_POLL_MS = 50L
        const val SHEET_CLOSE_MAX_MS = 600L

        /** Lo que tarda la pausa en soltar el foco al quitarse, antes de hacer la salida. */
        const val FOCUS_RELEASE_MS = 80L
        const val CLICK_SETTLE_MS = 50L
        const val EXPIRY_MARGIN_MS = 100L
        const val FREE_RESEND_MS = 5_000L
        const val UNBIND_SAVE_TIMEOUT_MS = 1_000L

        // Lo que usaba el aviso del resumen del mes de versiones anteriores, para borrarlo.
        const val LEGACY_REPORT_RECEIVER = "io.github.russian03.touchgrass.notification.MonthlyReportReceiver"
        const val LEGACY_REPORT_REQUEST = 1
        const val LEGACY_REPORT_CHANNEL = "monthly_report"
    }
}
