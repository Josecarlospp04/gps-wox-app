package pe.soltelematic.mobile.ui.map.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.domain.model.GeoPoint
import java.time.Instant

private const val WIDTH = 1000f
private const val HEIGHT = 2000f
private const val ZOOM = 15f

// A zoom 15 con densidad 1 el mundo mide 256 * 2^15 = 8.388.608 px: 1 px = 360 / 8.388.608 grados en el ecuador.
private const val WORLD_PX_Z15 = 256.0 * 32768.0
private fun degreesFor(px: Double) = px / WORLD_PX_Z15 * 360.0

private fun projection(
    zoom: Float = ZOOM,
    bearing: Float = 0f,
    density: Float = 1f,
    padTop: Float = 0f,
    padBottom: Float = 0f,
    padLeft: Float = 0f,
    padRight: Float = 0f
) = ArrowProjection(
    centerLatDeg = 0.0,
    centerLngDeg = 0.0,
    zoom = zoom,
    bearingDeg = bearing,
    widthPx = WIDTH,
    heightPx = HEIGHT,
    paddingLeftPx = padLeft,
    paddingTopPx = padTop,
    paddingRightPx = padRight,
    paddingBottomPx = padBottom,
    density = density
)

private fun eastOfCenter(px: Double) = GeoPoint(0.0, degreesFor(px))
private fun northOfCenter(px: Double) = GeoPoint(degreesFor(px), 0.0)

private fun arrow(point: GeoPoint, bearing: Float = 0f) = TransmissionArrow(point, bearing, Instant.EPOCH)

class RouteArrowsTest {

    // --- Mercator ---

    @Test
    fun `mercator unitario ubica el meridiano 0 y el ecuador en el centro`() {
        assertEquals(0.5, mercatorUnitX(0.0), 1e-9)
        assertEquals(0.0, mercatorUnitX(-180.0), 1e-9)
        assertEquals(1.0, mercatorUnitX(180.0), 1e-9)
        assertEquals(0.5, mercatorUnitY(0.0), 1e-9)
    }

    @Test
    fun `mercator Y crece hacia el sur y es simetrico`() {
        assertTrue(mercatorUnitY(10.0) < mercatorUnitY(-10.0))
        assertEquals(1.0, mercatorUnitY(37.0) + mercatorUnitY(-37.0), 1e-9)
    }

    // --- Proyeccion ---

    @Test
    fun `el objetivo de la camara cae en el centro de la vista`() {
        val p = projection()
        assertEquals(500f, p.screenX(GeoPoint(0.0, 0.0)), 0.01f)
        assertEquals(1000f, p.screenY(GeoPoint(0.0, 0.0)), 0.01f)
    }

    @Test
    fun `100 px al este y al norte se ven 100 px a la derecha y arriba`() {
        val p = projection()
        assertEquals(600f, p.screenX(eastOfCenter(100.0)), 0.05f)
        assertEquals(1000f, p.screenY(eastOfCenter(100.0)), 0.05f)
        assertEquals(900f, p.screenY(northOfCenter(100.0)), 0.1f)
    }

    @Test
    fun `el padding desplaza el centro al centro del area libre`() {
        // Padding arriba 200 y abajo 400: el area libre va de y=200 a y=1600 -> centro en 900.
        val p = projection(padTop = 200f, padBottom = 400f)
        assertEquals(900f, p.screenY(GeoPoint(0.0, 0.0)), 0.01f)
        assertEquals(500f, p.screenX(GeoPoint(0.0, 0.0)), 0.01f)
        // Y los laterales: izquierda 100, derecha 300 -> area x de 100 a 700 -> centro en 400.
        val q = projection(padLeft = 100f, padRight = 300f)
        assertEquals(400f, q.screenX(GeoPoint(0.0, 0.0)), 0.01f)
    }

    @Test
    fun `un nivel de zoom duplica las distancias`() {
        val near = projection(zoom = 15f).screenX(eastOfCenter(100.0)) - 500f
        val far = projection(zoom = 16f).screenX(eastOfCenter(100.0)) - 500f
        assertEquals(near * 2, far, 0.1f)
    }

    @Test
    fun `la densidad escala las distancias en px`() {
        val x1 = projection(density = 1f).screenX(eastOfCenter(100.0)) - 500f
        val x2 = projection(density = 2f).screenX(eastOfCenter(100.0)) - 500f
        assertEquals(x1 * 2, x2, 0.1f)
    }

    @Test
    fun `con la camara girada 90 grados el este queda arriba`() {
        val p = projection(bearing = 90f)
        assertEquals(500f, p.screenX(eastOfCenter(100.0)), 0.1f)
        assertEquals(900f, p.screenY(eastOfCenter(100.0)), 0.1f)
        // Y el norte pasa a la izquierda.
        assertEquals(400f, p.screenX(northOfCenter(100.0)), 0.1f)
    }

    // --- Flecha mas cercana ---

    private fun layerEast(vararg px: Double) = ArrowLayerData(px.map { arrow(eastOfCenter(it)) })

    @Test
    fun `gana la flecha mas cercana dentro del radio`() {
        val layer = layerEast(0.0, 30.0, 100.0)
        // Toque a 28 px a la derecha del centro: la de 30 px esta a 2 px, la de 0 a 28 (fuera de 24).
        assertEquals(1, nearestArrowIndex(layer, projection(), 528f, 1000f, 24f))
    }

    @Test
    fun `sin ninguna flecha dentro del radio no hay resultado`() {
        val layer = layerEast(0.0, 100.0)
        assertNull(nearestArrowIndex(layer, projection(), 550f, 1000f, 24f)) // 50 px de ambas
        assertNull(nearestArrowIndex(ArrowLayerData.EMPTY, projection(), 500f, 1000f, 24f))
    }

    @Test
    fun `un empate lo gana la flecha mas antigua`() {
        val layer = ArrowLayerData(listOf(arrow(eastOfCenter(10.0)), arrow(eastOfCenter(10.0))))
        assertEquals(0, nearestArrowIndex(layer, projection(), 510f, 1000f, 24f))
    }

    @Test
    fun `el radio se mide en pantalla, no en el mapa`() {
        // Misma flecha a 20 px del toque: dentro con radio 24, fuera con radio 15.
        val layer = layerEast(20.0)
        assertEquals(0, nearestArrowIndex(layer, projection(), 500f, 1000f, 24f))
        assertNull(nearestArrowIndex(layer, projection(), 500f, 1000f, 15f))
    }

    @Test
    fun `una flecha fuera de la vista nunca gana un toque`() {
        val layer = layerEast(2000.0)
        assertNull(nearestArrowIndex(layer, projection(), 500f, 1000f, 24f))
    }

    // --- Vertices ---

    @Test
    fun `una flecha al norte tiene la punta arriba del punto y la base abajo`() {
        val layer = ArrowLayerData(listOf(arrow(GeoPoint(0.0, 0.0), bearing = 0f)))
        val out = FloatArray(ARROW_FLOATS_PER_ARROW)
        val n = fillArrowVertices(layer, projection(), WIDTH, HEIGHT, density = 1f, scale = 1f, out = out)
        assertEquals(6, n)
        // punta (0, -6.5), base izquierda (-3.5, +4.5), base derecha (+3.5, +4.5) respecto de (500, 1000)
        assertEquals(500f, out[0], 0.01f); assertEquals(993.5f, out[1], 0.01f)
        assertEquals(496.5f, out[2], 0.01f); assertEquals(1004.5f, out[3], 0.01f)
        assertEquals(503.5f, out[4], 0.01f); assertEquals(1004.5f, out[5], 0.01f)
    }

    @Test
    fun `una flecha al este apunta a la derecha`() {
        val layer = ArrowLayerData(listOf(arrow(GeoPoint(0.0, 0.0), bearing = 90f)))
        val out = FloatArray(ARROW_FLOATS_PER_ARROW)
        fillArrowVertices(layer, projection(), WIDTH, HEIGHT, density = 1f, scale = 1f, out = out)
        assertEquals(506.5f, out[0], 0.01f); assertEquals(1000f, out[1], 0.01f) // punta a la derecha
    }

    @Test
    fun `con la camara girada la flecha sigue apuntando al norte real`() {
        // Camara con rumbo 90 (el este arriba): una flecha que apunta al este debe verse apuntando ARRIBA.
        val layer = ArrowLayerData(listOf(arrow(GeoPoint(0.0, 0.0), bearing = 90f)))
        val out = FloatArray(ARROW_FLOATS_PER_ARROW)
        fillArrowVertices(layer, projection(bearing = 90f), WIDTH, HEIGHT, density = 1f, scale = 1f, out = out)
        assertEquals(500f, out[0], 0.01f); assertEquals(993.5f, out[1], 0.01f)
    }

    @Test
    fun `el tamano escala con la densidad y con el factor del borde`() {
        val layer = ArrowLayerData(listOf(arrow(GeoPoint(0.0, 0.0))))
        val out = FloatArray(ARROW_FLOATS_PER_ARROW)
        fillArrowVertices(layer, projection(density = 2f), WIDTH, HEIGHT, density = 2f, scale = 1.5f, out = out)
        // punta a 6,5 dp * 2 * 1,5 = 19,5 px por encima del centro
        assertEquals(1000f - 19.5f, out[1], 0.01f)
    }

    @Test
    fun `las flechas fuera de la vista no generan vertices`() {
        val layer = ArrowLayerData(listOf(arrow(GeoPoint(0.0, 0.0)), arrow(eastOfCenter(5000.0)), arrow(northOfCenter(5000.0))))
        val out = FloatArray(layer.size * ARROW_FLOATS_PER_ARROW)
        val n = fillArrowVertices(layer, projection(), WIDTH, HEIGHT, density = 1f, scale = 1f, out = out)
        assertEquals(ARROW_FLOATS_PER_ARROW, n) // solo la del centro
    }

    @Test
    fun `cuatro mil flechas visibles rellenan sus vertices sin desbordar el arreglo`() {
        val layer = ArrowLayerData((0 until 4000).map { arrow(eastOfCenter((it % 400).toDouble()), bearing = (it % 360).toFloat()) })
        val out = FloatArray(layer.size * ARROW_FLOATS_PER_ARROW)
        val n = fillArrowVertices(layer, projection(), WIDTH, HEIGHT, density = 1f, scale = 1f, out = out)
        assertEquals(4000 * ARROW_FLOATS_PER_ARROW, n)
    }

    // --- Separacion minima y exclusion alrededor de la unidad ---

    private fun drawnCount(layer: ArrowLayerData, p: ArrowProjection = projection(), spacing: Float = 12f,
                           avoidX: Float = Float.NaN, avoidY: Float = Float.NaN, avoidRadius: Float = 0f): Int {
        val out = FloatArray(layer.size * ARROW_FLOATS_PER_ARROW)
        return fillArrowVertices(layer, p, WIDTH, HEIGHT, density = 1f, scale = 1f, out = out,
            minSpacingPx = spacing, avoidX = avoidX, avoidY = avoidY, avoidRadiusPx = avoidRadius) / ARROW_FLOATS_PER_ARROW
    }

    @Test
    fun `las flechas a menos de la separacion minima de la ultima dibujada se omiten`() {
        // Desplazamientos 0, 5, 10, 13, 26, 27 px: se dibujan 0, 13 y 26 (cada una a >= 12 px de la anterior dibujada).
        val layer = layerEast(0.0, 5.0, 10.0, 13.0, 26.0, 27.0)
        assertEquals(3, drawnCount(layer))
        // Sin separacion se dibujan todas, como antes.
        assertEquals(6, drawnCount(layer, spacing = 0f))
    }

    @Test
    fun `al acercar el mapa aparecen todas las flechas`() {
        val layer = layerEast(0.0, 5.0, 10.0, 13.0)
        val far = drawnCount(layer, projection(zoom = 15f))
        val near = drawnCount(layer, projection(zoom = 17f)) // las distancias en pantalla se multiplican por 4
        assertTrue(far < 4)
        assertEquals(4, near)
    }

    @Test
    fun `desplazar el mapa no cambia que flechas se dibujan`() {
        val layer = ArrowLayerData((0 until 60).map { arrow(eastOfCenter(it * 4.0)) })
        val a = drawnCount(layer, projection())
        // Misma cámara desplazada 20 px al este: todo se mueve por igual, las distancias entre flechas no cambian.
        val shifted = ArrowProjection(0.0, degreesFor(20.0), ZOOM, 0f, WIDTH, HEIGHT, density = 1f)
        assertEquals(a, drawnCount(layer, shifted))
    }

    @Test
    fun `no se dibujan flechas dentro del radio alrededor de la unidad`() {
        val layer = layerEast(0.0, 15.0, 40.0)
        // Unidad en el centro de la vista (500, 1000), radio 20: quedan fuera la de 0 y la de 15.
        assertEquals(1, drawnCount(layer, avoidX = 500f, avoidY = 1000f, avoidRadius = 20f))
        // Sin exclusion se dibujan las tres.
        assertEquals(3, drawnCount(layer))
    }

    @Test
    fun `las flechas excluidas siguen contando para la separacion de sus vecinas`() {
        // La de 10 px esta fuera del radio (8) pero a menos de 12 px de la de 0, que existe aunque no se dibuje.
        val layer = layerEast(0.0, 10.0)
        assertEquals(0, drawnCount(layer, avoidX = 500f, avoidY = 1000f, avoidRadius = 8f))
    }

    @Test
    fun `todas las flechas siguen siendo tocables aunque no se dibujen`() {
        val layer = layerEast(0.0, 5.0) // con separacion 12 solo se dibuja la primera
        assertEquals(1, drawnCount(layer))
        assertEquals(1, nearestArrowIndex(layer, projection(), 505f, 1000f, 24f))
    }

    // --- Capa ---

    @Test
    fun `la capa es igual si lo son sus flechas y plus conserva la instancia sin extras`() {
        val a = ArrowLayerData(listOf(arrow(GeoPoint(1.0, 2.0), 10f)))
        val b = ArrowLayerData(listOf(arrow(GeoPoint(1.0, 2.0), 10f)))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, ArrowLayerData(listOf(arrow(GeoPoint(1.0, 2.0), 11f))))
        assertSame(a, a + emptyList())
        assertEquals(3, (a + listOf(arrow(GeoPoint(0.0, 0.0)), arrow(GeoPoint(0.1, 0.0)))).size)
    }

    @Test
    fun `la capa precalcula mercator y seno y coseno del rumbo`() {
        val layer = ArrowLayerData(listOf(arrow(GeoPoint(0.0, 0.0), bearing = 90f)))
        assertEquals(0.5, layer.unitX[0], 1e-9)
        assertEquals(0.5, layer.unitY[0], 1e-9)
        assertEquals(1f, layer.sinBearing[0], 1e-6f)
        assertEquals(0f, layer.cosBearing[0], 1e-6f)
    }
}
