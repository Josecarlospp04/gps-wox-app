package pe.soltelematic.mobile.ui.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServicesSelectionTest {

    @Test
    fun `al principio no hay unidad elegida`() {
        val selection = ServicesSelection()
        assertNull(selection.selectedAssetId.value)
        assertNull(selection.resolve(listOf(1, 2, 3)))
    }

    @Test
    fun `la ultima unidad elegida se recuerda`() {
        val selection = ServicesSelection()
        selection.select(2)
        assertEquals(2, selection.selectedAssetId.value)
        assertEquals(2, selection.resolve(listOf(1, 2, 3)))
        selection.select(3)
        assertEquals(3, selection.resolve(listOf(1, 2, 3)))
    }

    @Test
    fun `si la unidad ya no esta en la flota vuelve a pedirse`() {
        val selection = ServicesSelection()
        selection.select(9)
        assertNull(selection.resolve(listOf(1, 2, 3)))
        assertNull(selection.resolve(emptyList()))
    }

    @Test
    fun `se puede quitar la seleccion`() {
        val selection = ServicesSelection()
        selection.select(1)
        selection.select(null)
        assertNull(selection.resolve(listOf(1)))
    }
}
