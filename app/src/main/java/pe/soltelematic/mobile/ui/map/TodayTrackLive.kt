package pe.soltelematic.mobile.ui.map

import pe.soltelematic.mobile.data.repository.hasDrive
import pe.soltelematic.mobile.domain.model.GeoPoint
import pe.soltelematic.mobile.domain.model.HistoryDriveLeg
import pe.soltelematic.mobile.domain.model.HistoryRoute
import pe.soltelematic.mobile.domain.model.HistoryStopLeg
import pe.soltelematic.mobile.ui.history.RouteMapData
import pe.soltelematic.mobile.ui.history.distanceMeters
import pe.soltelematic.mobile.ui.map.engine.ArrowLayerData
import pe.soltelematic.mobile.ui.map.engine.RoutePoint
import pe.soltelematic.mobile.ui.map.engine.TransmissionArrow
import java.time.Instant
import java.time.LocalDate

// Lógica pura de la actualización en vivo del modo "Recorrido de hoy" (etapa 3): fusión de los
// puntos que llegan por el sondeo con el recorrido completo que trae getTodayRoute.

/** Un punto solo se añade si la unidad se movió MÁS de esto respecto al último (ruido de GPS parado). */
const val MIN_LIVE_POINT_DISTANCE_METERS = 10.0

/** Posición recibida por el sondeo, aún no cubierta por ninguna respuesta de getTodayRoute. */
// courseDegrees: rumbo del icono de la unidad en ese sondeo (null = calcularlo desde el punto anterior).
data class ProvisionalPoint(
    val point: GeoPoint,
    val time: Instant,
    val speedKph: Double? = null,
    val courseDegrees: Float? = null
)

/** Última hora que cubre el recorrido (fin de cualquier tramo o última posición de un trayecto). */
fun HistoryRoute.coveredUntil(): Instant? =
    legs.flatMap { leg ->
        listOfNotNull(leg.end.time, (leg as? HistoryDriveLeg)?.positions?.lastOrNull()?.time)
    }.maxOrNull()

/** Último punto del recorrido: de donde arranca la polilínea provisional. */
fun HistoryRoute.lastPoint(): GeoPoint? = when (val leg = legs.lastOrNull()) {
    is HistoryDriveLeg -> leg.positions.lastOrNull()?.point ?: leg.end.point
    is HistoryStopLeg -> leg.start.point
    null -> null
}

/**
 * Añade [point] al final de los provisionales si: hay recorrido cargado, es posterior a lo que ya
 * cubre el recorrido y al último provisional (no duplica ni retrocede) y está a más de
 * MIN_LIVE_POINT_DISTANCE_METERS del último punto (el último provisional o, sin ninguno, el final
 * del recorrido). Si no, devuelve el mismo estado.
 */
fun TodayTrackState.withLivePoint(
    point: GeoPoint,
    time: Instant,
    speedKph: Double? = null,
    courseDegrees: Float? = null
): TodayTrackState {
    val current = route ?: return this
    if (status != TodayTrackStatus.READY) return this
    val covered = current.coveredUntil()
    if (covered != null && !time.isAfter(covered)) return this
    val last = provisional.lastOrNull()
    if (last != null && !time.isAfter(last.time)) return this
    val reference = last?.point ?: current.lastPoint() ?: return this
    if (distanceMeters(reference, point) <= MIN_LIVE_POINT_DISTANCE_METERS) return this
    return copy(provisional = provisional + ProvisionalPoint(point, time, speedKph, courseDegrees))
}

/**
 * Aplica un refresco completo de getTodayRoute SIN tocar cámara ni panel: no cambia
 * frameRequestId/centerRequestId/legFocusRequestId ni panelExpanded (salvo que ya no haya
 * recorrido). Descarta los provisionales que la respuesta ya cubre (por hora). Conserva el tramo
 * seleccionado y las direcciones solo de los tramos que siguen existiendo; si [newMapData] es igual
 * al actual se conserva la instancia, para que el mapa no recalcule la polilínea.
 *
 * Mientras la carga inicial o un reintento están en curso (LOADING/ERROR) no hace nada: ese camino
 * lo resuelve loadTodayTrack.
 */
fun TodayTrackState.withRefreshedRoute(newRoute: HistoryRoute, newMapData: RouteMapData): TodayTrackState {
    if (status == TodayTrackStatus.LOADING || status == TodayTrackStatus.ERROR) return this
    // Recorrido = algún tramo "drive": hoy con solo paradas no es recorrido (se muestra el día anterior
    // con viaje, o "sin recorrido"), así que tampoco se dibujan sus paradas.
    val newStatus = if (newRoute.hasDrive()) TodayTrackStatus.READY else TodayTrackStatus.EMPTY
    val covered = newRoute.coveredUntil()
    val keptProvisional = when {
        newStatus == TodayTrackStatus.EMPTY -> emptyList()
        covered == null -> provisional
        else -> provisional.filter { it.time.isAfter(covered) }
    }
    return copy(
        status = newStatus,
        route = if (newStatus == TodayTrackStatus.EMPTY) null else newRoute,
        mapData = when {
            newStatus == TodayTrackStatus.EMPTY -> null
            newMapData == mapData -> mapData
            else -> newMapData
        },
        provisional = keptProvisional,
        infoCard = if (newStatus == TodayTrackStatus.READY) infoCard else null,
        selectedLegIndex = selectedLegIndex?.takeIf { sameLeg(route, newRoute, it) },
        addresses = addresses.filterKeys { sameLeg(route, newRoute, it) },
        panelExpanded = panelExpanded && newStatus == TodayTrackStatus.READY
    )
}

// Mismo tramo = misma clase y mismo inicio (punto y hora): un tramo en curso solo cambia su fin.
private fun sameLeg(old: HistoryRoute?, new: HistoryRoute, index: Int): Boolean {
    val before = old?.legs?.getOrNull(index) ?: return false
    val after = new.legs.getOrNull(index) ?: return false
    return before::class == after::class && before.start == after.start
}

/** Polilínea provisional lista para dibujar: arranca en el final del recorrido; vacía sin provisionales. */
fun TodayTrackState.provisionalPath(): List<GeoPoint> {
    if (provisional.isEmpty()) return emptyList()
    val anchor = route?.lastPoint() ?: return emptyList()
    return listOf(anchor) + provisional.map { it.point }
}

/**
 * Se cruzó la medianoche desde que se cargó este día. Un día pasado cargado ya completo
 * ([TodayTrackState.dayComplete]) nunca caduca: sigue siendo la última ruta aunque no sea hoy.
 */
fun TodayTrackState.isStaleDay(today: LocalDate): Boolean = dayDate != today && !dayComplete

/** Nuevo día: mismo modo y unidad, recorrido vacío y cargando; sin plegar/desplegar nada heredado. */
fun TodayTrackState.forNewDay(today: LocalDate): TodayTrackState = TodayTrackState(
    assetId = assetId,
    dayDate = today,
    frameRequestId = frameRequestId,
    centerRequestId = centerRequestId,
    legFocusRequestId = legFocusRequestId
)

/**
 * Pasa de un día pasado a hoy: mismo modo y unidad, recorrido de hoy ya cargado, sin selección ni
 * panel heredados, y reencuadre. Null si no corresponde (no hay un día pasado listo en pantalla, o
 * hoy aún no tiene ningún tramo "drive": nunca se cambia a un hoy sin recorrido).
 */
fun TodayTrackState.switchedToToday(todayRoute: HistoryRoute, todayMapData: RouteMapData, today: LocalDate): TodayTrackState? {
    if (status != TodayTrackStatus.READY || dayDate == today || !todayRoute.hasDrive()) return null
    return TodayTrackState(
        assetId = assetId,
        status = TodayTrackStatus.READY,
        route = todayRoute,
        mapData = todayMapData,
        frameRequestId = frameRequestId + 1,
        centerRequestId = centerRequestId,
        legFocusRequestId = legFocusRequestId,
        dayDate = today,
        dayComplete = false
    )
}

/**
 * Igual que [provisionalPath] pero con la velocidad de cada punto, para colorear el tramo en vivo
 * por bandas. El ancla (final del recorrido) va con velocidad null: el primer tramo toma el color
 * de su punto de llegada, como en el resto de la línea.
 */
fun TodayTrackState.provisionalRoutePath(): List<RoutePoint> =
    route?.provisionalPathFrom(provisional).orEmpty()

/**
 * Polilínea provisional: arranca en el ÚLTIMO PUNTO DE UN TRAYECTO (no en la parada con la que pueda
 * terminar la ruta, que no está unida a la línea) y pasa por las coordenadas de las paradas finales, así el
 * empalme con la ruta cargada no deja hueco. El ancla va con velocidad null y el resto de la unión con la
 * del primer provisional (punto de llegada), como en toChainedPolylines. Vacía sin provisionales.
 */
fun HistoryRoute.provisionalPathFrom(provisional: List<ProvisionalPoint>): List<RoutePoint> {
    val first = provisional.firstOrNull() ?: return emptyList()
    val trailingStops = legs.takeLastWhile { it is HistoryStopLeg }
    val lastDrive = legs.getOrNull(legs.size - trailingStops.size - 1) as? HistoryDriveLeg
    val driveEnd = lastDrive?.let { it.positions.lastOrNull()?.point ?: it.end.point }
    val anchors = if (driveEnd != null) {
        listOf(driveEnd) + trailingStops.flatMap { listOfNotNull(it.start.point, it.end.point) }
    } else {
        listOfNotNull(lastPoint())
    }
    if (anchors.isEmpty()) return emptyList()
    val joined = anchors.fold(mutableListOf<GeoPoint>()) { acc, p ->
        if (acc.lastOrNull() != p) acc.add(p)
        acc
    }
    return joined.mapIndexed { i, p -> RoutePoint(p, if (i == 0) null else first.speedKph) } +
        provisional.map { RoutePoint(it.point, it.speedKph) }
}

/** Flechas de la Última ruta: las de la ruta cargada más las de los puntos en vivo; null sin ruta. */
fun TodayTrackState.overlayArrows(): ArrowLayerData? {
    val data = mapData ?: return null
    return data.arrows + provisionalArrows(route?.lastPoint(), provisional)
}

/** La flecha [index] de [overlayArrows] (ruta cargada y luego provisionales), sin reconstruir la capa. */
fun TodayTrackState.arrowAt(index: Int): TransmissionArrow? =
    arrowAt(index, mapData?.arrows, route?.lastPoint(), provisional)
