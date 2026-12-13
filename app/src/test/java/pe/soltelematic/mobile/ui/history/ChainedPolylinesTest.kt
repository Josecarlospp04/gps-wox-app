package pe.soltelematic.mobile.ui.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.domain.model.GeoPoint
import pe.soltelematic.mobile.domain.model.HistoryDriveLeg
import pe.soltelematic.mobile.domain.model.HistoryEndpoint
import pe.soltelematic.mobile.domain.model.HistoryLeg
import pe.soltelematic.mobile.domain.model.HistoryPosition
import pe.soltelematic.mobile.domain.model.HistoryRoute
import pe.soltelematic.mobile.domain.model.HistoryStopLeg
import pe.soltelematic.mobile.domain.model.SpeedBand
import pe.soltelematic.mobile.domain.model.SpeedRanges
import pe.soltelematic.mobile.ui.map.ProvisionalPoint
import pe.soltelematic.mobile.ui.map.engine.JOIN_POLYLINE_LEG_INDEX
import pe.soltelematic.mobile.ui.map.engine.google.groupByBand
import pe.soltelematic.mobile.ui.map.provisionalPathFrom
import java.time.Instant

private val T0 = Instant.parse("2026-11-22T14:00:00Z")
private fun at(minutes: Long) = T0.plusSeconds(minutes * 60)
private fun pt(lat: Double, lng: Double = -77.0) = GeoPoint(lat, lng)

private fun drive(startMin: Long, speed: String, vararg points: GeoPoint) = HistoryDriveLeg(
    title = null,
    start = HistoryEndpoint(points.first(), at(startMin)),
    end = HistoryEndpoint(points.last(), at(startMin + points.size)),
    stats = emptyList(),
    positions = points.mapIndexed { i, p -> HistoryPosition(p, at(startMin + i), speed, null) }
)

private fun stop(point: GeoPoint?, startMin: Long, endMin: Long) = HistoryStopLeg(
    title = null,
    start = HistoryEndpoint(point, at(startMin)),
    end = HistoryEndpoint(point, at(endMin)),
    stats = emptyList()
)

private fun route(vararg legs: HistoryLeg) = HistoryRoute(periodStats = emptyList(), legs = legs.toList())

class ChainedPolylinesTest {

    private val a1 = pt(-12.000)
    private val a2 = pt(-12.001)
    private val b1 = pt(-12.010)
    private val b2 = pt(-12.011)
    private val stopPoint = pt(-12.005)

    @Test
    fun `dos trayectos separados por una parada se unen pasando por la parada`() {
        val polylines = route(drive(0, "30", a1, a2), stop(stopPoint, 5, 60), drive(60, "50", b1, b2)).toChainedPolylines()

        assertEquals(3, polylines.size)
        val join = polylines[1]
        assertEquals(JOIN_POLYLINE_LEG_INDEX, join.legIndex)
        assertEquals(listOf(a2, stopPoint, b1), join.points.map { it.point })
        // Los trayectos conservan su legIndex (resaltado del tramo seleccionado)
        assertEquals(listOf(0, JOIN_POLYLINE_LEG_INDEX, 2), polylines.map { it.legIndex })
    }

    @Test
    fun `salto grande de tiempo y distancia entre trayectos sin parada tambien se une`() {
        val farAway = pt(-12.5, -76.5)
        val polylines = route(
            drive(0, "30", a1, a2),
            drive(600, "30", farAway, pt(-12.501, -76.5))
        ).toChainedPolylines()

        assertEquals(3, polylines.size)
        assertEquals(listOf(a2, farAway), polylines[1].points.map { it.point })
    }

    @Test
    fun `parada sin coordenada o repetida no agrega puntos ni cortes`() {
        val noCoord = route(drive(0, "30", a1, a2), stop(null, 5, 9), drive(9, "30", b1, b2)).toChainedPolylines()
        assertEquals(listOf(a2, b1), noCoord[1].points.map { it.point })

        // El trayecto siguiente arranca exactamente donde terminó el anterior: sin tramo de unión de largo cero
        val contiguous = route(drive(0, "30", a1, a2), drive(2, "30", a2, b1)).toChainedPolylines()
        assertEquals(listOf(0, 1), contiguous.map { it.legIndex })
    }

    @Test
    fun `un trayecto de una sola posicion no rompe el encadenado`() {
        val polylines = route(
            drive(0, "30", a1, a2),
            stop(stopPoint, 5, 20),
            drive(20, "30", b1),
            stop(null, 21, 40),
            drive(40, "30", pt(-12.02), pt(-12.021))
        ).toChainedPolylines()

        // a2 -> parada -> b1 ; b1 -> (-12.02)
        assertEquals(listOf(a2, stopPoint, b1), polylines[1].points.map { it.point })
        assertEquals(listOf(b1, pt(-12.02)), polylines[2].points.map { it.point })
    }

    @Test
    fun `paradas al inicio o al final del dia no generan uniones`() {
        val polylines = route(stop(stopPoint, 0, 5), drive(5, "30", a1, a2), stop(stopPoint, 8, 30)).toChainedPolylines()
        assertEquals(listOf(1), polylines.map { it.legIndex })
    }

    @Test
    fun `la union toma la banda del punto de llegada`() {
        val ranges = SpeedRanges.DEFAULT // 20 / 60 / 80
        // sale lento (10) y llega rapido (70): el siguiente trayecto empieza a 70 km/h
        val polylines = route(drive(0, "10", a1, a2), stop(stopPoint, 5, 20), drive(20, "70", b1, b2)).toChainedPolylines()
        val join = polylines[1].points

        val runs = join.groupByBand(ranges).filter { it.points.size >= 2 }
        assertEquals(1, runs.size)
        assertEquals(SpeedBand.HIGH, runs[0].band)
        assertEquals(join.map { it.point }, runs[0].points.map { it.point })
    }

    @Test
    fun `las flechas siguen siendo solo una por posicion real`() {
        val route = route(drive(0, "30", a1, a2), stop(stopPoint, 5, 60), drive(60, "50", b1, b2))
        assertEquals(4, route.toTransmissionArrows().size)
        assertEquals(4, route.toRouteMapData().arrows.size)
    }

    @Test
    fun `el resaltado sigue usando solo el trayecto seleccionado`() {
        val data = route(drive(0, "30", a1, a2), stop(stopPoint, 5, 60), drive(60, "50", b1, b2)).toRouteMapData()
        val selected = data.polylines.filter { it.legIndex == 2 }
        assertEquals(1, selected.size)
        assertEquals(listOf(b1, b2), selected[0].points.map { it.point })
    }

    // --- Empalme con los puntos en vivo ---

    @Test
    fun `el tramo en vivo arranca en el ultimo trayecto y pasa por la parada final`() {
        val live = ProvisionalPoint(pt(-12.02), at(90), speedKph = 40.0)
        val path = route(drive(0, "30", a1, a2), stop(stopPoint, 5, 60)).provisionalPathFrom(listOf(live))

        assertEquals(listOf(a2, stopPoint, live.point), path.map { it.point })
        assertNull(path[0].speedKph)
        assertEquals(40.0, path[1].speedKph)
        assertEquals(40.0, path[2].speedKph)
    }

    @Test
    fun `el tramo en vivo tras un trayecto arranca en su ultimo punto`() {
        val live = ProvisionalPoint(pt(-12.02), at(90), speedKph = 40.0)
        val path = route(stop(stopPoint, 0, 5), drive(5, "30", a1, a2)).provisionalPathFrom(listOf(live))
        assertEquals(listOf(a2, live.point), path.map { it.point })
    }

    @Test
    fun `sin provisionales no hay tramo en vivo`() {
        assertTrue(route(drive(0, "30", a1, a2)).provisionalPathFrom(emptyList()).isEmpty())
    }
}
