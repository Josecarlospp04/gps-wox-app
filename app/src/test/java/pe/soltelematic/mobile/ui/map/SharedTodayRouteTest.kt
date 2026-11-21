package pe.soltelematic.mobile.ui.map

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.core.result.ApiError
import pe.soltelematic.mobile.core.result.ApiResult
import pe.soltelematic.mobile.domain.model.HistoryRoute
import pe.soltelematic.mobile.domain.model.UnitStat
import java.util.concurrent.atomic.AtomicInteger

private fun routeWithStats(vararg values: String) = HistoryRoute(
    periodStats = values.mapIndexed { i, v -> UnitStat(key = "k$i", title = "t$i", value = v) },
    legs = emptyList()
)

class SharedTodayRouteTest {

    private class Harness(var clock: Long = 0L, val results: MutableMap<Int, ApiResult<HistoryRoute>> = mutableMapOf()) {
        val calls = AtomicInteger(0)
        val shared = SharedTodayRoute(
            ttlMs = 3_000L,
            now = { clock },
            fetch = { id ->
                calls.incrementAndGet()
                delay(20) // la petición tarda: las dos peticiones de la selección se solapan
                results[id] ?: ApiResult.Success(routeWithStats("ruta-$id"))
            }
        )
    }

    @Test
    fun `dos consumidores a la vez comparten una sola peticion`() = runBlocking {
        val h = Harness()
        val (a, b) = listOf(async { h.shared.get(1) }, async { h.shared.get(1) }).awaitAll()
        assertEquals(1, h.calls.get())
        assertSame(a, b)
    }

    @Test
    fun `el segundo consumidor tarde pero dentro del TTL recibe la misma respuesta`() = runBlocking {
        val h = Harness()
        val first = h.shared.get(1)
        h.clock = 2_999
        val second = h.shared.get(1)
        assertEquals(1, h.calls.get())
        assertSame(first, second)
    }

    @Test
    fun `pasado el TTL se vuelve a pedir`() = runBlocking {
        val h = Harness()
        h.shared.get(1)
        h.clock = 3_000
        h.shared.get(1)
        assertEquals(2, h.calls.get())
    }

    @Test
    fun `otra unidad no recibe la respuesta de la anterior`() = runBlocking {
        val h = Harness()
        h.shared.get(1)
        h.shared.get(2)
        assertEquals(2, h.calls.get())
        // La caché es de una sola unidad: volver a la primera pide de nuevo.
        h.shared.get(1)
        assertEquals(3, h.calls.get())
    }

    @Test
    fun `un error no se reparte, el siguiente consumidor reintenta`() = runBlocking {
        val h = Harness(results = mutableMapOf(1 to ApiResult.Error(ApiError.NoConnection)))
        val failed = h.shared.get(1)
        assertTrue(failed is ApiResult.Error)
        h.results[1] = ApiResult.Success(routeWithStats("ok"))
        val retried = h.shared.get(1)
        assertEquals(2, h.calls.get())
        assertTrue(retried is ApiResult.Success)
    }

    @Test
    fun `las estadisticas de la hoja son las de la ruta compartida`() = runBlocking {
        val h = Harness(results = mutableMapOf(7 to ApiResult.Success(routeWithStats("44.58 Km", "47 min"))))
        val stats = (h.shared.get(7) as ApiResult.Success).data.periodStats
        assertEquals(listOf("44.58 Km", "47 min"), stats.map { it.value })
    }
}
