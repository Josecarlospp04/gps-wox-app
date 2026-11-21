package pe.soltelematic.mobile.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.domain.model.GeoPoint
import pe.soltelematic.mobile.domain.model.HistoryDriveLeg
import pe.soltelematic.mobile.domain.model.HistoryEndpoint
import pe.soltelematic.mobile.domain.model.HistoryLeg
import pe.soltelematic.mobile.domain.model.HistoryPosition
import pe.soltelematic.mobile.domain.model.HistoryRoute
import pe.soltelematic.mobile.domain.model.HistoryStopLeg
import pe.soltelematic.mobile.ui.history.RouteMapData
import pe.soltelematic.mobile.ui.history.toRouteMapData
import java.time.Instant
import java.time.LocalDate

private val D0 = Instant.parse("2026-11-20T14:00:00Z")
private fun m(minutes: Long) = D0.plusSeconds(minutes * 60)

private const val STEP_11M_D = 0.0001
private const val STEP_5M_D = 0.00005
private val START = GeoPoint(-6.0, -76.0)
private fun north(base: GeoPoint, deg: Double) = GeoPoint(base.lat + deg, base.lng)
private fun east(base: GeoPoint, deg: Double) = GeoPoint(base.lat, base.lng + deg)

private fun stopLeg(point: GeoPoint, start: Long, end: Long) = HistoryStopLeg(
    title = null,
    start = HistoryEndpoint(point, m(start)),
    end = HistoryEndpoint(point, m(end)),
    stats = emptyList()
)

private fun driveLeg(points: List<GeoPoint>, startMin: Long) = HistoryDriveLeg(
    title = null,
    start = HistoryEndpoint(points.first(), m(startMin)),
    end = HistoryEndpoint(points.last(), m(startMin + points.size - 1)),
    stats = emptyList(),
    positions = points.mapIndexed { i, p -> HistoryPosition(p, m(startMin + i), "30", null) }
)

private fun routeOf(vararg legs: HistoryLeg) = HistoryRoute(periodStats = emptyList(), legs = legs.toList())

// parada 0-10 min y trayecto 10-12 min (3 posiciones hacia el norte)
private val DRIVE_POINTS = listOf(START, north(START, 0.001), north(START, 0.002))
private val DRIVE_END = DRIVE_POINTS.last()
private fun baseRoute() = routeOf(stopLeg(START, 0, 10), driveLeg(DRIVE_POINTS, 10))

private val TODAY = LocalDate.of(2026, 11, 20)

private fun ready(route: HistoryRoute = baseRoute()) = DayTrail(
    assetId = 1,
    status = DayTrailStatus.READY,
    route = route,
    mapData = route.toRouteMapData(),
    dayDate = TODAY
)

class DayTrailTest {

    // --- Que unidad tiene cola del dia ---

    @Test
    fun `la cola del dia es de la unidad resaltada, con hoja o con foco`() {
        assertEquals(5, MapUiState(selectedAssetId = 5).dayTrailSubjectId())
        assertEquals(7, MapUiState(focusedAssetId = 7).dayTrailSubjectId())
        assertNull(MapUiState().dayTrailSubjectId())
    }

    @Test
    fun `la Ultima ruta, la cola apagada y el modo dibujo la limpian`() {
        assertNull(MapUiState(selectedAssetId = 5, todayTrack = TodayTrackState(assetId = 5)).dayTrailSubjectId())
        assertNull(MapUiState(selectedAssetId = 5, showTail = false).dayTrailSubjectId())
        assertNull(MapUiState(selectedAssetId = 5, geofenceCreation = GeofenceCreationState()).dayTrailSubjectId())
    }

    // --- Puntos en vivo ---

    @Test
    fun `un punto a mas de 10 m se anade con su rumbo y uno a menos no`() {
        val far = ready().withLivePoint(north(DRIVE_END, STEP_11M_D), m(13), speedKph = 40.0, courseDegrees = 270f)
        assertEquals(1, far.provisional.size)
        assertEquals(270f, far.provisional.single().courseDegrees)
        assertEquals(40.0, far.provisional.single().speedKph)

        assertTrue(ready().withLivePoint(north(DRIVE_END, STEP_5M_D), m(13)).provisional.isEmpty())
    }

    @Test
    fun `los puntos en vivo no retroceden ni se duplican`() {
        val one = ready().withLivePoint(north(DRIVE_END, STEP_11M_D), m(13))
        // anterior a lo que ya cubre la ruta (termina en el minuto 12)
        assertTrue(ready().withLivePoint(north(DRIVE_END, STEP_11M_D), m(12)).provisional.isEmpty())
        // misma hora que el ultimo provisional
        assertEquals(1, one.withLivePoint(north(DRIVE_END, 2 * STEP_11M_D), m(13)).provisional.size)
    }

    @Test
    fun `sin la ruta lista el punto en vivo no se anade`() {
        val loading = DayTrail(assetId = 1)
        assertSame(loading, loading.withLivePoint(north(DRIVE_END, STEP_11M_D), m(13)))
    }

    // --- Fusion con la resincronizacion completa ---

    @Test
    fun `la resincronizacion descarta los provisionales que la ruta ya cubre`() {
        val live = ready()
            .withLivePoint(north(DRIVE_END, STEP_11M_D), m(13))
            .withLivePoint(north(DRIVE_END, 2 * STEP_11M_D), m(14))
        assertEquals(2, live.provisional.size)

        // La ruta nueva ya llega hasta el minuto 13: solo queda por cubrir el provisional del minuto 14.
        val extended = routeOf(
            stopLeg(START, 0, 10),
            driveLeg(DRIVE_POINTS + north(DRIVE_END, STEP_11M_D), 10)
        )
        val refreshed = live.withRefreshedRoute(extended, extended.toRouteMapData())
        assertEquals(DayTrailStatus.READY, refreshed.status)
        assertEquals(listOf(m(14)), refreshed.provisional.map { it.time })
        assertEquals(4, refreshed.mapData?.arrows?.size)
    }

    @Test
    fun `si la ruta nueva es igual conserva la instancia de los datos del mapa`() {
        val trail = ready()
        val same = baseRoute()
        val refreshed = trail.withRefreshedRoute(same, same.toRouteMapData())
        assertSame(trail.mapData, refreshed.mapData)
    }

    @Test
    fun `la resincronizacion conserva la tarjeta abierta`() {
        val withCard = ready().copy(infoCard = pe.soltelematic.mobile.ui.history.InfoCardState(
            key = pe.soltelematic.mobile.ui.history.InfoCardKey.Arrow(1),
            data = pe.soltelematic.mobile.ui.history.InfoCardData(
                pe.soltelematic.mobile.ui.history.InfoCardKind.TRANSMISSION, m(11), null, null, START
            ),
            address = pe.soltelematic.mobile.ui.history.AddressResolution.Loading
        ))
        val route = baseRoute()
        assertTrue(withCard.withRefreshedRoute(route, route.toRouteMapData()).infoCard != null)
    }

    @Test
    fun `si hoy ya no tiene viaje pasa a vacia y se vuelve a la cola corta`() {
        val onlyStop = routeOf(stopLeg(START, 0, 30))
        val empty = ready().withLivePoint(north(DRIVE_END, STEP_11M_D), m(13))
            .withRefreshedRoute(onlyStop, RouteMapData(emptyList(), emptyList()))
        assertEquals(DayTrailStatus.EMPTY, empty.status)
        assertNull(empty.route)
        assertNull(empty.mapData)
        assertTrue(empty.provisional.isEmpty())
    }

    @Test
    fun `un fallo conserva lo ya cargado y sin datos pasa a error`() {
        val trail = ready()
        assertSame(trail, trail.withFailure())
        assertEquals(DayTrailStatus.ERROR, DayTrail(assetId = 1).withFailure().status)
    }

    @Test
    fun `cruzar la medianoche deja la ruta caducada`() {
        assertFalse(ready().isStaleDay(TODAY))
        assertTrue(ready().isStaleDay(TODAY.plusDays(1)))
    }

    // --- Linea y flechas provisionales ---

    @Test
    fun `la linea provisional arranca en el final de la ruta y sin provisionales esta vacia`() {
        assertTrue(ready().provisionalRoutePath().isEmpty())
        val path = ready().withLivePoint(north(DRIVE_END, STEP_11M_D), m(13), speedKph = 33.0).provisionalRoutePath()
        assertEquals(2, path.size)
        assertEquals(DRIVE_END, path.first().point)
        assertNull(path.first().speedKph)
        assertEquals(33.0, path.last().speedKph)
    }

    @Test
    fun `el rumbo de una flecha provisional es el del icono o, si falta, el calculado`() {
        val withCourse = provisionalArrows(DRIVE_END, listOf(ProvisionalPoint(north(DRIVE_END, STEP_11M_D), m(13), courseDegrees = 123f)))
        assertEquals(123f, withCourse.single().bearingDeg, 0.001f)

        // sin rumbo: hacia el este desde el ancla -> ~90 grados; luego hacia el norte -> ~0
        val east = east(DRIVE_END, STEP_11M_D)
        val computed = provisionalArrows(
            DRIVE_END,
            listOf(ProvisionalPoint(east, m(13)), ProvisionalPoint(north(east, STEP_11M_D), m(14)))
        )
        assertEquals(90f, computed[0].bearingDeg, 0.5f)
        assertEquals(0f, computed[1].bearingDeg, 0.5f)
    }

    @Test
    fun `sin rumbo ni ancla la flecha provisional apunta al norte`() {
        val arrows = provisionalArrows(null, listOf(ProvisionalPoint(START, m(1))))
        assertEquals(0f, arrows.single().bearingDeg, 0.001f)
    }

    @Test
    fun `la capa dibujada son las flechas de la ruta mas las provisionales, en ese orden`() {
        val live = ready().withLivePoint(north(DRIVE_END, STEP_11M_D), m(13), courseDegrees = 45f)
        val layer = live.overlayArrows()!!
        assertEquals(4, layer.size) // 3 posiciones del trayecto + 1 provisional
        assertEquals(45f, layer.arrows.last().bearingDeg, 0.001f)

        // arrowAt resuelve el mismo indice que la capa, sin reconstruirla
        assertEquals(layer.arrows[1], live.arrowAt(1))
        assertEquals(layer.arrows[3], live.arrowAt(3))
        assertNull(live.arrowAt(4))
        assertNull(live.arrowAt(-1))
    }

    @Test
    fun `sin ruta cargada no hay capa de flechas`() {
        assertNull(DayTrail(assetId = 1).overlayArrows())
    }
}
