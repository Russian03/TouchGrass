package io.github.russian03.touchgrass.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.russian03.touchgrass.R
import io.github.russian03.touchgrass.ui.theme.SproutGreen
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Lo que hace cada botón de la barra de navegación de «Siguiendo». */
internal class NavBarActions(
    val onAdd: () -> Unit,
    val onMessages: () -> Unit,
    val onHome: () -> Unit,
    val onSearch: () -> Unit,
    val onProfile: () -> Unit,
    val onTouchGrass: () -> Unit,
)

/**
 * La barra de navegación propia: una barra normal, como la clásica de Instagram, de lado a lado, con seis botones
 * (crear, inicio, mensajes, buscar, perfil y TouchGrass) y una línea fina arriba. Clara u oscura según el tema del
 * móvil. Los iconos se dibujan aquí: no hay imágenes sueltas.
 *
 * El botón de la pantalla en la que se está ([selected]) lleva detrás un círculo de un tono distinto y ya no se puede
 * pulsar. Cuando cambia, el círculo se desliza hasta el nuevo botón estirándose como una goma (ver
 * [SelectionIndicator]). Con [inert] ningún botón se puede pulsar (mientras dura la pantalla de espera).
 */
@Composable
internal fun NavBarContent(dark: Boolean, actions: NavBarActions, selected: NavTab? = null, inert: Boolean = false) {
    val background = if (dark) Color.Black else Color.White
    val ink = if (dark) Color.White else Color(0xFF121212)
    val edge = if (dark) Color(0xFF262626) else Color(0xFFDBDBDB)
    val chip = if (dark) Color(0xFF2E2E2E) else Color(0xFFE6E6E6)
    // Dónde está el centro de cada botón (en la ventana), para saber adónde llevar el círculo.
    val centers = remember { mutableStateListOf(*FloatArray(NavTab.entries.size).toTypedArray()) }
    fun off(tab: NavTab) = inert || tab == selected
    Box(Modifier.fillMaxSize().background(background)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(edge))
        Box(Modifier.fillMaxSize()) {
            SelectionIndicator(centers, selected, chip)
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            ) {
                NavButton(NavTab.Add, stringResource(R.string.nav_add), off(NavTab.Add), actions.onAdd, centers) {
                    plusIcon(ink)
                }
                NavButton(NavTab.Home, stringResource(R.string.nav_home), off(NavTab.Home), actions.onHome, centers) {
                    homeIcon(ink)
                }
                NavButton(
                    NavTab.Messages,
                    stringResource(R.string.nav_messages),
                    off(NavTab.Messages),
                    actions.onMessages,
                    centers,
                ) { planeIcon(ink) }
                NavButton(
                    NavTab.Search,
                    stringResource(R.string.nav_search),
                    off(NavTab.Search),
                    actions.onSearch,
                    centers,
                ) { searchIcon(ink) }
                NavButton(
                    NavTab.Profile,
                    stringResource(R.string.nav_profile),
                    off(NavTab.Profile),
                    actions.onProfile,
                    centers,
                ) { personIcon(ink) }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = buttonModifier(
                        NavTab.TouchGrass,
                        stringResource(R.string.nav_touchgrass),
                        off(NavTab.TouchGrass),
                        actions.onTouchGrass,
                        centers,
                    ),
                ) {
                    Image(
                        painter = painterResource(R.drawable.sprout_body),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(SproutGreen),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        }
    }
}

/**
 * El círculo que marca el botón de [selected]. Al cambiar de botón se estira como una goma: el borde que va por
 * delante se adelanta con un muelle rápido y rebota un poco, y el de atrás lo sigue más despacio, así que la figura
 * se alarga mientras viaja y se vuelve a redondear al llegar. La primera vez se coloca sin viaje. Si no hay botón
 * marcado o aún no se ha medido la barra, no se dibuja.
 */
@Composable
private fun SelectionIndicator(centers: List<Float>, selected: NavTab?, color: Color) {
    val radius = with(LocalDensity.current) { (INDICATOR_DP / 2).dp.toPx() }
    val left = remember { Animatable(0f) }
    val right = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    val measured = centers.all { it > 0f }
    LaunchedEffect(selected, measured) {
        if (selected == null || !measured) return@LaunchedEffect
        val target = centers[selected.ordinal]
        val toLeft = target - radius
        val toRight = target + radius
        if (!placed) {
            left.snapTo(toLeft)
            right.snapTo(toRight)
            placed = true
            return@LaunchedEffect
        }
        val movingRight = toLeft > left.value
        coroutineScope {
            launch { left.animateTo(toLeft, if (movingRight) TRAILING_EDGE else LEADING_EDGE) }
            launch { right.animateTo(toRight, if (movingRight) LEADING_EDGE else TRAILING_EDGE) }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        if (!placed || selected == null) return@Canvas
        val width = (right.value - left.value).coerceAtLeast(radius * 2)
        drawRoundRect(
            color,
            topLeft = Offset(left.value, size.height / 2 - radius),
            size = Size(width, radius * 2),
            cornerRadius = CornerRadius(radius),
        )
    }
}

private const val INDICATOR_DP = 40

/** El borde que va por delante: rápido y con un pequeño rebote. */
private val LEADING_EDGE = spring<Float>(dampingRatio = 0.6f, stiffness = 420f)

/** El borde que va por detrás: más lento y sin rebote, para que la figura se estire. */
private val TRAILING_EDGE = spring<Float>(dampingRatio = 0.9f, stiffness = 150f)

@Composable
private fun buttonModifier(
    tab: NavTab,
    description: String,
    inert: Boolean,
    onClick: () -> Unit,
    centers: MutableList<Float>,
): Modifier {
    val base = Modifier
        .size(46.dp)
        .onGloballyPositioned { centers[tab.ordinal] = it.positionInRoot().x + it.size.width / 2f }
    if (inert) return base
    return base
        .semantics { contentDescription = description }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
}

@Composable
private fun NavButton(
    tab: NavTab,
    description: String,
    inert: Boolean,
    onClick: () -> Unit,
    centers: MutableList<Float>,
    icon: DrawScope.() -> Unit,
) {
    Box(contentAlignment = Alignment.Center, modifier = buttonModifier(tab, description, inert, onClick, centers)) {
        Canvas(Modifier.size(24.dp)) { icon() }
    }
}

private fun DrawScope.line() =
    Stroke(width = size.minDimension * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.plusIcon(color: Color) {
    val s = size.minDimension
    drawRoundRect(
        color,
        topLeft = Offset(s * 0.08f, s * 0.08f),
        size = Size(s * 0.84f, s * 0.84f),
        cornerRadius = CornerRadius(s * 0.22f),
        style = line(),
    )
    drawLine(color, Offset(s * 0.5f, s * 0.3f), Offset(s * 0.5f, s * 0.7f), s * 0.085f, StrokeCap.Round)
    drawLine(color, Offset(s * 0.3f, s * 0.5f), Offset(s * 0.7f, s * 0.5f), s * 0.085f, StrokeCap.Round)
}

private fun DrawScope.planeIcon(color: Color) {
    val s = size.minDimension
    val path = Path().apply {
        moveTo(s * 0.06f, s * 0.44f)
        lineTo(s * 0.94f, s * 0.08f)
        lineTo(s * 0.58f, s * 0.94f)
        lineTo(s * 0.45f, s * 0.57f)
        close()
    }
    drawPath(path, color, style = line())
    drawLine(color, Offset(s * 0.45f, s * 0.57f), Offset(s * 0.94f, s * 0.08f), s * 0.085f, StrokeCap.Round)
}

private fun DrawScope.homeIcon(color: Color) {
    val s = size.minDimension
    val path = Path().apply {
        moveTo(s * 0.08f, s * 0.48f)
        lineTo(s * 0.5f, s * 0.1f)
        lineTo(s * 0.92f, s * 0.48f)
        moveTo(s * 0.18f, s * 0.42f)
        lineTo(s * 0.18f, s * 0.9f)
        lineTo(s * 0.82f, s * 0.9f)
        lineTo(s * 0.82f, s * 0.42f)
    }
    drawPath(path, color, style = line())
    drawLine(color, Offset(s * 0.42f, s * 0.9f), Offset(s * 0.42f, s * 0.62f), s * 0.085f, StrokeCap.Round)
    drawLine(color, Offset(s * 0.58f, s * 0.9f), Offset(s * 0.58f, s * 0.62f), s * 0.085f, StrokeCap.Round)
    drawLine(color, Offset(s * 0.42f, s * 0.62f), Offset(s * 0.58f, s * 0.62f), s * 0.085f, StrokeCap.Round)
}

private fun DrawScope.searchIcon(color: Color) {
    val s = size.minDimension
    drawCircle(color, radius = s * 0.34f, center = Offset(s * 0.43f, s * 0.43f), style = line())
    drawLine(color, Offset(s * 0.68f, s * 0.68f), Offset(s * 0.92f, s * 0.92f), s * 0.085f, StrokeCap.Round)
}

private fun DrawScope.personIcon(color: Color) {
    val s = size.minDimension
    drawCircle(color, radius = s * 0.2f, center = Offset(s * 0.5f, s * 0.3f), style = line())
    drawArc(
        color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(s * 0.14f, s * 0.58f),
        size = Size(s * 0.72f, s * 0.7f),
        style = line(),
    )
}

@Preview(widthDp = 360, heightDp = 64)
@Composable
private fun NavBarContentPreview() {
    NavBarContent(dark = false, actions = NavBarActions({}, {}, {}, {}, {}, {}), selected = NavTab.Home)
}
