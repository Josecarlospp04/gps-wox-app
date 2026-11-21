package pe.soltelematic.mobile.ui.map.engine

import pe.soltelematic.mobile.domain.model.GeoPoint
import java.time.Instant
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// Flechas de transmisión (Etapa 3): una por cada posición GPS de los tramos en movimiento, dibujadas
// en una capa Canvas sobre el mapa con UNA llamada drawVertices y proyección Mercator calculada aquí
// (la del SDK es una llamada por punto: 4.000 por cuadro tardaban ~8 s, ver tools/debug/perf_arrows.py).
//
// Todo este archivo es lógica pura (sin Android ni Compose) para poder probarla con JUnit; el dibujo
// y la integración con el mapa viven en GoogleMapEngine / GoogleRouteMapEngine / RouteArrowsOverlay.

/**
 * Una transmisión del GPS: dónde, hacia dónde apuntaba la unidad (rumbo en grados, 0 = norte, sentido
 * horario; calculado entre puntos, el historial no lo trae) y cuándo. [speedKph] puede ser null.
 */
data class TransmissionArrow(
    val point: GeoPoint,
    val bearingDeg: Float,
    val time: Instant?,
    val speedKph: Double? = null
)

/**
 * Todas las flechas de una ruta, con lo que el dibujo y la búsqueda necesitan ya precalculado UNA vez
 * (coordenadas Mercator unitarias y seno/coseno del rumbo): por cuadro solo quedan multiplicaciones.
 * Se construye fuera del hilo principal (ver HistoryRoute.toRouteMapData).
 *
 * La igualdad es la de la lista de flechas: así un refresco del recorrido que no cambió nada conserva
 * la instancia y el mapa no vuelve a dibujar.
 */
class ArrowLayerData(val arrows: List<TransmissionArrow>) {
    val size: Int = arrows.size
    val unitX = DoubleArray(size)
    val unitY = DoubleArray(size)
    val cosBearing = FloatArray(size)
    val sinBearing = FloatArray(size)

    init {
        arrows.forEachIndexed { i, arrow ->
            unitX[i] = mercatorUnitX(arrow.point.lng)
            unitY[i] = mercatorUnitY(arrow.point.lat)
            val radians = Math.toRadians(arrow.bearingDeg.toDouble())
            cosBearing[i] = cos(radians).toFloat()
            sinBearing[i] = sin(radians).toFloat()
        }
    }

    /** Las mismas flechas más [extra] al final (puntos en vivo). */
    operator fun plus(extra: List<TransmissionArrow>): ArrowLayerData =
        if (extra.isEmpty()) this else ArrowLayerData(arrows + extra)

    override fun equals(other: Any?): Boolean = this === other || (other is ArrowLayerData && arrows == other.arrows)

    override fun hashCode(): Int = arrows.hashCode()

    companion object {
        val EMPTY = ArrowLayerData(emptyList())
    }
}

/** Longitud -> x en [0, 1] del mapa Mercator (0 = -180°, 1 = +180°). */
fun mercatorUnitX(lngDeg: Double): Double = (lngDeg + 180.0) / 360.0

/** Latitud -> y en [0, 1] del mapa Mercator (0 = norte, crece hacia el sur, como los píxeles). */
fun mercatorUnitY(latDeg: Double): Double {
    // Mismo recorte que usa el SDK: más allá de ~85° Mercator diverge.
    val sinLat = sin(Math.toRadians(latDeg.coerceIn(-85.0511, 85.0511)))
    return 0.5 - ln((1 + sinLat) / (1 - sinLat)) / (4 * PI)
}

/**
 * Proyección de pantalla del mapa de Google para una cámara dada, sin llamar al SDK. Válida con
 * inclinación (tilt) 0: por eso los motores desactivan el gesto de inclinar. Sí admite rotación (bearing).
 *
 * El mundo mide 256·2^zoom dp (por [density] -> px). El objetivo de la cámara se ve en el centro del
 * ÁREA LIBRE, no de la vista: el SDK desplaza el centro con el padding (barra superior, hoja inferior,
 * FABs), así que se pasa aquí en px. Con la hoja abierta el centro baja o sube con ella.
 */
class ArrowProjection(
    centerLatDeg: Double,
    centerLngDeg: Double,
    zoom: Float,
    bearingDeg: Float,
    widthPx: Float,
    heightPx: Float,
    paddingLeftPx: Float = 0f,
    paddingTopPx: Float = 0f,
    paddingRightPx: Float = 0f,
    paddingBottomPx: Float = 0f,
    density: Float
) {
    val worldSizePx: Double = 256.0 * 2.0.pow(zoom.toDouble()) * density
    private val centerWorldX = mercatorUnitX(centerLngDeg) * worldSizePx
    private val centerWorldY = mercatorUnitY(centerLatDeg) * worldSizePx
    private val screenCenterX = paddingLeftPx + (widthPx - paddingLeftPx - paddingRightPx) / 2.0
    private val screenCenterY = paddingTopPx + (heightPx - paddingTopPx - paddingBottomPx) / 2.0
    private val bearingRad = Math.toRadians(bearingDeg.toDouble())
    private val cosBearing = cos(bearingRad)
    private val sinBearing = sin(bearingRad)

    /** Rumbo de la cámara en grados: las flechas se giran restándolo para seguir apuntando al norte real. */
    val bearing: Float = bearingDeg

    /** Coseno/seno del rumbo de la cámara, para girar las flechas sin recalcular trigonometría por flecha. */
    val cameraCos: Float = cosBearing.toFloat()
    val cameraSin: Float = sinBearing.toFloat()

    fun screenX(unitX: Double, unitY: Double): Float {
        val dx = unitX * worldSizePx - centerWorldX
        val dy = unitY * worldSizePx - centerWorldY
        return (screenCenterX + dx * cosBearing + dy * sinBearing).toFloat()
    }

    fun screenY(unitX: Double, unitY: Double): Float {
        val dx = unitX * worldSizePx - centerWorldX
        val dy = unitY * worldSizePx - centerWorldY
        return (screenCenterY - dx * sinBearing + dy * cosBearing).toFloat()
    }

    fun screenX(point: GeoPoint): Float = screenX(mercatorUnitX(point.lng), mercatorUnitY(point.lat))

    fun screenY(point: GeoPoint): Float = screenY(mercatorUnitX(point.lng), mercatorUnitY(point.lat))
}

/**
 * Índice de la flecha más cercana al toque ([tapX], [tapY] en px de pantalla) dentro de [radiusPx], o
 * null si no hay ninguna. Una flecha fuera de la vista nunca gana: un toque solo puede caer sobre lo
 * que se ve.
 */
fun nearestArrowIndex(
    layer: ArrowLayerData,
    projection: ArrowProjection,
    tapX: Float,
    tapY: Float,
    radiusPx: Float
): Int? {
    var best = -1
    var bestDistSq = radiusPx * radiusPx
    for (i in 0 until layer.size) {
        val dx = projection.screenX(layer.unitX[i], layer.unitY[i]) - tapX
        if (dx > radiusPx || dx < -radiusPx) continue
        val dy = projection.screenY(layer.unitX[i], layer.unitY[i]) - tapY
        val distSq = dx * dx + dy * dy
        // Estrictamente menor: con empate gana la flecha más antigua (la de menor índice).
        if (distSq < bestDistSq) {
            bestDistSq = distSq
            best = i
        }
    }
    return if (best >= 0) best else null
}

/** Cada flecha es un triángulo de 3 vértices (x, y) = 6 floats. */
const val ARROW_FLOATS_PER_ARROW = 6

// Geometría base en dp, apuntando al norte: punta adelante, base atrás. Largo 11 dp, ancho 7 dp: más
// alargada que ancha, así la dirección se lee de un vistazo (un triángulo ancho confunde la punta).
private const val TIP_DP = 6.5f
private const val BACK_DP = 4.5f
private const val HALF_WIDTH_DP = 3.5f

// Margen fuera de la vista en el que una flecha aún se genera (su triángulo puede asomar por el borde).
private const val CULL_MARGIN_DP = 12f

/** Separación mínima en pantalla entre flechas DIBUJADAS: más juntas se solapan en una cinta que tapa la línea. */
const val ARROW_MIN_SPACING_DP = 12f

/** Radio alrededor del marcador de la unidad seleccionada donde no se dibujan flechas (para no taparlo). */
const val ARROW_AVOID_UNIT_RADIUS_DP = 20f

// Con cuántas flechas ya aceptadas se compara cada nueva: la ruta es secuencial, así que las vecinas en pantalla
// casi siempre están entre las últimas; una ventana corta evita el O(n^2) y no necesita memoria extra.
private const val SPACING_WINDOW = 16

/**
 * Rellena [out] con los triángulos de las flechas visibles y devuelve cuántos floats se usaron
 * (el vertexCount que espera drawVertices). [scale] agranda el triángulo alrededor de su punto: 1f es
 * la flecha, un valor mayor dibuja el borde claro por debajo. [out] debe tener al menos
 * layer.size * ARROW_FLOATS_PER_ARROW floats. Casi sin asignaciones: se llama en cada cuadro.
 *
 * [minSpacingPx] > 0: una flecha solo se acepta si ninguna de las últimas aceptadas queda a menos de esa
 * distancia en pantalla (recorrido en orden cronológico, la primera de cada racimo gana). La decisión se toma
 * con TODAS las flechas, estén o no en la vista, y depende solo de distancias entre ellas: al desplazar o
 * girar el mapa no cambia qué flechas se dibujan; solo cambia al hacer zoom, y al acercar (las distancias
 * crecen) van apareciendo todas. El borde y la flecha usan los mismos parámetros, así dibujan el mismo conjunto.
 *
 * ([avoidX], [avoidY]) con [avoidRadiusPx] > 0: no se dibujan flechas dentro de ese círculo (el marcador de la
 * unidad seleccionada). Las excluidas cuentan igualmente para la separación, para que sus vecinas no aparezcan de
 * golpe al alejarse el marcador.
 */
fun fillArrowVertices(
    layer: ArrowLayerData,
    projection: ArrowProjection,
    widthPx: Float,
    heightPx: Float,
    density: Float,
    scale: Float,
    out: FloatArray,
    minSpacingPx: Float = 0f,
    avoidX: Float = Float.NaN,
    avoidY: Float = Float.NaN,
    avoidRadiusPx: Float = 0f
): Int {
    val tip = TIP_DP * density * scale
    val back = BACK_DP * density * scale
    val half = HALF_WIDTH_DP * density * scale
    val margin = CULL_MARGIN_DP * density * scale
    val camCos = projection.cameraCos
    val camSin = projection.cameraSin
    var n = 0
    val spacingSq = minSpacingPx * minSpacingPx
    val recent = if (minSpacingPx > 0f) FloatArray(SPACING_WINDOW * 2) else null
    var recentCount = 0
    var recentNext = 0
    val avoidSq = avoidRadiusPx * avoidRadiusPx
    val avoiding = avoidRadiusPx > 0f && !avoidX.isNaN() && !avoidY.isNaN()
    for (i in 0 until layer.size) {
        val x = projection.screenX(layer.unitX[i], layer.unitY[i])
        val y = projection.screenY(layer.unitX[i], layer.unitY[i])
        if (recent != null) {
            var tooClose = false
            val comparable = if (recentCount < SPACING_WINDOW) recentCount else SPACING_WINDOW
            for (k in 0 until comparable) {
                val dx = x - recent[2 * k]
                val dy = y - recent[2 * k + 1]
                if (dx * dx + dy * dy < spacingSq) {
                    tooClose = true
                    break
                }
            }
            if (tooClose) continue
            recent[2 * recentNext] = x
            recent[2 * recentNext + 1] = y
            recentNext = (recentNext + 1) % SPACING_WINDOW
            recentCount++
        }
        if (x < -margin || y < -margin || x > widthPx + margin || y > heightPx + margin) continue
        if (avoiding) {
            val dx = x - avoidX
            val dy = y - avoidY
            if (dx * dx + dy * dy < avoidSq) continue
        }
        // Ángulo de la flecha en pantalla = rumbo de la flecha - rumbo de la cámara (identidades
        // trigonométricas: sin llamar a sin/cos por flecha).
        val cosB = layer.cosBearing[i]
        val sinB = layer.sinBearing[i]
        val cosD = cosB * camCos + sinB * camSin
        val sinD = sinB * camCos - cosB * camSin
        // Vértices locales (x derecha, y abajo): punta (0, -tip), base izquierda (-half, back), derecha (half, back).
        // Giro horario de ángulo d: x' = x·cos d - y·sin d ; y' = x·sin d + y·cos d.
        out[n++] = x + tip * sinD
        out[n++] = y - tip * cosD
        out[n++] = x + (-half * cosD - back * sinD)
        out[n++] = y + (-half * sinD + back * cosD)
        out[n++] = x + (half * cosD - back * sinD)
        out[n++] = y + (half * sinD + back * cosD)
    }
    return n
}

/** Distancia en px entre dos puntos de pantalla; auxiliar de pruebas y de la búsqueda. */
internal fun screenDistance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val dx = x1 - x2
    val dy = y1 - y2
    return sqrt(dx * dx + dy * dy)
}
