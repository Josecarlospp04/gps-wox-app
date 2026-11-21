package pe.soltelematic.mobile.ui.services

import pe.soltelematic.mobile.domain.model.DeviceService
import pe.soltelematic.mobile.domain.model.ServiceCreateForm
import pe.soltelematic.mobile.domain.model.ServiceExpirationBy
import java.time.LocalDate

/**
 * Servicios de UNA unidad (Informes -> Servicios, ver ServicesViewModel). Cargando, error con reintento y
 * lista (vacía o no) son estados distintos: antes, un fallo de red se confundía con "sin servicios".
 * [pendingDelete] != null = diálogo de confirmación abierto; [isDeleting] = el DELETE está en vuelo.
 */
data class ServicesUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val services: List<DeviceService> = emptyList(),
    // null = hoja del formulario cerrada. Mismo criterio que MapUiState.geofenceCreation: un formulario con
    // metadata async y validación de servidor vive mejor como estado nullable del ViewModel.
    val serviceForm: ServiceFormState? = null,
    val pendingDelete: DeviceService? = null,
    val isDeleting: Boolean = false
)

/**
 * Estado del formulario de servicio (ver ServiceFormSheet), para CREAR ([editingServiceId] null) o EDITAR. Plano,
 * como GeofenceCreationState: se actualiza incrementalmente con cada cambio de campo.
 *
 * metadata es null mientras isLoadingMetadata es true, o si GET .../services/create falló (se infiere el fallo de
 * !isLoadingMetadata && metadata == null, sin un boolean aparte que pueda desincronizarse) -- el sheet no dibuja
 * los campos sin ella: necesita expirationOptions para el selector y odometer_value/engine_hours_value para
 * prellenar "Último servicio".
 *
 * lastServiceInput se usa para las ramas odometer/engine_hours (numérico); lastServiceDate para la rama days --
 * por separado, porque cambiar de rama no debe perder lo que el usuario ya escribió en la otra.
 *
 * renewAfterExpiration y email no se muestran: solo viajan al EDITAR, con el valor que ya tenía el servicio, para
 * no borrarlo (ver toRequest).
 */
data class ServiceFormState(
    val isLoadingMetadata: Boolean = true,
    val metadata: ServiceCreateForm? = null,
    val name: String = "",
    val expirationBy: String = ServiceExpirationBy.ODOMETER,
    val intervalInput: String = "",
    val lastServiceInput: String = "",
    val lastServiceDate: LocalDate = LocalDate.now(),
    val triggerEventLeftInput: String = "",
    val description: String = "",
    val isSaving: Boolean = false,
    val error: ServiceFormError? = null,
    val editingServiceId: Int? = null,
    val renewAfterExpiration: Boolean = false,
    val email: String = ""
) {
    val isEditing: Boolean get() = editingServiceId != null
}

/**
 * Server: el 422 real de este endpoint viene bajo la clave "id", no el nombre de un campo del formulario -- por eso se
 * muestra tal cual como mensaje GENERAL. Generic: red/timeout/5xx, sin texto del servidor que mostrar.
 */
sealed class ServiceFormError {
    data class Server(val message: String) : ServiceFormError()
    data object Generic : ServiceFormError()
}

/** Avisos de una sola vez (Toast en la pantalla): no viven en el estado para no repetirse al recomponer. */
sealed class ServicesEvent {
    data object DeleteFailed : ServicesEvent()
}
