package pe.soltelematic.mobile.ui.services

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import pe.soltelematic.mobile.R
import pe.soltelematic.mobile.domain.model.DeviceService
import pe.soltelematic.mobile.ui.theme.LocalSoltelematicColors
import pe.soltelematic.mobile.ui.theme.SoltelematicElevation
import pe.soltelematic.mobile.ui.theme.SoltelematicIconSpec
import pe.soltelematic.mobile.ui.theme.SoltelematicShapes
import pe.soltelematic.mobile.ui.theme.SoltelematicSpacing

/**
 * Lista de servicios de una unidad (Informes -> Servicios; antes la pestaña Servicios de la ficha). Encabezado con
 * "Nuevo servicio" siempre visible (crear no depende de que ya existan otros) y debajo, según el estado: cargando,
 * error con reintento, vacía o la lista, con editar y eliminar en cada tarjeta.
 */
@Composable
fun ServicesTab(
    state: ServicesUiState,
    onAddClick: () -> Unit,
    onEditClick: (DeviceService) -> Unit,
    onDeleteClick: (DeviceService) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            horizontalArrangement = Arrangement.End,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SoltelematicSpacing.lg, vertical = SoltelematicSpacing.sm)
        ) {
            TextButton(onClick = onAddClick) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(SoltelematicIconSpec.small))
                Text(
                    text = stringResource(R.string.asset_detail_service_add),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = SoltelematicSpacing.xs)
                )
            }
        }
        when {
            state.isLoading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.loadFailed -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                ServicesErrorState(onRetry = onRetry)
            }
            state.services.isEmpty() -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                ServicesEmptyState()
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = SoltelematicSpacing.lg, vertical = SoltelematicSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.md)
            ) {
                items(state.services, key = { it.id }) { service ->
                    ServiceCard(service = service, onEdit = { onEditClick(service) }, onDelete = { onDeleteClick(service) })
                }
            }
        }
    }
}

@Composable
private fun ServiceCard(service: DeviceService, onEdit: () -> Unit, onDelete: () -> Unit) {
    val colors = LocalSoltelematicColors.current
    val expiresColor = if (service.expired) colors.statusAlert else MaterialTheme.colorScheme.onSurfaceVariant

    Card(
        shape = SoltelematicShapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = SoltelematicElevation.e1),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier.padding(start = SoltelematicSpacing.lg, top = SoltelematicSpacing.sm, bottom = SoltelematicSpacing.sm)
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(top = SoltelematicSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.xs)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SoltelematicSpacing.xs)) {
                    Text(
                        text = service.name ?: stringResource(R.string.asset_detail_service_unnamed),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (service.expired) {
                        Icon(
                            Icons.Filled.WarningAmber,
                            contentDescription = stringResource(R.string.asset_detail_service_expired),
                            tint = colors.statusAlert,
                            modifier = Modifier.size(SoltelematicIconSpec.small)
                        )
                    }
                }
                service.expiresText?.let { expiresText ->
                    Text(text = expiresText, style = MaterialTheme.typography.labelLarge, color = expiresColor)
                }
                service.description?.let { description ->
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onEdit) {
                Icon(
                    Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.services_edit),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = stringResource(R.string.services_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Error al cargar la lista: mensaje con "Reintentar" (no se confunde con "sin servicios"). */
@Composable
private fun ServicesErrorState(onRetry: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm),
        modifier = Modifier.padding(SoltelematicSpacing.xl)
    ) {
        Text(
            text = stringResource(R.string.services_load_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.asset_detail_service_retry), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Misma anatomía estándar (ícono + título + mensaje) que UnitsEmptyState/GeofenceDeleteEmptyState. */
@Composable
private fun ServicesEmptyState() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm),
        modifier = Modifier.padding(SoltelematicSpacing.xl)
    ) {
        Icon(
            Icons.Filled.Build,
            contentDescription = null,
            tint = LocalSoltelematicColors.current.inkFaint,
            modifier = Modifier.size(SoltelematicIconSpec.large)
        )
        Text(
            text = stringResource(R.string.asset_detail_services_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.asset_detail_services_empty_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
