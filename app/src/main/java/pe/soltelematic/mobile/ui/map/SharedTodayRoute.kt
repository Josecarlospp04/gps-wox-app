package pe.soltelematic.mobile.ui.map

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pe.soltelematic.mobile.core.result.ApiResult
import pe.soltelematic.mobile.domain.model.HistoryRoute

/** Cuánto vale una respuesta ya recibida para quien pregunte justo después (el otro consumidor de la selección). */
const val SHARED_TODAY_ROUTE_TTL_MS = 3_000L

/**
 * Una sola llamada a `history` (00:00 a ahora) para quienes la piden a la vez al seleccionar una unidad:
 * las estadísticas de la hoja (HistoryRoute.periodStats, exactamente las mismas que devolvía getTodayStats)
 * y la cola del día (las posiciones). Antes eran dos peticiones idénticas casi simultáneas.
 *
 * El Mutex serializa: quien llega mientras otro está pidiendo espera su respuesta y la comparte; quien llega
 * poco después la recibe de la caché (TTL [ttlMs]). Solo se cachean los éxitos -- un error no se reparte, el
 * otro consumidor reintenta --, y la caché es de UNA unidad (la última): otra unidad la sustituye. Pasado el
 * TTL (p. ej. la resincronización de 90 s o el botón Actualizar) siempre se vuelve a pedir.
 */
class SharedTodayRoute(
    private val ttlMs: Long = SHARED_TODAY_ROUTE_TTL_MS,
    private val now: () -> Long,
    private val fetch: suspend (assetId: Int) -> ApiResult<HistoryRoute>
) {
    private val mutex = Mutex()
    private var cachedId: Int? = null
    private var cachedAtMs = 0L
    private var cached: ApiResult<HistoryRoute>? = null

    suspend fun get(assetId: Int): ApiResult<HistoryRoute> = mutex.withLock {
        val hit = cached
        if (hit != null && cachedId == assetId && now() - cachedAtMs < ttlMs) return@withLock hit
        val result = fetch(assetId)
        if (result is ApiResult.Success) {
            cachedId = assetId
            cachedAtMs = now()
            cached = result
        } else {
            cached = null
        }
        result
    }
}
