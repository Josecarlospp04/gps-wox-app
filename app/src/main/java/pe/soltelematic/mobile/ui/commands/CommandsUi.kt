package pe.soltelematic.mobile.ui.commands

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import pe.soltelematic.mobile.R
import pe.soltelematic.mobile.domain.model.DeviceCommand
import pe.soltelematic.mobile.ui.theme.LocalSoltelematicColors
import pe.soltelematic.mobile.ui.theme.SoltelematicBottomSheetShape
import pe.soltelematic.mobile.ui.theme.SoltelematicIconSpec
import pe.soltelematic.mobile.ui.theme.SoltelematicMinTouchTarget
import pe.soltelematic.mobile.ui.theme.SoltelematicSpacing
import java.time.Instant

// Componente de comandos COMPARTIDO: la ficha (CommandsSection, colapsable) y el atajo del mapa
// (CommandsSheet, hoja) dibujan la misma lista y la misma confirmación; la lógica está en
// CommandsViewModel y CommandPolicy.

/**
 * Registra el resultado de cada envío. El éxito dice que la PLATAFORMA aceptó el comando: la app no sabe
 * si el equipo ya lo ejecutó (eso depende de que reciba el comando).
 */
@Composable
private fun CollectCommandResults(viewModel: CommandsViewModel, onMessage: (String) -> Unit) {
    val accepted = stringResource(R.string.commands_sent_accepted)
    val networkError = stringResource(R.string.asset_detail_command_network_error)
    val currentOnMessage by rememberUpdatedState(onMessage)
    LaunchedEffect(viewModel) {
        viewModel.result.collect { result ->
            val message = when (result) {
                CommandSendResult.Accepted -> accepted
                // Ya trae el nombre de la unidad (ver SendCommandController en el servidor).
                is CommandSendResult.Rejected -> result.errors.joinToString("\n")
                CommandSendResult.NetworkError -> networkError
            }
            if (message.isNotBlank()) currentOnMessage(message)
        }
    }
}

/** Cierra la confirmación cuando termina el envío que arrancó con ella (no apenas se abre). */
@Composable
private fun DismissWhenSendFinished(type: String, sendingType: String?, onDismiss: () -> Unit) {
    var hasSent by remember(type) { mutableStateOf(false) }
    val isSending = sendingType == type
    LaunchedEffect(isSending) {
        if (isSending) hasSent = true
        if (hasSent && !isSending) onDismiss()
    }
}

/**
 * Sección de la ficha: encabezado colapsable (siempre arranca colapsado) con la lista debajo. Sin
 * plantillas muestra el mensaje de vacío en vez de ocultarse, igual que la hoja del atajo.
 */
@Composable
fun CommandsSection(
    assetId: Int,
    target: CommandTarget,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CommandsViewModel = koinViewModel(key = "commands-$assetId", parameters = { parametersOf(assetId) })
) {
    val state by viewModel.uiState.collectAsState()
    CollectCommandResults(viewModel, onMessage)
    var expanded by remember { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "commandsChevron")
    var pending by remember { mutableStateOf<DeviceCommand?>(null) }

    Column(modifier = modifier) {
        val canExpand = state.commands.isNotEmpty()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SoltelematicMinTouchTarget)
                .clickable(enabled = canExpand) { expanded = !expanded }
        ) {
            Text(
                text = stringResource(R.string.asset_detail_action_commands).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (canExpand) {
                Text(
                    text = stringResource(R.string.asset_detail_commands_count, state.commands.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalSoltelematicColors.current.inkFaint,
                    modifier = Modifier.padding(start = SoltelematicSpacing.xs)
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            if (canExpand) {
                Icon(
                    Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = LocalSoltelematicColors.current.inkFaint,
                    modifier = Modifier
                        .size(SoltelematicIconSpec.small)
                        .rotate(chevronRotation)
                )
            }
        }
        if (!canExpand) {
            CommandsStatusMessage(state, onRetry = viewModel::onRetry)
        }
        AnimatedVisibility(visible = expanded && canExpand) {
            CommandsList(state = state, target = target, onCommandClick = { pending = it })
        }
    }

    pending?.let { command ->
        CommandConfirmDialog(
            command = command,
            target = target,
            sendingType = state.sendingType,
            onConfirm = { viewModel.onSend(command, target) },
            onDismiss = { pending = null }
        )
    }
}

/**
 * Hoja del atajo "Comandos" del mapa. Se cierra sola al terminar un envío (con éxito o error) para que el
 * mensaje se vea en el mapa; mientras hay un envío en vuelo no se puede cerrar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandsSheet(
    assetId: Int,
    target: CommandTarget,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
    viewModel: CommandsViewModel = koinViewModel(key = "commands-$assetId", parameters = { parametersOf(assetId) })
) {
    val state by viewModel.uiState.collectAsState()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    CollectCommandResults(viewModel) { message ->
        onMessage(message)
        currentOnDismiss()
    }
    var pending by remember { mutableStateOf<DeviceCommand?>(null) }

    ModalBottomSheet(
        onDismissRequest = { if (state.sendingType == null) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = SoltelematicBottomSheetShape,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = SoltelematicSpacing.lg)
                .padding(bottom = SoltelematicSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm)
        ) {
            Text(
                text = stringResource(R.string.commands_sheet_title),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = target.name,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (state.commands.isEmpty()) {
                CommandsStatusMessage(state, onRetry = viewModel::onRetry)
            } else {
                CommandsList(state = state, target = target, onCommandClick = { pending = it })
            }
        }
    }

    pending?.let { command ->
        CommandConfirmDialog(
            command = command,
            target = target,
            sendingType = state.sendingType,
            onConfirm = { viewModel.onSend(command, target) },
            onDismiss = { pending = null }
        )
    }
}

/** Cargando / error con reintento / sin plantillas. */
@Composable
private fun CommandsStatusMessage(state: CommandsUiState, onRetry: () -> Unit) {
    when {
        state.isLoading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm),
            modifier = Modifier.heightIn(min = SoltelematicMinTouchTarget)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(SoltelematicIconSpec.small),
                strokeWidth = SoltelematicIconSpec.strokeWidth
            )
            Text(
                text = stringResource(R.string.asset_detail_commands_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalSoltelematicColors.current.inkFaint
            )
        }
        state.loadFailed -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.commands_load_error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRetry) { Text(stringResource(R.string.services_retry)) }
        }
        else -> Text(
            text = stringResource(R.string.commands_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = SoltelematicSpacing.sm)
        )
    }
}

@Composable
private fun CommandsList(state: CommandsUiState, target: CommandTarget, onCommandClick: (DeviceCommand) -> Unit) {
    Column {
        state.commands.forEachIndexed { index, command ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            CommandRow(
                command = command,
                blocked = isCommandBlocked(classifyCommand(command), target),
                isSending = state.sendingType == command.type,
                // Un solo envío a la vez.
                enabled = state.sendingType == null,
                onClick = { onCommandClick(command) }
            )
        }
    }
}

@Composable
private fun CommandRow(command: DeviceCommand, blocked: Boolean, isSending: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SoltelematicMinTouchTarget)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = command.title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled && !blocked) MaterialTheme.colorScheme.onSurface else LocalSoltelematicColors.current.inkFaint
            )
            if (blocked) {
                Text(
                    text = stringResource(R.string.commands_blocked_short),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        if (isSending) {
            CircularProgressIndicator(
                modifier = Modifier.size(SoltelematicIconSpec.small),
                strokeWidth = SoltelematicIconSpec.strokeWidth
            )
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = null,
                tint = LocalSoltelematicColors.current.inkFaint,
                modifier = Modifier.size(SoltelematicIconSpec.small)
            )
        }
    }
}

/**
 * Confirmación SIEMPRE, con el nombre de la unidad en grande. Bloqueo: dice la consecuencia y, con la
 * unidad en movimiento, deja "Enviar" desactivado con la explicación. Si el último reporte es viejo, avisa
 * que la velocidad mostrada puede no ser la actual.
 */
@Composable
private fun CommandConfirmDialog(
    command: DeviceCommand,
    target: CommandTarget,
    sendingType: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val isSending = sendingType == command.type
    DismissWhenSendFinished(type = command.type, sendingType = sendingType, onDismiss = onDismiss)
    val kind = remember(command) { classifyCommand(command) }
    val blocked = isCommandBlocked(kind, target)
    // Se calcula al abrir el diálogo: no cambia mientras está a la vista.
    val staleMinutes = remember(command) { staleReportMinutes(target.lastReportAt, Instant.now()) }
    val isLock = kind == CommandKind.LOCK
    val accent = if (isLock) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary

    AlertDialog(
        onDismissRequest = { if (!isSending) onDismiss() },
        icon = if (isLock) {
            { Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error) }
        } else {
            null
        },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.xs)) {
                Text(
                    text = target.name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = command.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm)) {
                if (isLock) {
                    Text(
                        text = stringResource(R.string.commands_lock_consequence),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (blocked) {
                    Text(
                        text = stringResource(R.string.commands_blocked_explanation),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (staleMinutes != null) {
                    Text(
                        text = stringResource(R.string.commands_stale_report, formatElapsed(staleMinutes)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (!blocked) {
                    Text(
                        text = stringResource(R.string.commands_confirm_question),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !isSending && !blocked,
                colors = ButtonDefaults.textButtonColors(contentColor = accent)
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(SoltelematicIconSpec.small),
                        strokeWidth = SoltelematicIconSpec.strokeWidth,
                        color = accent
                    )
                } else {
                    Text(stringResource(R.string.asset_detail_command_send))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSending) { Text(stringResource(R.string.asset_detail_command_cancel)) }
        }
    )
}

/** "37 min" hasta 2 h; después "3 h 05 min" / "2 d": la cifra exacta importa poco, que se entienda cuánto es. */
internal fun formatElapsed(minutes: Long): String = when {
    minutes < 120 -> "$minutes min"
    minutes < 48 * 60 -> "${minutes / 60} h %02d min".format(minutes % 60)
    else -> "${minutes / (24 * 60)} d"
}
