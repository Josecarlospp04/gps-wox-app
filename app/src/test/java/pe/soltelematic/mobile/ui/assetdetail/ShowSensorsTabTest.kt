package pe.soltelematic.mobile.ui.assetdetail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowSensorsTabTest {

    @Test
    fun `con sensores la pestana siempre se muestra`() {
        assertTrue(showSensorsTab(hasSensors = true, sensorsRequested = false))
        assertTrue(showSensorsTab(hasSensors = true, sensorsRequested = true))
    }

    @Test
    fun `sin sensores y sin pedirla no hay pestana vacia`() {
        assertFalse(showSensorsTab(hasSensors = false, sensorsRequested = false))
    }

    @Test
    fun `el atajo Sensores muestra la pestana aunque la unidad no tenga sensores`() {
        assertTrue(showSensorsTab(hasSensors = false, sensorsRequested = true))
    }
}
