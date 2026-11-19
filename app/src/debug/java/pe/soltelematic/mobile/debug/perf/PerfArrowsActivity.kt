package pe.soltelematic.mobile.debug.perf

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.os.Bundle
import android.os.Debug
import android.util.Log
import android.view.Choreographer
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapEffect
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.delay
import pe.soltelematic.mobile.BuildConfig
import pe.soltelematic.mobile.domain.model.GeoPoint
import pe.soltelematic.mobile.domain.model.HistoryPosition
import pe.soltelematic.mobile.domain.model.SpeedRanges
import pe.soltelematic.mobile.ui.history.HistoryPlaybackPoint
import pe.soltelematic.mobile.ui.history.toBearings
import pe.soltelematic.mobile.ui.map.engine.RoutePoint
import pe.soltelematic.mobile.ui.map.engine.RoutePolyline
import pe.soltelematic.mobile.ui.map.engine.google.toRenderablePolylineRuns
import java.time.Instant
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val TAG = "PerfArrows"

/**
 * SOLO DEBUG. Prueba de rendimiento de "una flecha por transmisión" con una ruta sintética.
 * Lanzar por adb (ver tools/debug/perf_arrows.py), extras:
 *  - mode: baseline (solo línea) | markers (plan A: Marker plano rotado, solo visibles) |
 *          canvas (plan B: capa Canvas sobre el mapa)
 *  - zoom: low (toda la ruta en pantalla = todas las flechas visibles) | high (zoom 17)
 *  - count: puntos de la ruta (por defecto 4000)
 *
 * No toca el mapa real de la app: tiene su propio GoogleMap. Dibuja la línea igual que producción
 * (toRenderablePolylineRuns) para que baseline vs. flechas compare solo el coste de las flechas.
 * Cada línea de log empieza por PERF_ y la lee el script.
 */
class PerfArrowsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(BuildConfig.DEBUG) { "PerfArrowsActivity solo debe usarse en builds de debug" }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val mode = intent.getStringExtra("mode") ?: "markers"
        val zoom = intent.getStringExtra("zoom") ?: "low"
        val count = intent.getIntExtra("count", 4000)
        setContent { MaterialTheme { PerfScreen(mode, zoom, count) } }
    }
}

private class SyntheticRoute(val points: List<LatLng>, val bearings: List<Float>, val speeds: List<Double>) {
    val bounds: LatLngBounds = LatLngBounds.builder().also { b -> points.forEach(b::include) }.build()
}

// Paseo aleatorio acotado (~13 km de lado) con semilla fija: mismas posiciones entre corridas.
// Se parte en tramos de 500 puntos, como varios viajes del día, y el rumbo sale de toBearings()
// (el mismo cálculo que usaría la app, ver decisión "rumbo calculado").
private fun buildRoute(count: Int): SyntheticRoute {
    val random = Random(1337L)
    var lat = -12.0464
    var lng = -77.0428
    var heading = random.nextDouble(0.0, 360.0)
    val limit = 0.06
    val now = Instant.now()
    val positions = ArrayList<HistoryPlaybackPoint>(count)
    val speeds = ArrayList<Double>(count)
    repeat(count) { i ->
        heading += random.nextDouble(-12.0, 12.0)
        val stepMeters = random.nextDouble(15.0, 40.0)
        val rad = Math.toRadians(heading)
        lat += stepMeters * cos(rad) / 111_320.0
        lng += stepMeters * sin(rad) / (111_320.0 * cos(Math.toRadians(lat)))
        if (kotlin.math.abs(lat - -12.0464) > limit || kotlin.math.abs(lng - -77.0428) > limit) heading += 180.0
        val speed = random.nextDouble(0.0, 90.0)
        speeds += speed
        positions += HistoryPlaybackPoint(
            legIndex = i / 500,
            position = HistoryPosition(GeoPoint(lat, lng), now.plusSeconds(i * 10L), speed.toInt().toString(), "#0000FF")
        )
    }
    val t0 = System.nanoTime()
    val bearings = positions.toBearings()
    Log.i(TAG, "PERF_BEARINGS ms=${(System.nanoTime() - t0) / 1e6}")
    return SyntheticRoute(positions.map { LatLng(it.position.point.lat, it.position.point.lng) }, bearings, speeds)
}

/** Flecha apuntando al norte (rotation = rumbo), en blanco con borde para verse sobre cualquier fondo. */
private fun buildArrowBitmap(sizePx: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val s = sizePx.toFloat()
    val path = AndroidPath().apply {
        moveTo(s / 2, s * 0.08f)
        lineTo(s * 0.88f, s * 0.92f)
        lineTo(s / 2, s * 0.68f)
        lineTo(s * 0.12f, s * 0.92f)
        close()
    }
    canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.parseColor("#E65100"); style = Paint.Style.FILL })
    canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.WHITE; style = Paint.Style.STROKE; strokeWidth = s * 0.06f })
    return bitmap
}

private fun memoryKb(): Int = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss

private fun percentile(sorted: List<Double>, p: Double): Double =
    if (sorted.isEmpty()) 0.0 else sorted[((sorted.size - 1) * p).toInt().coerceIn(0, sorted.size - 1)]

@Composable
private fun PerfScreen(mode: String, zoom: String, count: Int) {
    val route = remember(count) { buildRoute(count) }
    val density = LocalDensity.current
    val cameraState = rememberCameraPositionState()
    var mapLoaded by remember { mutableStateOf(false) }
    var showRoute by remember { mutableStateOf(false) }
    var showCanvasArrows by remember { mutableStateOf(false) }
    var googleMap by remember { mutableStateOf<GoogleMap?>(null) }
    val arrowSizePx = with(density) { 24.dp.roundToPx() }
    val arrowIcon = remember { arrayOfNulls<BitmapDescriptor>(1) }
    val polylineRuns = remember(route) {
        route.points.mapIndexed { i, p -> RoutePoint(GeoPoint(p.latitude, p.longitude), route.speeds[i]) }
            .let { listOf(RoutePolyline(0, it)) }
            .toRenderablePolylineRuns(SpeedRanges.DEFAULT)
    }
    val live = remember { HashMap<Int, Marker>() }
    var oomCount by remember { mutableStateOf(0) }

    // Solo los puntos dentro de la vista (+50 % de margen), diferenciando contra lo ya colocado.
    fun recompute(map: GoogleMap, camera: CameraPositionState) {
        val region = camera.projection?.visibleRegion?.latLngBounds ?: return
        val dLat = (region.northeast.latitude - region.southwest.latitude) * 0.5
        val dLng = (region.northeast.longitude - region.southwest.longitude) * 0.5
        val south = region.southwest.latitude - dLat
        val north = region.northeast.latitude + dLat
        val west = region.southwest.longitude - dLng
        val east = region.northeast.longitude + dLng
        val wanted = HashSet<Int>()
        route.points.forEachIndexed { i, p ->
            if (p.latitude in south..north && p.longitude in west..east) wanted += i
        }
        val iterator = live.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in wanted) { entry.value.remove(); iterator.remove() }
        }
        val icon = arrowIcon[0] ?: BitmapDescriptorFactory.fromBitmap(buildArrowBitmap(arrowSizePx)).also { arrowIcon[0] = it }
        for (i in wanted) {
            if (i in live) continue
            try {
                map.addMarker(
                    MarkerOptions().position(route.points[i]).icon(icon).anchor(0.5f, 0.5f)
                        .flat(true).rotation(route.bearings[i]).zIndex(2f)
                )?.let { it.tag = i; live[i] = it }
            } catch (e: OutOfMemoryError) {
                oomCount++
                Log.e(TAG, "PERF_OOM addMarker en índice $i", e)
                return
            }
        }
    }

    LaunchedEffect(mapLoaded, googleMap) {
        val map = googleMap
        if (!mapLoaded || map == null) return@LaunchedEffect
        Log.i(TAG, "PERF_CONFIG mode=$mode zoom=$zoom count=$count")
        Log.i(TAG, "PERF_MAP_LOADED pss_kb=${memoryKb()}")
        delay(2500) // el script toma meminfo "antes" aquí
        cameraState.move(
            if (zoom == "high") CameraUpdateFactory.newLatLngZoom(route.points.first(), 17f)
            else CameraUpdateFactory.newLatLngBounds(route.bounds, 48)
        )
        delay(500)

        // Colocación inicial: desde pedir la ruta+flechas hasta 2 cuadros después.
        val placementStart = System.nanoTime()
        showRoute = true
        when (mode) {
            "markers" -> recompute(map, cameraState)
            "canvas" -> showCanvasArrows = true
        }
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        Log.i(TAG, "PERF_PLACEMENT ms=${(System.nanoTime() - placementStart) / 1e6} markers=${live.size} oom=$oomCount")
        delay(1500)

        // Movimiento: 8 ráfagas de 60 cuadros (pan/zoom por cuadro) con pausa; al final de cada
        // ráfaga se recalculan las flechas, como haría el listener de camera idle con debounce.
        val intervals = ArrayList<Double>()
        var last = 0L
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (last != 0L) intervals += (frameTimeNanos - last) / 1e6
                last = frameTimeNanos
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        Log.i(TAG, "PERF_MOTION_START")
        Choreographer.getInstance().postFrameCallback(callback)
        val gestures = listOf("px" to 8f, "py" to 8f, "zin" to 0.015f, "nx" to -8f, "ny" to -8f, "zout" to -0.015f, "px" to 8f, "nx" to -8f)
        val recomputeCosts = ArrayList<Double>()
        for ((kind, amount) in gestures) {
            repeat(60) {
                androidx.compose.runtime.withFrameNanos { }
                cameraState.move(
                    when (kind) {
                        "px", "nx" -> CameraUpdateFactory.scrollBy(amount, 0f)
                        "py", "ny" -> CameraUpdateFactory.scrollBy(0f, amount)
                        else -> CameraUpdateFactory.zoomBy(amount)
                    }
                )
            }
            delay(300)
            if (mode == "markers") {
                val t = System.nanoTime()
                recompute(map, cameraState)
                recomputeCosts += (System.nanoTime() - t) / 1e6
            }
        }
        Choreographer.getInstance().removeFrameCallback(callback)
        val sorted = intervals.sorted()
        // Los intervalos incluyen las pausas de 300 ms entre ráfagas: se descartan (> 100 ms) para
        // medir solo cuadros de movimiento; la cuenta de descartados se informa aparte.
        val motion = sorted.filter { it <= 100.0 }
        Log.i(
            TAG,
            "PERF_MOTION_END frames=${motion.size} p50=${"%.1f".format(percentile(motion, 0.5))} " +
                "p90=${"%.1f".format(percentile(motion, 0.9))} p99=${"%.1f".format(percentile(motion, 0.99))} " +
                "max=${"%.1f".format(motion.maxOrNull() ?: 0.0)} over32=${motion.count { it > 32.0 }} " +
                "stalls_over100=${sorted.count { it > 100.0 }} " +
                "recompute_ms_max=${"%.1f".format(recomputeCosts.maxOrNull() ?: 0.0)} " +
                "recompute_ms_avg=${"%.1f".format(if (recomputeCosts.isEmpty()) 0.0 else recomputeCosts.average())} " +
                "markers=${live.size} oom=$oomCount pss_kb=${memoryKb()}"
        )
        Log.i(TAG, "PERF_DONE")
    }

    Box(Modifier.fillMaxSize()) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraState,
            onMapLoaded = { mapLoaded = true }
        ) {
            MapEffect(Unit) { map -> googleMap = map }
            if (showRoute) {
                polylineRuns.forEach { (_, points) ->
                    if (points.size >= 2) Polyline(points = points, color = Color(0xFF1565C0), width = 8f)
                }
            }
        }
        if (mode == "canvas" && showCanvasArrows) {
            val arrow = remember {
                Path().apply {
                    moveTo(0f, -12f); lineTo(10f, 12f); lineTo(0f, 6f); lineTo(-10f, 12f); close()
                }
            }
            // Leer cameraState.position dentro del draw invalida la capa en cada movimiento de cámara.
            Canvas(Modifier.fillMaxSize()) {
                cameraState.position
                val projection = cameraState.projection ?: return@Canvas
                route.points.forEachIndexed { i, p ->
                    val screen = projection.toScreenLocation(p)
                    if (screen.x < -24 || screen.y < -24 || screen.x > size.width + 24 || screen.y > size.height + 24) return@forEachIndexed
                    translate(screen.x.toFloat(), screen.y.toFloat()) {
                        rotate(route.bearings[i], pivot = Offset.Zero) { drawPath(arrow, Color(0xFFE65100)) }
                    }
                }
            }
        }
    }
}
