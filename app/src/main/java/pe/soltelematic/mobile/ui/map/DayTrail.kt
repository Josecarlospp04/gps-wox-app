package pe.soltelematic.mobile.ui.map

import pe.soltelematic.mobile.data.repository.hasDrive
import pe.soltelematic.mobile.domain.model.GeoPoint
import pe.soltelematic.mobile.domain.model.HistoryRoute
import pe.soltelematic.mobile.ui.history.InfoCardState
import pe.soltelematic.mobile.ui.history.RouteMapData
import pe.soltelematic.mobile.ui.history.bearingDegrees
import pe.soltelematic.mobile.ui.history.distanceMeters
import pe.soltelematic.mobile.ui.map.engine.ArrowLayerData
import pe.soltelematic.mobile.ui.map.engine.RoutePoint
import pe.soltelematic.mobile.ui.map.engine.TransmissionArrow
import java.time.Instant
import java.time.LocalDate

// "Cola del día" (Etapa 3): al tocar una unidad en el mapa, su ruta de hoy reemplaza a la cola corta de
// devices/map. Estado liviano, aparte de TodayTrackState (el modo "Última ruta"): aquí NO hay hoja
// propia, ni se oculta la flota, ni se mueve la cámara. Lógica pura (sin Android) para probarla con
// JUnit, mismo criterio que TodayTrackLive.kt, de donde reutiliza la fusión con los puntos en vivo.

enum class DayTrailStatus { LOADING, READY, EMPTY, ERROR }

/**
 * La ruta de hoy de [assetId]. READY = tiene algún tramo "drive" y se dibuja (línea con colores por
 * velocidad + flechas); EMPTY = hoy no se movió (se queda la cola corta de siempre); ERROR = la carga
 * falló (idem, y se reintenta en la siguiente resincronización). [provisional] son los puntos que llegaron
 * por el sondeo de 7 s y la respuesta completa aún no cubre.
 */
data class DayTrail(
    val assetId: Int,
    val status: DayTrailStatus = DayTrailStatus.LOADING,
    val route: HistoryRoute? = null,
    val mapData: RouteMapData? = null,
    val provisional: List<ProvisionalPoint> = emptyList(),
    val dayDate: LocalDate = LocalDate.now(),
    // Tarjeta de información de la flecha tocada; null = cerrada.
    val infoCard: InfoCardState? = null
)

/** Cada cuánto se vuelve a pedir la ruta completa (solo si la unidad se mueve): dentro de 60-120 s. */
const val DAY_TRAIL_REFRESH_INTERVAL_MS = 90_000L

/**
 * Unidad a la que pertenece la cola del día: la resaltada en el mapa (hoja abierta o foco de "Ver en
 * mapa", la misma de la cola corta). Null = ninguna cola del día: sin unidad, con la Última ruta activa
 * (ese modo la limpia), con el interruptor de cola apagado (showTail gobierna las dos) o dibujando una
 * geocerca.
 */
fun MapUiState.dayTrailSubjectId(): Int? =
    if (todayTrack != null || !showTail || geofenceCreation != null) null else highlightedAssetId

/**
 * Añade un punto en vivo (posición del sondeo) tras la ruta cargada. Mismas reglas que
 * TodayTrackState.withLivePoint: solo con la ruta lista, solo si es posterior a lo que ya cubre la ruta
 * y al último provisional (ni duplica ni retrocede) y solo si la unidad se movió MÁS de
 * MIN_LIVE_POINT_DISTANCE_METERS (ruido de GPS estando parada). [courseDegrees] es el rumbo del icono de
 * la unidad (null = se calcula con el punto anterior al dibujar la flecha).
 */
fun DayTrail.withLivePoint(
    point: GeoPoint,
    time: Instant,
    speedKph: Double? = null,
    courseDegrees: Float? = null
): DayTrail {
    val current = route ?: return this
    if (status != DayTrailStatus.READY) return this
    val covered = current.coveredUntil()
    if (covered != null && !time.isAfter(covered)) return this
    val last = provisional.lastOrNull()
    if (last != null && !time.isAfter(last.time)) return this
    val reference = last?.point ?: current.lastPoint() ?: return this
    if (distanceMeters(reference, point) <= MIN_LIVE_POINT_DISTANCE_METERS) return this
    return copy(provisional = provisional + ProvisionalPoint(point, time, speedKph, courseDegrees))
}

/**
 * Aplica una resincronización completa de la ruta de hoy: descarta los puntos en vivo que la respuesta ya
 * cubre (por hora), conserva la tarjeta abierta y, si hoy no tiene ningún tramo "drive", pasa a EMPTY
 * (se vuelve a la cola corta). Si [newMapData] es igual al actual conserva la instancia, para que el mapa
 * no vuelva a dibujar la línea ni las flechas.
 */
fun DayTrail.withRefreshedRoute(newRoute: HistoryRoute, newMapData: RouteMapData): DayTrail {
    if (!newRoute.hasDrive()) {
        return copy(status = DayTrailStatus.EMPTY, route = null, mapData = null, provisional = emptyList(), infoCard = null)
    }
    val covered = newRoute.coveredUntil()
    return copy(
        status = DayTrailStatus.READY,
        route = newRoute,
        mapData = if (newMapData == mapData) mapData else newMapData,
        provisional = if (covered == null) provisional else provisional.filter { it.time.isAfter(covered) }
    )
}

/** La carga o la resincronización falló: sin datos previos pasa a ERROR; con ellos se conservan, sin avisar. */
fun DayTrail.withFailure(): DayTrail = if (status == DayTrailStatus.READY) this else copy(status = DayTrailStatus.ERROR)

/** Se cruzó la medianoche desde que se cargó: la ruta mostrada ya no es "la de hoy". */
fun DayTrail.isStaleDay(today: LocalDate): Boolean = dayDate != today

/** Polilínea provisional lista para dibujar (arranca en el final de la ruta); vacía sin provisionales. */
fun DayTrail.provisionalRoutePath(): List<RoutePoint> {
    if (provisional.isEmpty()) return emptyList()
    val anchor = route?.lastPoint() ?: return emptyList()
    return listOf(RoutePoint(anchor, null)) + provisional.map { RoutePoint(it.point, it.speedKph) }
}

/** Flechas de la ruta cargada más las de los puntos en vivo; null si no hay ruta que dibujar. */
fun DayTrail.overlayArrows(): ArrowLayerData? {
    val data = mapData ?: return null
    return data.arrows + provisionalArrows(route?.lastPoint(), provisional)
}

/**
 * Flechas de los puntos provisionales. Rumbo: el del icono de la unidad ([ProvisionalPoint.courseDegrees]) si
 * llegó; si no, el calculado desde el punto anterior ([anchor] = final de la ruta cargada para el primero).
 * Sin ninguno de los dos (primer punto sin ancla), norte: no hay dato mejor.
 */
fun provisionalArrows(anchor: GeoPoint?, points: List<ProvisionalPoint>): List<TransmissionArrow> {
    var previous = anchor
    return points.map { provisional ->
        val bearing = provisional.courseDegrees
            ?: previous?.let { bearingDegrees(it, provisional.point) }
            ?: 0f
        previous = provisional.point
        TransmissionArrow(provisional.point, bearing, provisional.time, provisional.speedKph)
    }
}

/** La flecha [index] de [overlayArrows] (ruta cargada y luego provisionales), sin reconstruir la capa. */
fun DayTrail.arrowAt(index: Int): TransmissionArrow? = arrowAt(index, mapData?.arrows, route?.lastPoint(), provisional)

/** Resuelve el índice de la capa de flechas: primero las de la ruta, después las provisionales. */
internal fun arrowAt(
    index: Int,
    routeArrows: ArrowLayerData?,
    anchor: GeoPoint?,
    provisional: List<ProvisionalPoint>
): TransmissionArrow? {
    if (index < 0) return null
    val fromRoute = routeArrows?.arrows.orEmpty()
    if (index < fromRoute.size) return fromRoute[index]
    return provisionalArrows(anchor, provisional).getOrNull(index - fromRoute.size)
}
