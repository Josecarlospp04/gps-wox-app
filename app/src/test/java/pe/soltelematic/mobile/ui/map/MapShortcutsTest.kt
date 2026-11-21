package pe.soltelematic.mobile.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.domain.model.Asset
import pe.soltelematic.mobile.domain.model.AssetIcon
import pe.soltelematic.mobile.domain.model.AssetStatus
import pe.soltelematic.mobile.domain.model.AssetStatusType
import pe.soltelematic.mobile.domain.model.Ignition

private fun unit(id: Int, name: String?, type: AssetStatusType = AssetStatusType.ONLINE) = Asset(
    id = id,
    groupId = null,
    name = name,
    active = true,
    position = null,
    speedKph = null,
    speedText = null,
    speedUnit = null,
    ignition = Ignition.NO_SENSOR,
    status = AssetStatus(type = type, title = null, colorHex = null),
    icon = AssetIcon(url = null, colorHex = null, courseDegrees = null),
    tail = emptyList(),
    tailColorHex = null,
    lastSeenAt = null,
    lastSeenFormatted = null
)

class MapShortcutsTest {

    // --- Unidad destino ---

    @Test
    fun `sin modo ni seleccion no hay unidad destino`() {
        assertEquals(null, shortcutTargetId(trackedAssetId = null, highlightedAssetId = null))
    }

    @Test
    fun `la unidad resaltada en el mapa es el destino`() {
        assertEquals(7, shortcutTargetId(trackedAssetId = null, highlightedAssetId = 7))
    }

    @Test
    fun `en Ultima ruta manda la unidad del modo`() {
        assertEquals(3, shortcutTargetId(trackedAssetId = 3, highlightedAssetId = null))
        // Si por algún motivo hubiera ambas, el modo gana (en el modo no hay hoja ni foco).
        assertEquals(3, shortcutTargetId(trackedAssetId = 3, highlightedAssetId = 7))
    }

    // --- Resolución del atajo ---

    @Test
    fun `con unidad destino el atajo se ejecuta directo`() {
        assertEquals(
            ShortcutResolution.Run(ShortcutAction.SENSORS, 5),
            resolveShortcut(ShortcutAction.SENSORS, targetId = 5)
        )
        assertEquals(
            ShortcutResolution.Run(ShortcutAction.HISTORY, 5),
            resolveShortcut(ShortcutAction.HISTORY, targetId = 5)
        )
    }

    @Test
    fun `sin unidad destino el atajo abre el selector con su proposito`() {
        assertEquals(
            ShortcutResolution.PickUnit(UnitPickerPurpose.SENSORS),
            resolveShortcut(ShortcutAction.SENSORS, targetId = null)
        )
        assertEquals(
            ShortcutResolution.PickUnit(UnitPickerPurpose.HISTORY),
            resolveShortcut(ShortcutAction.HISTORY, targetId = null)
        )
        assertEquals(
            ShortcutResolution.PickUnit(UnitPickerPurpose.COMMANDS),
            resolveShortcut(ShortcutAction.COMMANDS, targetId = null)
        )
    }

    @Test
    fun `Comandos usa la misma unidad destino que los demas atajos`() {
        assertEquals(
            ShortcutResolution.Run(ShortcutAction.COMMANDS, 4),
            resolveShortcut(ShortcutAction.COMMANDS, targetId = shortcutTargetId(trackedAssetId = null, highlightedAssetId = 4))
        )
        assertEquals(
            ShortcutResolution.Run(ShortcutAction.COMMANDS, 3),
            resolveShortcut(ShortcutAction.COMMANDS, targetId = shortcutTargetId(trackedAssetId = 3, highlightedAssetId = null))
        )
    }

    // --- Lista del selector ---

    @Test
    fun `el selector ordena alfabeticamente ignorando mayusculas y acentos`() {
        val fleet = listOf(unit(1, "beta"), unit(2, "Álvarez"), unit(3, "Zeta"), unit(4, "alfa"))
        assertEquals(listOf("alfa", "Álvarez", "beta", "Zeta"), fleet.pickerUnits("").map { it.name })
    }

    @Test
    fun `el selector filtra por nombre sin distinguir mayusculas`() {
        val fleet = listOf(unit(1, "Camion 01"), unit(2, "Camioneta"), unit(3, "Moto"))
        assertEquals(listOf(1, 2), fleet.pickerUnits("CAMION").map { it.id })
        assertEquals(listOf(3), fleet.pickerUnits("  moto ").map { it.id })
        assertTrue(fleet.pickerUnits("xyz").isEmpty())
    }

    @Test
    fun `el selector muestra toda la flota sin importar el estado`() {
        val fleet = listOf(
            unit(1, "A", AssetStatusType.OFFLINE),
            unit(2, "B", AssetStatusType.BLOCKED),
            unit(3, "C", AssetStatusType.ONLINE)
        )
        assertEquals(3, fleet.pickerUnits("").size)
    }

    @Test
    fun `una unidad sin nombre no rompe el orden ni la busqueda`() {
        val fleet = listOf(unit(1, null), unit(2, "Zeta"))
        assertEquals(listOf(1, 2), fleet.pickerUnits("").map { it.id })
        assertEquals(listOf(2), fleet.pickerUnits("zet").map { it.id })
    }

    // --- Refresco manual ---

    @Test
    fun `un refresco solo arranca si no hay otro en curso`() {
        assertTrue(MapUiState(isRefreshing = false).canStartRefresh())
        assertFalse(MapUiState(isRefreshing = true).canStartRefresh())
    }

    @Test
    fun `el indicador de carga queda visible el tiempo minimo`() {
        assertEquals(MIN_REFRESH_SPINNER_MS, refreshSpinnerRemainingMs(startedAtMs = 1_000, nowMs = 1_000))
        assertEquals(400L, refreshSpinnerRemainingMs(startedAtMs = 1_000, nowMs = 1_200, minMs = 600))
        // Respuesta lenta: ya pasó el mínimo, no se espera más.
        assertEquals(0L, refreshSpinnerRemainingMs(startedAtMs = 1_000, nowMs = 5_000))
        // Reloj que retrocede (no debería): nunca más que el mínimo.
        assertEquals(MIN_REFRESH_SPINNER_MS, refreshSpinnerRemainingMs(startedAtMs = 2_000, nowMs = 1_000))
    }
}
