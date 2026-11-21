package pe.soltelematic.mobile.ui.map

import pe.soltelematic.mobile.domain.model.Asset
import java.text.Collator
import java.util.Locale

// Lógica pura de la barra de atajos del mapa y del selector de unidad (Etapa 1): nada de Compose ni
// de Android acá, para poder probarla con JUnit puro (mismo criterio que TodayTrackLive.kt).

/** Qué hace un botón de la barra de atajos que actúa sobre una unidad. */
enum class ShortcutAction { SENSORS, HISTORY, COMMANDS }

/** Para qué se abrió el selector de unidad: un atajo, o el desplegable del buscador. */
enum class UnitPickerPurpose { SEARCH, SENSORS, HISTORY, COMMANDS }

/**
 * Unidad sobre la que actúan Sensores e Historial: la de la Última ruta si el modo está activo (en el
 * modo no hay hoja ni enfoque, ver TodayTrackState) y, si no, la resaltada en el mapa (hoja abierta o
 * foco de "Ver en mapa"). Null = ninguna, hay que preguntar.
 */
fun shortcutTargetId(trackedAssetId: Int?, highlightedAssetId: Int?): Int? =
    trackedAssetId ?: highlightedAssetId

/** Resultado de tocar un atajo: ejecutar ya sobre una unidad, o pedir antes que elijan una. */
sealed interface ShortcutResolution {
    data class Run(val action: ShortcutAction, val assetId: Int) : ShortcutResolution
    data class PickUnit(val purpose: UnitPickerPurpose) : ShortcutResolution
}

fun resolveShortcut(action: ShortcutAction, targetId: Int?): ShortcutResolution =
    if (targetId != null) {
        ShortcutResolution.Run(action, targetId)
    } else {
        ShortcutResolution.PickUnit(action.toPickerPurpose())
    }

fun ShortcutAction.toPickerPurpose(): UnitPickerPurpose = when (this) {
    ShortcutAction.SENSORS -> UnitPickerPurpose.SENSORS
    ShortcutAction.HISTORY -> UnitPickerPurpose.HISTORY
    ShortcutAction.COMMANDS -> UnitPickerPurpose.COMMANDS
}

/**
 * Lista del selector: TODA la flota (sin el chip de estado activo del mapa -- el selector es la lista
 * completa), filtrada por nombre si hay búsqueda y en orden alfabético. Collator "es": ignora
 * mayúsculas y ordena bien los acentos (mismo criterio que UnitsUiState).
 */
fun List<Asset>.pickerUnits(query: String): List<Asset> {
    val collator = Collator.getInstance(Locale("es"))
    return filter { asset -> query.isBlank() || asset.name?.contains(query.trim(), ignoreCase = true) == true }
        .sortedWith { a, b -> collator.compare(a.name.orEmpty(), b.name.orEmpty()) }
}

/** Un refresco manual solo arranca si no hay otro en curso: los toques repetidos se ignoran. */
fun MapUiState.canStartRefresh(): Boolean = !isRefreshing

/** Tiempo mínimo que el indicador de carga queda visible: una respuesta instantánea no debe parecer un toque perdido. */
const val MIN_REFRESH_SPINNER_MS = 600L

/** Cuánto falta para cumplir MIN_REFRESH_SPINNER_MS desde [startedAtMs]; 0 si ya se cumplió. */
fun refreshSpinnerRemainingMs(startedAtMs: Long, nowMs: Long, minMs: Long = MIN_REFRESH_SPINNER_MS): Long =
    (minMs - (nowMs - startedAtMs)).coerceIn(0L, minMs)
