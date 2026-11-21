package pe.soltelematic.mobile.ui.map.engine.google

import android.graphics.Color as AndroidColor
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntSize
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import pe.soltelematic.mobile.domain.model.GeoPoint
import pe.soltelematic.mobile.ui.map.engine.ARROW_AVOID_UNIT_RADIUS_DP
import pe.soltelematic.mobile.ui.map.engine.ARROW_FLOATS_PER_ARROW
import pe.soltelematic.mobile.ui.map.engine.ARROW_MIN_SPACING_DP
import pe.soltelematic.mobile.ui.map.engine.ArrowLayerData
import pe.soltelematic.mobile.ui.map.engine.ArrowProjection
import pe.soltelematic.mobile.ui.map.engine.fillArrowVertices
import pe.soltelematic.mobile.ui.map.engine.mercatorUnitX
import pe.soltelematic.mobile.ui.map.engine.mercatorUnitY
import pe.soltelematic.mobile.ui.map.engine.nearestArrowIndex

// Flecha oscura con borde claro: legible sobre cualquier color de la línea (azul, verde, naranja, rojo)
// y sobre mapa normal o satélite. El borde es la misma flecha, más grande, dibujada debajo.
private val ARROW_COLOR = AndroidColor.parseColor("#1B1B1B")
private val ARROW_HALO_COLOR = AndroidColor.parseColor("#F2F2F2")
private const val HALO_SCALE = 1.5f

/** Radio de búsqueda de la flecha más cercana a un toque. */
private const val ARROW_TAP_RADIUS_DP = 24f

/**
 * Proyección del mapa en este instante: cámara del SDK + tamaño de la vista + padding que el mapa ya tiene
 * aplicado ([paddingPx]: izquierda, arriba, derecha, abajo; null = sin padding). La misma que usan el
 * dibujo y la búsqueda del toque, para que la flecha tocada sea la que se ve.
 */
internal fun arrowProjectionFor(
    camera: CameraPosition,
    widthPx: Float,
    heightPx: Float,
    paddingPx: IntArray?,
    density: Float
): ArrowProjection = ArrowProjection(
    centerLatDeg = camera.target.latitude,
    centerLngDeg = camera.target.longitude,
    zoom = camera.zoom,
    bearingDeg = camera.bearing,
    widthPx = widthPx,
    heightPx = heightPx,
    paddingLeftPx = paddingPx?.getOrNull(0)?.toFloat() ?: 0f,
    paddingTopPx = paddingPx?.getOrNull(1)?.toFloat() ?: 0f,
    paddingRightPx = paddingPx?.getOrNull(2)?.toFloat() ?: 0f,
    paddingBottomPx = paddingPx?.getOrNull(3)?.toFloat() ?: 0f,
    density = density
)

/**
 * Índice de la flecha tocada en [tap] (punto del mapa que entrega el SDK), o null si ninguna cae dentro de
 * ARROW_TAP_RADIUS_DP. Solo se llama para toques que NO cayeron en un marcador (el SDK entrega los de
 * marcador por otra vía), así que paradas, eventos, A/B y unidades siempre tienen prioridad.
 */
internal fun arrowIndexAtTap(
    layer: ArrowLayerData,
    camera: CameraPosition,
    viewSize: IntSize,
    paddingPx: IntArray?,
    density: Float,
    tap: LatLng
): Int? {
    if (viewSize.width == 0 || viewSize.height == 0) return null
    val projection = arrowProjectionFor(camera, viewSize.width.toFloat(), viewSize.height.toFloat(), paddingPx, density)
    val tapX = projection.screenX(mercatorUnitX(tap.longitude), mercatorUnitY(tap.latitude))
    val tapY = projection.screenY(mercatorUnitX(tap.longitude), mercatorUnitY(tap.latitude))
    return nearestArrowIndex(layer, projection, tapX, tapY, ARROW_TAP_RADIUS_DP * density)
}

/**
 * Igual que [arrowIndexAtTap] pero con el toque ya en px de pantalla (dentro de la vista del mapa). Lo usa el
 * marcador de reproducción de Historial, que consume su toque sin entregar el punto: el motor recuerda dónde
 * fue el último toque y lo reenvía aquí.
 */
internal fun arrowIndexAtScreen(
    layer: ArrowLayerData,
    camera: CameraPosition,
    viewSize: IntSize,
    paddingPx: IntArray?,
    density: Float,
    tapX: Float,
    tapY: Float
): Int? {
    if (viewSize.width == 0 || viewSize.height == 0) return null
    val projection = arrowProjectionFor(camera, viewSize.width.toFloat(), viewSize.height.toFloat(), paddingPx, density)
    return nearestArrowIndex(layer, projection, tapX, tapY, ARROW_TAP_RADIUS_DP * density)
}

/**
 * Capa Canvas con todas las flechas, encima del mapa y SIN capturar toques (el mapa los recibe intactos).
 * Dos llamadas drawVertices por cuadro (borde claro y flecha), sin asignaciones: los FloatArray se reutilizan.
 * Leer cameraPositionState.position dentro del dibujo invalida la capa en cada movimiento de cámara, así
 * que las flechas se recalculan al mover, rotar o hacer zoom.
 *
 * Mide su propio tamaño del DrawScope; [paddingPx] es el padding actual del mapa (ver arrowProjectionFor).
 */
@Composable
internal fun RouteArrowsOverlay(
    layer: ArrowLayerData,
    cameraPositionState: CameraPositionState,
    paddingPx: () -> IntArray?,
    modifier: Modifier = Modifier,
    // Posición de la unidad seleccionada: sin flechas en ARROW_AVOID_UNIT_RADIUS_DP a su alrededor.
    avoidPoint: GeoPoint? = null
) {
    val haloVertices = remember(layer.size) { FloatArray(layer.size * ARROW_FLOATS_PER_ARROW) }
    val arrowVertices = remember(layer.size) { FloatArray(layer.size * ARROW_FLOATS_PER_ARROW) }
    val haloPaint = remember { Paint().apply { color = ARROW_HALO_COLOR; isAntiAlias = true } }
    val arrowPaint = remember { Paint().apply { color = ARROW_COLOR; isAntiAlias = true } }
    Canvas(modifier = modifier.clipToBounds()) {
        val camera = cameraPositionState.position
        val projection = arrowProjectionFor(camera, size.width, size.height, paddingPx(), this.density)
        val dp = this.density
        val spacing = ARROW_MIN_SPACING_DP * dp
        val avoidX = avoidPoint?.let { projection.screenX(it) } ?: Float.NaN
        val avoidY = avoidPoint?.let { projection.screenY(it) } ?: Float.NaN
        val avoidRadius = if (avoidPoint != null) ARROW_AVOID_UNIT_RADIUS_DP * dp else 0f
        val haloCount = fillArrowVertices(
            layer, projection, size.width, size.height, dp, HALO_SCALE, haloVertices,
            minSpacingPx = spacing, avoidX = avoidX, avoidY = avoidY, avoidRadiusPx = avoidRadius
        )
        val arrowCount = fillArrowVertices(
            layer, projection, size.width, size.height, dp, 1f, arrowVertices,
            minSpacingPx = spacing, avoidX = avoidX, avoidY = avoidY, avoidRadiusPx = avoidRadius
        )
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (haloCount > 0) {
                native.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, haloCount, haloVertices, 0, null, 0, null, 0, null, 0, 0, haloPaint)
            }
            if (arrowCount > 0) {
                native.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, arrowCount, arrowVertices, 0, null, 0, null, 0, null, 0, 0, arrowPaint)
            }
        }
    }
}
