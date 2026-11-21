package pe.soltelematic.mobile.ui.services

import pe.soltelematic.mobile.domain.model.DeviceService
import pe.soltelematic.mobile.domain.model.ServiceCreateRequest
import pe.soltelematic.mobile.domain.model.ServiceExpirationBy
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

// Lógica pura del formulario de servicios (sin Compose ni Android) para probarla con JUnit puro.

// Formato de last_service en la rama days: se envía en hora LOCAL del usuario (el servidor la interpreta en su zona,
// Formatter::time()->reverse) y vuelve en UTC (ver parseServiceLastServiceDate).
private val SERVICE_LAST_SERVICE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/**
 * Validación en cliente antes de enviar (el servidor también la aplica): trigger_event_left debe ser MENOR que
 * interval. Gatea el botón "Guardar" completo, no solo el campo -- más claro que dejar tocar un botón que va a
 * fallar seguro contra el servidor.
 */
fun ServiceFormState.isFormValid(): Boolean {
    if (name.isBlank()) return false
    val interval = intervalInput.toIntOrNull() ?: return false
    if (interval < 1) return false
    val triggerEventLeft = triggerEventLeftInput.toIntOrNull() ?: return false
    if (triggerEventLeft < 1) return false
    if (triggerEventLeft >= interval) return false
    if (expirationBy != ServiceExpirationBy.DAYS && lastServiceInput.isBlank()) return false
    return true
}

/**
 * El cuerpo para POST (alta) o PUT (edición). last_service para "days" se manda como fecha LOCAL sin conversión de
 * zona: el LocalDate elegido + medianoche, formateado tal cual -- el servidor es quien decide qué zona es "local".
 * Null si interval o trigger no son números (el botón Guardar ya lo impide).
 *
 * En una edición reenvía renewAfterExpiration y email del servicio original: el formulario no los muestra y, sin
 * esto, guardar los borraría.
 */
fun ServiceFormState.toRequest(): ServiceCreateRequest? {
    val interval = intervalInput.toIntOrNull() ?: return null
    val triggerEventLeft = triggerEventLeftInput.toIntOrNull() ?: return null
    val lastService = if (expirationBy == ServiceExpirationBy.DAYS) {
        lastServiceDate.atStartOfDay().format(SERVICE_LAST_SERVICE_DATE_FORMAT)
    } else {
        lastServiceInput
    }
    return ServiceCreateRequest(
        name = name.trim(),
        expirationBy = expirationBy,
        interval = interval,
        lastService = lastService,
        triggerEventLeft = triggerEventLeft,
        description = description.trim().takeIf { it.isNotBlank() },
        renewAfterExpiration = renewAfterExpiration,
        email = email
    )
}

/**
 * last_service de la rama days vuelve del servidor como "yyyy-MM-dd HH:mm:ss" en UTC (un servicio creado con
 * 2026-09-18 00:00:00 en Perú vuelve como 05:00:00). Al editar se muestra el día LOCAL: UTC -> zona del teléfono, y
 * al guardar se vuelve a enviar medianoche local, así editar sin tocar la fecha no la desplaza. Null si no es una
 * fecha interpretable.
 */
fun parseServiceLastServiceDate(raw: String?, zone: ZoneId = ZoneId.systemDefault()): LocalDate? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching {
        LocalDateTime.parse(text.replace(' ', 'T')).atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDate()
    }.getOrNull()
}

/**
 * last_service de las ramas odometer/engine_hours llega como texto numérico y puede traer decimales ("2218.5");
 * el campo del formulario es entero (el alta lo envía con toIntOrNull), así que se redondea para no perderlo en
 * silencio como 0. Vacío si no es un número.
 */
fun prefillLastServiceNumber(raw: String?): String =
    raw?.trim()?.toDoubleOrNull()?.roundToLong()?.toString().orEmpty()

/** Formulario de edición prellenado con los valores actuales del servicio (la metadata se carga aparte). */
fun DeviceService.toFormState(zone: ZoneId = ZoneId.systemDefault()): ServiceFormState {
    val by = expirationBy ?: ServiceExpirationBy.ODOMETER
    val isDays = by == ServiceExpirationBy.DAYS
    return ServiceFormState(
        name = name.orEmpty(),
        expirationBy = by,
        intervalInput = interval?.toString().orEmpty(),
        lastServiceInput = if (isDays) "" else prefillLastServiceNumber(lastService),
        lastServiceDate = if (isDays) parseServiceLastServiceDate(lastService, zone) ?: LocalDate.now(zone) else LocalDate.now(zone),
        triggerEventLeftInput = triggerEventLeft?.toString().orEmpty(),
        description = description.orEmpty(),
        editingServiceId = id,
        renewAfterExpiration = renewAfterExpiration,
        email = email.orEmpty()
    )
}
