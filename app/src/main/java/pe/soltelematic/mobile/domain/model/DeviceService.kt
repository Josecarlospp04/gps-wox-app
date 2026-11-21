package pe.soltelematic.mobile.domain.model

/**
 * Servicio de mantenimiento programado de una unidad (Informes -> Servicios). expiresText es el
 * texto YA FORMATEADO por el servidor (ej. "Odómetro Restante (4949)" / "Días Restante (364d.)") --
 * se muestra tal cual, la app no recalcula ni traduce nada (ver DeviceServiceMapper).
 *
 * Los campos de abajo (expirationBy... email) no se muestran: son lo que hace falta para EDITAR el
 * servicio (prellenar el formulario y no pisar lo que el formulario no expone, ver
 * ServiceFormState.toRequest). lastService llega siempre como texto: número en odometer/engine_hours,
 * fecha "yyyy-MM-dd HH:mm:ss" (en UTC, ver ParseServiceLastServiceDate) en days.
 */
data class DeviceService(
    val id: Int,
    val name: String?,
    val expiresText: String?,
    val expired: Boolean,
    val description: String?,
    val expirationBy: String? = null,
    val interval: Int? = null,
    val lastService: String? = null,
    val triggerEventLeft: Int? = null,
    val renewAfterExpiration: Boolean = false,
    val email: String? = null
)
