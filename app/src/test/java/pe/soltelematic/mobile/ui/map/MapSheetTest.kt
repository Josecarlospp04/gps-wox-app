package pe.soltelematic.mobile.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MapSheetTest {

    private val t0 = Instant.parse("2026-11-20T12:00:00Z")
    private val t1 = Instant.parse("2026-11-20T12:00:07Z")

    // --- Refresco de sensores en el sondeo ---

    @Test
    fun `no se relee si la unidad no reporto nada nuevo`() {
        assertFalse(shouldRefreshSensors(fetchedForLastSeen = t0, currentLastSeen = t0, lastFetchAtMs = 0, nowMs = 60_000))
    }

    @Test
    fun `se relee si hay reporte nuevo y pasaron 30 s`() {
        assertTrue(shouldRefreshSensors(fetchedForLastSeen = t0, currentLastSeen = t1, lastFetchAtMs = 0, nowMs = 30_000))
        assertTrue(shouldRefreshSensors(fetchedForLastSeen = t0, currentLastSeen = t1, lastFetchAtMs = 10_000, nowMs = 95_000))
    }

    @Test
    fun `como maximo una relectura cada 30 s aunque el sondeo traiga datos nuevos`() {
        assertFalse(shouldRefreshSensors(fetchedForLastSeen = t0, currentLastSeen = t1, lastFetchAtMs = 0, nowMs = 29_999))
        // El cambio no se da por visto: el mismo lastSeenAt vuelve a evaluarse en el siguiente sondeo.
        assertTrue(shouldRefreshSensors(fetchedForLastSeen = t0, currentLastSeen = t1, lastFetchAtMs = 0, nowMs = 36_000))
    }

    @Test
    fun `sin lastSeenAt no hay nada que comparar`() {
        assertFalse(shouldRefreshSensors(fetchedForLastSeen = t0, currentLastSeen = null, lastFetchAtMs = 0, nowMs = 60_000))
    }

    @Test
    fun `una unidad sin lectura previa de lastSeenAt se relee al reportar`() {
        assertTrue(shouldRefreshSensors(fetchedForLastSeen = null, currentLastSeen = t1, lastFetchAtMs = 0, nowMs = 60_000))
    }

    // --- Minimizar ---

    @Test
    fun `minimizar solo cambia la vista de la hoja, no la seleccion`() {
        val open = MapUiState(selectedAssetId = 5, focusedAssetId = null, isFollowing = true, focusRequestId = 3)
        val minimized = open.withSheetMinimized(true)
        assertTrue(minimized.isSheetMinimized)
        assertEquals(5, minimized.selectedAssetId)
        assertTrue(minimized.isFollowing)
        assertEquals(3, minimized.focusRequestId)
        assertEquals(open.copy(isSheetMinimized = true), minimized)
        // Y restaurar la deja como estaba.
        assertEquals(open, minimized.withSheetMinimized(false))
    }

    @Test
    fun `sin unidad seleccionada minimizar no hace nada`() {
        val none = MapUiState(selectedAssetId = null)
        assertSame(none, none.withSheetMinimized(true))
    }

    @Test
    fun `repetir el mismo estado conserva la instancia`() {
        val open = MapUiState(selectedAssetId = 5)
        assertSame(open, open.withSheetMinimized(false))
    }

    // --- Gesto de arrastre ---

    @Test
    fun `arrastrar hacia abajo con la hoja desplegada la minimiza`() {
        assertEquals(true, sheetDragResult(dragTotalPx = 120f, thresholdPx = 100f, minimized = false))
        assertEquals(true, sheetDragResult(dragTotalPx = 100f, thresholdPx = 100f, minimized = false))
    }

    @Test
    fun `arrastrar hacia arriba con la hoja minimizada la restaura`() {
        assertEquals(false, sheetDragResult(dragTotalPx = -120f, thresholdPx = 100f, minimized = true))
    }

    @Test
    fun `un arrastre corto o en el sentido que no aplica no cambia nada`() {
        assertNull(sheetDragResult(dragTotalPx = 60f, thresholdPx = 100f, minimized = false))
        assertNull(sheetDragResult(dragTotalPx = -300f, thresholdPx = 100f, minimized = false)) // arriba y ya desplegada
        assertNull(sheetDragResult(dragTotalPx = 300f, thresholdPx = 100f, minimized = true)) // abajo y ya minimizada
        assertNull(sheetDragResult(dragTotalPx = -60f, thresholdPx = 100f, minimized = true))
    }
}
