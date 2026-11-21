package pe.soltelematic.mobile.ui.map

import java.time.Instant

// Lógica pura de la hoja de la unidad (Etapa 2): sensores, minimizar y gesto de arrastre. Sin Compose
// ni Android, para probarla con JUnit puro (mismo criterio que MapShortcuts.kt).

/** Estado de la lista de sensores de la hoja (device/{id}); el resto de la hoja nunca espera a esto. */
enum class SheetSensorsStatus { LOADING, READY, ERROR }

/** Como máximo una relectura de sensores por unidad cada tanto, aunque el sondeo traiga datos nuevos. */
const val SENSORS_REFRESH_MIN_INTERVAL_MS = 30_000L

/** Alto máximo de la hoja desplegada, como fracción de la pantalla; lo que sobra se desplaza dentro. */
const val SHEET_MAX_HEIGHT_FRACTION = 0.45f

/**
 * ¿Releer los sensores en el sondeo? Solo si la unidad reportó algo nuevo ([currentLastSeen] distinto
 * del que tenía la última lectura) y han pasado al menos [minIntervalMs] desde ella. Si el cambio
 * llega demasiado pronto NO se da por visto: el siguiente sondeo, ya pasado el intervalo, lo recoge.
 */
fun shouldRefreshSensors(
    fetchedForLastSeen: Instant?,
    currentLastSeen: Instant?,
    lastFetchAtMs: Long,
    nowMs: Long,
    minIntervalMs: Long = SENSORS_REFRESH_MIN_INTERVAL_MS
): Boolean =
    currentLastSeen != null &&
        currentLastSeen != fetchedForLastSeen &&
        nowMs - lastFetchAtMs >= minIntervalMs

/** Minimizar solo tiene sentido con una unidad seleccionada; sin ella el estado no cambia. */
fun MapUiState.withSheetMinimized(minimized: Boolean): MapUiState =
    if (selectedAssetId == null || isSheetMinimized == minimized) this else copy(isSheetMinimized = minimized)

/**
 * Resultado de arrastrar la cabecera de la hoja: true = minimizar (arrastre hacia abajo con la hoja
 * desplegada), false = restaurar (hacia arriba con la hoja minimizada), null = sin cambio (el
 * arrastre no llegó al umbral o iba en el sentido que no aplica). [dragTotalPx] es positivo hacia abajo.
 */
fun sheetDragResult(dragTotalPx: Float, thresholdPx: Float, minimized: Boolean): Boolean? = when {
    !minimized && dragTotalPx >= thresholdPx -> true
    minimized && dragTotalPx <= -thresholdPx -> false
    else -> null
}
