package pe.soltelematic.mobile.ui.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.domain.model.GeoPoint
import pe.soltelematic.mobile.domain.model.HistoryDriveLeg
import pe.soltelematic.mobile.domain.model.HistoryEndpoint
import pe.soltelematic.mobile.domain.model.HistoryPosition
import pe.soltelematic.mobile.domain.model.HistoryRoute
import pe.soltelematic.mobile.domain.model.HistoryStopLeg
import pe.soltelematic.mobile.ui.map.engine.RouteMarkerKey
import pe.soltelematic.mobile.ui.map.engine.RouteMarkerRole
import pe.soltelematic.mobile.ui.map.engine.TransmissionArrow
import java.time.Instant
import java.time.ZoneId

private val LIMA_ZONE: ZoneId = ZoneId.of("America/Lima")
private val BASE = Instant.parse("2026-11-14T05:06:46Z") // 00:06:46 en Lima

private fun at(seconds: Long) = BASE.plusSeconds(seconds)

private val A = GeoPoint(-12.046374, -77.042793)

private fun drive(points: List<GeoPoint>, speeds: List<String?>, startSec: Long) = HistoryDriveLeg(
    title = null,
    start = HistoryEndpoint(points.first(), at(startSec)),
    end = HistoryEndpoint(points.last(), at(startSec + 10L * (points.size - 1))),
    stats = emptyList(),
    positions = points.mapIndexed { i, p -> HistoryPosition(p, at(startSec + 10L * i), speeds[i], null) }
)

private fun stop(point: GeoPoint, startSec: Long, endSec: Long) = HistoryStopLeg(
    title = null,
    start = HistoryEndpoint(point, at(startSec)),
    end = HistoryEndpoint(point, at(endSec)),
    stats = emptyList()
)

class TransmissionArrowsTest {

    // --- Una flecha por transmision en movimiento ---

    @Test
    fun `hay una flecha por cada posicion de los tramos en movimiento y ninguna por las paradas`() {
        val north = listOf(A, GeoPoint(A.lat + 0.001, A.lng), GeoPoint(A.lat + 0.002, A.lng))
        val east = listOf(GeoPoint(A.lat, A.lng + 0.01), GeoPoint(A.lat, A.lng + 0.011))
        val route = HistoryRoute(
            periodStats = emptyList(),
            legs = listOf(
                stop(A, 0, 100),
                drive(north, listOf("20", "30", "40"), 100),
                stop(north.last(), 140, 500),
                drive(east, listOf("10", null), 500)
            )
        )
        val arrows = route.toTransmissionArrows()

        assertEquals(5, arrows.size)
        // orden cronologico, con hora, punto y velocidad de cada posicion
        assertEquals(A, arrows[0].point)
        assertEquals(at(100), arrows[0].time)
        assertEquals(20.0, arrows[0].speedKph)
        assertEquals(40.0, arrows[2].speedKph)
        assertNull(arrows[4].speedKph)
        // rumbo calculado dentro de cada tramo: hacia el norte ~0, hacia el este ~90
        assertEquals(0f, arrows[0].bearingDeg, 1f)
        assertEquals(90f, arrows[3].bearingDeg, 1f)
    }

    @Test
    fun `sin tramos en movimiento no hay flechas`() {
        val route = HistoryRoute(periodStats = emptyList(), legs = listOf(stop(A, 0, 100)))
        assertTrue(route.toTransmissionArrows().isEmpty())
        assertEquals(0, route.toRouteMapData().arrows.size)
    }

    @Test
    fun `el mapa de la ruta lleva sus flechas`() {
        val points = listOf(A, GeoPoint(A.lat + 0.001, A.lng), GeoPoint(A.lat + 0.002, A.lng))
        val route = HistoryRoute(periodStats = emptyList(), legs = listOf(drive(points, listOf("1", "2", "3"), 0)))
        assertEquals(3, route.toRouteMapData().arrows.size)
        assertEquals(route.toTransmissionArrows(), route.toRouteMapData().arrows.arrows)
    }

    // --- Contenido de la tarjeta TRANSMISSION ---

    @Test
    fun `la tarjeta de una transmision lleva el instante y el punto, sin fin ni duracion`() {
        val arrow = TransmissionArrow(A, 45f, BASE, 30.0)
        val data = arrow.toInfoCardData()

        assertEquals(InfoCardKind.TRANSMISSION, data.kind)
        assertEquals(BASE, data.start)
        assertNull(data.end)
        assertNull(data.durationRaw)
        assertEquals(A, data.point)
    }

    @Test
    fun `fecha y hora de la tarjeta salen de la hora de la transmision en la zona del telefono`() {
        val data = TransmissionArrow(A, 0f, BASE).toInfoCardData()
        assertEquals("14/11/2026", formatCardDate(data.start, LIMA_ZONE))
        assertEquals("00:06:46", formatCardTime(data.start, LIMA_ZONE))
    }

    @Test
    fun `una transmision sin hora muestra guiones en fecha y hora`() {
        val data = TransmissionArrow(A, 0f, null).toInfoCardData()
        assertEquals("-", formatCardDate(data.start, LIMA_ZONE))
        assertEquals("-", formatCardTime(data.start, LIMA_ZONE))
    }

    @Test
    fun `las coordenadas se muestran con seis decimales`() {
        assertEquals("-12.046374, -77.042793", formatCoordinates(A))
        // redondea, no recorta
        assertEquals("-12.046375, -77.042793", formatCoordinates(GeoPoint(-12.0463749, -77.0427931)))
        // y rellena con ceros
        assertEquals("-12.000000, -77.500000", formatCoordinates(GeoPoint(-12.0, -77.5)))
    }

    // --- Clave de la tarjeta ---

    @Test
    fun `la clave de la tarjeta distingue flechas entre si y de los iconos`() {
        assertEquals(InfoCardKey.Arrow(3), InfoCardKey.Arrow(3))
        assertNotEquals(InfoCardKey.Arrow(3), InfoCardKey.Arrow(4))
        val marker = InfoCardKey.Marker(RouteMarkerKey(RouteMarkerRole.STOP, legIndex = 3, eventIndex = null))
        assertNotEquals(marker, InfoCardKey.Arrow(3))
        assertEquals(marker, InfoCardKey.Marker(RouteMarkerKey(RouteMarkerRole.STOP, 3, null)))
    }
}
