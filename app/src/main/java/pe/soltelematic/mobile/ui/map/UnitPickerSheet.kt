package pe.soltelematic.mobile.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pe.soltelematic.mobile.R
import pe.soltelematic.mobile.domain.model.Asset
import pe.soltelematic.mobile.ui.theme.SoltelematicBottomSheetShape
import pe.soltelematic.mobile.ui.theme.SoltelematicMinTouchTarget
import pe.soltelematic.mobile.ui.theme.SoltelematicShapes
import pe.soltelematic.mobile.ui.theme.SoltelematicSpacing

/**
 * Selector de unidad: toda la flota en orden alfabético, con búsqueda por nombre (ver pickerUnits). Lo
 * usan el desplegable del buscador y los atajos Sensores / Historial cuando no hay unidad
 * seleccionada. [purpose] solo decide el título; qué se hace al elegir lo decide quien lo abre.
 */
@Composable
fun UnitPickerSheet(
    assets: List<Asset>,
    purpose: UnitPickerPurpose,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit
) = UnitPickerSheet(assets = assets, title = stringResource(purpose.titleRes()), onPick = onPick, onDismiss = onDismiss)

/** El mismo selector con un título propio (lo usa Informes -> Servicios). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnitPickerSheet(
    assets: List<Asset>,
    title: String,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val units = remember(assets, query) { assets.pickerUnits(query) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = SoltelematicBottomSheetShape,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = UnitPickerMaxHeight)
                .imePadding()
                .padding(horizontal = SoltelematicSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.unit_picker_search_hint)) },
                singleLine = true,
                shape = SoltelematicShapes.small,
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.map_search_clear))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            if (units.isEmpty()) {
                Text(
                    text = stringResource(R.string.unit_picker_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = SoltelematicSpacing.lg)
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    items(units, key = { it.id }) { asset ->
                        Column(
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = SoltelematicMinTouchTarget)
                                .clickable { onPick(asset.id) }
                                .padding(vertical = SoltelematicSpacing.sm)
                        ) {
                            Text(
                                text = asset.name ?: stringResource(R.string.asset_unnamed),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            asset.status.title?.let { status ->
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

private fun UnitPickerPurpose.titleRes(): Int = when (this) {
    UnitPickerPurpose.SEARCH -> R.string.unit_picker_title_search
    UnitPickerPurpose.SENSORS -> R.string.unit_picker_title_sensors
    UnitPickerPurpose.HISTORY -> R.string.unit_picker_title_history
    UnitPickerPurpose.COMMANDS -> R.string.unit_picker_title_commands
}

// Tope de alto del selector: con pocas unidades se ajusta al contenido; con muchas, la lista hace scroll.
private val UnitPickerMaxHeight = 560.dp
