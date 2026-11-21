package pe.soltelematic.mobile.ui.commands

import pe.soltelematic.mobile.domain.model.Asset
import pe.soltelematic.mobile.domain.model.AssetDetail
import pe.soltelematic.mobile.domain.model.AssetStatusType
import pe.soltelematic.mobile.domain.model.DeviceCommand
import java.text.Normalizer
import java.time.Duration
import java.time.Instant

// Reglas de los comandos en UN solo archivo (lógica pura, sin Compose ni Android, probada con JUnit):
// qué comandos se muestran, cuáles son de bloqueo/desbloqueo y cuándo se impide enviar uno.
// El atajo del mapa y la ficha usan exactamente esto.

/** Las plantillas creadas en la plataforma llegan con type "template_<id>". */
private const val TEMPLATE_TYPE_PREFIX = "template_"

/** Nombre del atributo con el texto de la plantilla (verificado contra el servidor real). */
private const val TEMPLATE_DATA_ATTRIBUTE = "data"

/** Pasado este tiempo sin reporte, la velocidad mostrada puede no ser la actual. */
const val STALE_REPORT_MINUTES = 10L

fun DeviceCommand.isPlatformTemplate(): Boolean = type.startsWith(TEMPLATE_TYPE_PREFIX)

/**
 * Solo plantillas: se ocultan serial, custom, requestPhoto/Video y los comandos de protocolo
 * (engineStop, engineResume...). El servidor ya filtra por permisos; esto es una decisión de producto.
 */
fun List<DeviceCommand>.templatesOnly(): List<DeviceCommand> = filter { it.isPlatformTemplate() }

/** El texto que enviará la plantilla (su `default`), sin editar. Null si no lo trae. */
fun DeviceCommand.templateData(): String? =
    attributes.firstOrNull { it.name == TEMPLATE_DATA_ATTRIBUTE }?.defaultValue

/**
 * Cuerpo del envío: cada atributo con su valor por defecto, tal como está en la plataforma. La app no
 * edita `data` ni ningún otro campo de una plantilla.
 */
fun DeviceCommand.templateAttributes(): Map<String, String> =
    attributes.associate { it.name to it.defaultValue.orEmpty() }

enum class CommandKind { LOCK, UNLOCK, OTHER }

private val LOCK_TITLE_WORDS = listOf("apag", "bloque", "corte", "stop")
private val UNLOCK_TITLE_WORDS = listOf("reanud", "desbloque", "activ")
private const val LOCK_DATA = "setdigout 1"
private const val UNLOCK_DATA = "setdigout 0"

/**
 * Clasifica por título y por `data`, sin distinguir mayúsculas ni tildes.
 * - "desbloque..." contiene "bloque": se descuenta antes de buscar palabras de bloqueo.
 * - Si hay cualquier señal de bloqueo (aunque otra señal diga desbloqueo) gana BLOQUEO: ante la duda, la
 *   opción más restrictiva (pide confirmación con consecuencia y se impide en movimiento).
 */
fun classifyCommand(command: DeviceCommand): CommandKind {
    val title = command.title.normalizeForMatch()
    val data = command.templateData().orEmpty().normalizeForMatch()
    val titleWithoutUnlock = title.replace("desbloque", " ")
    val lockSignal = LOCK_TITLE_WORDS.any { titleWithoutUnlock.contains(it) } || data.contains(LOCK_DATA)
    if (lockSignal) return CommandKind.LOCK
    val unlockSignal = UNLOCK_TITLE_WORDS.any { title.contains(it) } || data.contains(UNLOCK_DATA)
    return if (unlockSignal) CommandKind.UNLOCK else CommandKind.OTHER
}

/** Minúsculas, sin tildes y con los espacios colapsados ("setdigout   1" también cuenta). */
internal fun String.normalizeForMatch(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase()
        .replace(Regex("\\s+"), " ")
        .trim()

/** Lo que la confirmación necesita saber de la unidad: viene del mapa (Asset) o de la ficha (AssetDetail). */
data class CommandTarget(
    val name: String,
    val isMoving: Boolean,
    val lastReportAt: Instant?
)

/** En movimiento = estado ONLINE o velocidad mayor que 0. */
fun isUnitMoving(statusType: AssetStatusType, speed: Double?): Boolean =
    statusType == AssetStatusType.ONLINE || (speed ?: 0.0) > 0.0

fun Asset.toCommandTarget(unnamed: String): CommandTarget =
    CommandTarget(name ?: unnamed, isUnitMoving(status.type, speedKph), lastSeenAt)

fun AssetDetail.toCommandTarget(unnamed: String): CommandTarget =
    CommandTarget(name ?: unnamed, isUnitMoving(status.type, speedValue), lastSeenAt)

/** Bloquear con la unidad en movimiento está prohibido; desbloquear y el resto se permiten siempre. */
fun isCommandBlocked(kind: CommandKind, target: CommandTarget): Boolean =
    kind == CommandKind.LOCK && target.isMoving

/**
 * Minutos desde el último reporte si pasaron más de [STALE_REPORT_MINUTES]; null si es reciente.
 * Sin dato de último reporte tampoco se avisa (no hay cifra que mostrar).
 */
fun staleReportMinutes(lastReportAt: Instant?, now: Instant): Long? {
    if (lastReportAt == null) return null
    val minutes = Duration.between(lastReportAt, now).toMinutes()
    return minutes.takeIf { it > STALE_REPORT_MINUTES }
}
