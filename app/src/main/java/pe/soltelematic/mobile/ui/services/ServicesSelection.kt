package pe.soltelematic.mobile.ui.services

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Última unidad elegida en Informes -> Servicios. Singleton en memoria (Koin `single`): sobrevive a cambiar de
 * pestaña y a salir y volver a Informes mientras la app esté abierta, y desaparece al cerrarla -- no se persiste.
 *
 * Si la unidad guardada ya no está en la flota (otra cuenta tras cerrar sesión, unidad eliminada) [resolve]
 * devuelve null y la pantalla vuelve a pedir una.
 */
class ServicesSelection {
    private val _selectedAssetId = MutableStateFlow<Int?>(null)
    val selectedAssetId: StateFlow<Int?> = _selectedAssetId.asStateFlow()

    fun select(assetId: Int?) {
        _selectedAssetId.value = assetId
    }

    /** La unidad elegida si todavía existe en [fleetIds]; null si no hay ninguna o ya no existe. */
    fun resolve(fleetIds: Collection<Int>): Int? = _selectedAssetId.value?.takeIf { it in fleetIds }
}
