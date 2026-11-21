package pe.soltelematic.mobile.ui.assetdetail

import pe.soltelematic.mobile.core.result.ApiError
import pe.soltelematic.mobile.domain.model.AssetDetail
import pe.soltelematic.mobile.domain.model.ShareLink
import pe.soltelematic.mobile.domain.model.UnitStat
import pe.soltelematic.mobile.domain.model.VolumeUnit

/**
 * address y todayStats tienen su propio par de carga/dato, separado de
 * isLoading/error (que son solo de device/{id}): un fallo o demora en cualquiera de los dos no
 * debe bloquear ni tocar la ficha ya cargada. Ninguno expone un error explícito -- si fallan, la
 * sección correspondiente simplemente no se llena (address se queda null, todayStats vacío), igual
 * que AccountViewModel se queda con lastEmail si /user falla. Los comandos viven en
 * ui/commands/CommandsViewModel.
 */
data class AssetDetailUiState(
    val isLoading: Boolean = true,
    val detail: AssetDetail? = null,
    val error: ApiError? = null,
    val isAddressLoading: Boolean = false,
    val address: String? = null,
    val isTodayStatsLoading: Boolean = false,
    val todayStats: List<UnitStat> = emptyList(),
    // Reflejo de UserPreferencesDataStore.volumeUnit, litros por defecto -- solo lo usa la pestaña
    // Sensores (ver SensorsTab), para convertir localmente los sensores de volumen.
    val volumeUnit: VolumeUnit = VolumeUnit.LITERS,
    val shareLinkState: ShareLinkState = ShareLinkState()
)

/**
 * Estado del botón "Compartir" (ver DetailActionsFooter/ShareLinkSheet) -- mismo criterio
 * de estado con red: vive acá porque involucra una llamada de red, no como estado local del
 * Composable. selectedDuration persiste mientras el sheet está abierto (incluido un reintento
 * tras error) y se reinicia a ShareDurationOption.Default al cerrarlo (ver
 * AssetDetailViewModel.onShareSheetDismissed), para que la próxima apertura arranque limpia sin
 * el enlace ni el error de la vez anterior.
 */
data class ShareLinkState(
    val selectedDuration: ShareDurationOption = ShareDurationOption.Default,
    val isCreating: Boolean = false,
    val link: ShareLink? = null,
    val hasError: Boolean = false
)
