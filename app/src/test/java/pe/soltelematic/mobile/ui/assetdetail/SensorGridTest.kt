package pe.soltelematic.mobile.ui.assetdetail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorGridTest {

    @Test
    fun `nueve sensores dan cinco filas y la ultima queda con uno`() {
        val rows = (1..9).toList().toGridRows()
        assertEquals(5, rows.size)
        assertEquals(listOf(9), rows.last())
        assertTrue(rows.dropLast(1).all { it.size == SENSOR_GRID_COLUMNS })
    }

    @Test
    fun `el orden se conserva fila por fila`() {
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), listOf("a", "b", "c", "d").toGridRows())
    }

    @Test
    fun `sin sensores no hay filas`() {
        assertTrue(emptyList<Int>().toGridRows().isEmpty())
    }

    @Test
    fun `un sensor solo ocupa una fila de una tarjeta`() {
        assertEquals(listOf(listOf(1)), listOf(1).toGridRows())
    }
}
