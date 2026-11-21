package pe.soltelematic.mobile.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pe.soltelematic.mobile.R
import pe.soltelematic.mobile.ui.theme.SoltelematicElevation
import pe.soltelematic.mobile.ui.theme.SoltelematicIconSpec
import pe.soltelematic.mobile.ui.theme.SoltelematicShapes
import pe.soltelematic.mobile.ui.theme.SoltelematicSpacing

/**
 * Barra de atajos bajo los chips de estado del mapa: botones de ancho igual, icono sobre etiqueta.
 * Son atajos -- las herramientas siguen en su sitio.
 *
 * Cuatro botones (Actualizar, Sensores, Historial, Comandos), cada uno con weight(1f). Etiquetas de una
 * línea con elipsis: a 360 dp caben ~82 dp cada uno.
 */
@Composable
fun ShortcutBar(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onSensors: () -> Unit,
    onHistory: () -> Unit,
    onCommands: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = SoltelematicShapes.small,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = SoltelematicElevation.e2,
        modifier = modifier
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            ShortcutButton(
                icon = Icons.Filled.Refresh,
                label = stringResource(R.string.map_shortcut_refresh),
                onClick = onRefresh,
                enabled = !isRefreshing,
                isLoading = isRefreshing
            )
            ShortcutButton(Icons.Filled.Sensors, stringResource(R.string.map_shortcut_sensors), onSensors)
            ShortcutButton(Icons.Filled.History, stringResource(R.string.map_shortcut_history), onHistory)
            ShortcutButton(Icons.Outlined.Terminal, stringResource(R.string.map_shortcut_commands), onCommands)
        }
    }
}

@Composable
private fun RowScope.ShortcutButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    isLoading: Boolean = false
) {
    val tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .weight(1f)
            .heightIn(min = ShortcutButtonMinHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = SoltelematicSpacing.xs, vertical = SoltelematicSpacing.xs)
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(SoltelematicIconSpec.small),
                strokeWidth = SoltelematicIconSpec.strokeWidth
            )
        } else {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(SoltelematicIconSpec.small))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

private val ShortcutButtonMinHeight = 56.dp
