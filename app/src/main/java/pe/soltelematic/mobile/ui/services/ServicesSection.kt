package pe.soltelematic.mobile.ui.services

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import pe.soltelematic.mobile.R
import pe.soltelematic.mobile.domain.model.Asset
import pe.soltelematic.mobile.domain.model.DeviceService
import pe.soltelematic.mobile.ui.map.UnitPickerSheet
import pe.soltelematic.mobile.ui.theme.LocalSoltelematicColors
import pe.soltelematic.mobile.ui.theme.SoltelematicIconSpec
import pe.soltelematic.mobile.ui.theme.SoltelematicMinTouchTarget
import pe.soltelematic.mobile.ui.theme.SoltelematicShapes
import pe.soltelematic.mobile.ui.theme.SoltelematicSpacing

/**
 * Pestaña "Servicios" de Informes: selector de unidad (con búsqueda, el mismo selector del mapa) y, debajo, los
 * servicios de la unidad elegida. Sin unidad elegida se pide una. La unidad se recuerda mientras la app está abierta
 * (ver ServicesSelection) y se valida contra la flota: si ya no existe, vuelve a pedirse.
 */
@Composable
fun ServicesSection(
    fleet: List<Asset>,
    modifier: Modifier = Modifier,
    selection: ServicesSelection = koinInject()
) {
    val selectedId by selection.selectedAssetId.collectAsState()
    val asset = remember(selectedId, fleet) {
        selection.resolve(fleet.map { it.id })?.let { id -> fleet.firstOrNull { it.id == id } }
    }
    var pickerOpen by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        UnitSelector(
            unitName = asset?.name,
            onClick = { pickerOpen = true },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SoltelematicSpacing.lg, vertical = SoltelematicSpacing.sm)
        )
        if (asset == null) {
            NoUnitState(modifier = Modifier.weight(1f).fillMaxWidth())
        } else {
            ServicesForUnit(assetId = asset.id, modifier = Modifier.weight(1f))
        }
    }

    if (pickerOpen) {
        UnitPickerSheet(
            assets = fleet,
            title = stringResource(R.string.services_picker_title),
            onPick = { id ->
                selection.select(id)
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false }
        )
    }
}

@Composable
private fun UnitSelector(unitName: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = SoltelematicShapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
            .heightIn(min = SoltelematicMinTouchTarget)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm),
            modifier = Modifier.padding(horizontal = SoltelematicSpacing.md)
        ) {
            Icon(
                Icons.Filled.DirectionsCar,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(SoltelematicIconSpec.small)
            )
            Text(
                text = unitName ?: stringResource(R.string.services_choose_unit),
                style = MaterialTheme.typography.bodyLarge,
                color = if (unitName != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = stringResource(R.string.services_change_unit),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NoUnitState(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm),
            modifier = Modifier.padding(SoltelematicSpacing.xl)
        ) {
            Text(
                text = stringResource(R.string.services_no_unit_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.services_no_unit_message),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalSoltelematicColors.current.inkFaint,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Lista y formularios de UNA unidad. Un ServicesViewModel por unidad (la clave lleva el id): al cambiar de unidad
 * se crea el de la nueva y carga su lista.
 */
@Composable
private fun ServicesForUnit(assetId: Int, modifier: Modifier = Modifier) {
    val viewModel: ServicesViewModel = koinViewModel(key = "services-$assetId", parameters = { parametersOf(assetId) })
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val deleteFailedMessage = stringResource(R.string.services_delete_error)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ServicesEvent.DeleteFailed -> Toast.makeText(context, deleteFailedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    ServicesTab(
        state = state,
        onAddClick = viewModel::onCreateClicked,
        onEditClick = viewModel::onEditClicked,
        onDeleteClick = viewModel::onDeleteRequested,
        onRetry = viewModel::onRetry,
        modifier = modifier
    )

    state.serviceForm?.let { form ->
        ServiceFormSheet(
            state = form,
            onNameChanged = viewModel::onNameChanged,
            onExpirationBySelected = viewModel::onExpirationBySelected,
            onIntervalChanged = viewModel::onIntervalChanged,
            onLastServiceInputChanged = viewModel::onLastServiceInputChanged,
            onLastServiceDateChanged = viewModel::onLastServiceDateChanged,
            onTriggerEventLeftChanged = viewModel::onTriggerEventLeftChanged,
            onDescriptionChanged = viewModel::onDescriptionChanged,
            onRetryMetadata = viewModel::onFormMetadataRetry,
            onSubmit = viewModel::onSubmitForm,
            onDismiss = viewModel::onFormDismissed
        )
    }

    state.pendingDelete?.let { service ->
        DeleteServiceDialog(
            service = service,
            isDeleting = state.isDeleting,
            onConfirm = viewModel::onDeleteConfirmed,
            onDismiss = viewModel::onDeleteCancelled
        )
    }
}

/** Confirmación de baja con el nombre del servicio: nada se borra sin pasar por aquí. */
@Composable
private fun DeleteServiceDialog(service: DeviceService, isDeleting: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!isDeleting) onDismiss() },
        title = { Text(stringResource(R.string.services_delete_title)) },
        text = {
            Text(
                stringResource(
                    R.string.services_delete_message,
                    service.name ?: stringResource(R.string.asset_detail_service_unnamed)
                )
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !isDeleting) {
                if (isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(SoltelematicIconSpec.small),
                        strokeWidth = SoltelematicIconSpec.strokeWidth,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text(stringResource(R.string.services_delete_confirm), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDeleting) { Text(stringResource(R.string.services_delete_cancel)) }
        }
    )
}
