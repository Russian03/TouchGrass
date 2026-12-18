package io.github.russian03.touchgrass.overlay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.russian03.touchgrass.R
import io.github.russian03.touchgrass.ui.theme.SproutGreen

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
 * La barra de navegación propia de «Siguiendo»: una pastilla como la de Instagram con cinco botones (crear,
 * mensajes, buscar, perfil y TouchGrass). Clara u oscura según el tema del móvil. Los iconos se dibujan aquí: no
 * hay imágenes sueltas ni animaciones.
 */
@Composable
internal fun NavBarContent(dark: Boolean, actions: NavBarActions, iconsOnly: Boolean = false) {
    val background = if (dark) Color(0xFF262626) else Color.White
    val ink = if (dark) Color.White else Color(0xFF121212)
    val edge = if (dark) Color(0xFF3A3A3A) else Color(0xFFDBDBDB)
    val shape = RoundedCornerShape(50)
    // Sobre la pantalla de espera solo se ven los iconos: sin pastilla, sin borde y sin nada que se pueda tocar.
    val frame = if (iconsOnly) Modifier else Modifier.background(background, shape).border(1.dp, edge, shape)
    Row(
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxSize()
            .then(frame)
            .padding(horizontal = 8.dp),
    ) {
        NavButton(stringResource(R.string.nav_add), iconsOnly, actions.onAdd) { plusIcon(ink) }
        NavButton(stringResource(R.string.nav_home), iconsOnly, actions.onHome) { homeIcon(ink) }
        NavButton(stringResource(R.string.nav_messages), iconsOnly, actions.onMessages) { planeIcon(ink) }
        NavButton(stringResource(R.string.nav_search), iconsOnly, actions.onSearch) { searchIcon(ink) }
        NavButton(stringResource(R.string.nav_profile), iconsOnly, actions.onProfile) { personIcon(ink) }
        Box(
            contentAlignment = Alignment.Center,
            modifier = buttonModifier(stringResource(R.string.nav_touchgrass), iconsOnly, actions.onTouchGrass),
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

@Composable
private fun buttonModifier(description: String, inert: Boolean, onClick: () -> Unit): Modifier {
    val base = Modifier.size(46.dp)
    if (inert) return base
    return base
        .semantics { contentDescription = description }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
}

@Composable
private fun NavButton(description: String, inert: Boolean, onClick: () -> Unit, icon: DrawScope.() -> Unit) {
    Box(contentAlignment = Alignment.Center, modifier = buttonModifier(description, inert, onClick)) {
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
    NavBarContent(dark = false, actions = NavBarActions({}, {}, {}, {}, {}, {}))
}
