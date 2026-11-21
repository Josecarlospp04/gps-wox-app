package pe.soltelematic.mobile.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class DestinationsTest {

    @Test
    fun `la ficha sin argumento tab usa la ruta de siempre`() {
        assertEquals("asset/12", Destination.AssetDetail.createRoute(12))
    }

    @Test
    fun `la ficha puede abrirse directo en la pestana Sensores`() {
        assertEquals(
            "asset/12?tab=sensors",
            Destination.AssetDetail.createRoute(12, ASSET_DETAIL_TAB_SENSORS)
        )
    }

    @Test
    fun `el patron de ruta declara tab como argumento opcional`() {
        assertEquals("asset/{assetId}?tab={tab}", Destination.AssetDetail.route)
    }

    @Test
    fun `el historial conserva su ruta`() {
        // La ficha con ?tab no debe confundirse con asset/{id}/history.
        assertEquals("asset/12/history", Destination.History.createRoute(12))
    }
}
