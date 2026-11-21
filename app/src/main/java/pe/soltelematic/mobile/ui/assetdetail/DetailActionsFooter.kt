package pe.soltelematic.mobile.ui.assetdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import pe.soltelematic.mobile.R
import pe.soltelematic.mobile.ui.commands.CommandTarget
import pe.soltelematic.mobile.ui.commands.CommandsSection
import pe.soltelematic.mobile.ui.theme.SoltelematicMinTouchTarget
import pe.soltelematic.mobile.ui.theme.SoltelematicShapes
import pe.soltelematic.mobile.ui.theme.SoltelematicSpacing

/**
 * Compartir abre ShareLinkSheet (elegir duración -> generar -> copiar/compartir el enlace público
 * de ubicación en vivo, ver SharingRepository). El sheet se abre/cierra con estado LOCAL de este
 * Composable (isShareSheetOpen) -- lo que pasa DENTRO del sheet (duración elegida, carga, enlace,
 * error) sí vive en el ViewModel, porque implica una llamada de red (ver
 * AssetDetailUiState.ShareLinkState). Historial ya navega a ui/history/HistoryScreen (Sprint 2B).
 * Comandos: ui/commands/CommandsSection, el mismo componente que usa el atajo del mapa.
 *
 * Este footer vive en el bottomBar del Scaffold de AssetDetailScreen -- Scaffold NO le agrega
 * ningún inset por su cuenta cuando hay topBar/bottomBar (da por hecho que cada uno se encarga del
 * suyo, ver doc de Scaffold), así que, igual que AppBottomBar (NavigationBar de Material3, ya
 * resuelve esto solo) y que los overlays de MapScreen.kt (Bloque de rediseño del mapa, mismo
 * criterio con windowInsetsPadding + WindowInsets.safeDrawing.only), este Composable se encarga de
 * su propio inset inferior en vez de asumir que alguien más lo hace. El background surface va
 * ANTES del windowInsetsPadding a propósito: pinta hasta el borde real de la pantalla (incluida la
 * franja bajo la barra del sistema), mientras el padding empuja el contenido lejos de ella --
 * sin esto la barra del sistema (transparente en edge-to-edge, ver MainActivity) se ve flotando
 * sobre el contenido en vez de sobre un fondo sólido.
 */
@Composable
fun DetailActionsFooter(
    onOpenHistory: () -> Unit,
    assetId: Int,
    commandTarget: CommandTarget,
    onCommandMessage: (String) -> Unit,
    shareLinkState: ShareLinkState,
    onShareDurationSelected: (ShareDurationOption) -> Unit,
    onGenerateShareLink: () -> Unit,
    onShareSheetDismissed: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isShareSheetOpen by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(SoltelematicSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SoltelematicSpacing.md)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(SoltelematicSpacing.sm), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onOpenHistory,
                shape = SoltelematicShapes.small,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = SoltelematicMinTouchTarget)
            ) {
                Text(stringResource(R.string.asset_detail_action_history), style = MaterialTheme.typography.labelLarge)
            }
            OutlinedButton(
                onClick = { isShareSheetOpen = true },
                shape = SoltelematicShapes.small,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = SoltelematicMinTouchTarget)
            ) {
                Text(stringResource(R.string.asset_detail_action_share), style = MaterialTheme.typography.labelLarge)
            }
        }
        CommandsSection(assetId = assetId, target = commandTarget, onMessage = onCommandMessage)
    }

    if (isShareSheetOpen) {
        ShareLinkSheet(
            state = shareLinkState,
            onDurationSelected = onShareDurationSelected,
            onGenerateClick = onGenerateShareLink,
            onDismiss = {
                isShareSheetOpen = false
                onShareSheetDismissed()
            }
        )
    }
}
