package io.github.russian03.touchgrass.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.russian03.touchgrass.R
import io.github.russian03.touchgrass.service.AccessibilityStatus
import io.github.russian03.touchgrass.ui.common.BeigeCard
import io.github.russian03.touchgrass.ui.common.SystemSettings
import io.github.russian03.touchgrass.ui.design.ChunkyPillButton
import io.github.russian03.touchgrass.ui.theme.CardBeigeEdge

/**
 * «Sin deslizar»: servicio opcional, aparte del bloqueo. Antes de llevar a Accesibilidad para activarlo
 * explica qué hace y qué ve, y pide aceptarlo.
 */
@Composable
internal fun SwipeGuardCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(AccessibilityStatus.isSwipeGuardEnabled(context)) }
    var asking by rememberSaveable { mutableStateOf(false) }
    // Se vuelve de Accesibilidad: puede haber cambiado.
    LifecycleResumeEffect(Unit) {
        enabled = AccessibilityStatus.isSwipeGuardEnabled(context)
        onPauseOrDispose {}
    }
    BeigeCard(modifier) {
        Text(
            text = stringResource(if (enabled) R.string.swipe_card_on else R.string.swipe_card_off),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = stringResource(R.string.swipe_card_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
        ChunkyPillButton(
            text = stringResource(if (enabled) R.string.home_service_settings else R.string.home_service_enable),
            onClick = { if (enabled) SystemSettings.openAccessibility(context) else asking = true },
            containerColor = MaterialTheme.colorScheme.background,
            edgeColor = CardBeigeEdge,
            modifier = Modifier.padding(top = 20.dp),
        )
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.swipe_consent_title)) },
            text = { Text(stringResource(R.string.swipe_consent_body)) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    SystemSettings.openAccessibility(context)
                }) { Text(stringResource(R.string.onboarding_disclosure_accept)) }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }) {
                    Text(stringResource(R.string.onboarding_disclosure_decline))
                }
            },
        )
    }
}
