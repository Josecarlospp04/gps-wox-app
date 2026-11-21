package pe.soltelematic.mobile.ui.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.domain.model.AssetStatusType
import pe.soltelematic.mobile.domain.model.CommandAttribute
import pe.soltelematic.mobile.domain.model.CommandFieldType
import pe.soltelematic.mobile.domain.model.DeviceCommand
import java.time.Instant

private fun dataAttr(default: String?) = CommandAttribute(
    name = "data", title = "Mensaje", fieldType = CommandFieldType.TEXT, defaultValue = default,
    description = null, required = false, options = emptyList(), maxValue = null
)

private fun template(id: Int, title: String, data: String?) =
    DeviceCommand(type = "template_$id", title = title, attributes = listOf(dataAttr(data)))

private fun protocol(type: String, title: String = type) = DeviceCommand(type = type, title = title, attributes = emptyList())

private val NOW: Instant = Instant.parse("2026-11-21T17:00:00Z")
private fun target(moving: Boolean, lastReport: Instant? = NOW) = CommandTarget("ABC-123", moving, lastReport)

class CommandPolicyTest {

    // --- Filtro: solo plantillas ---

    @Test
    fun `solo se muestran las plantillas de la plataforma`() {
        val all = listOf(
            protocol("engineStop", "Detener motor"),
            template(1, "Apagado de motor(Plantilla GPRS)", "setdigout 1"),
            protocol("custom", "Comando personalizado"),
            protocol("serial", "Serial"),
            protocol("requestPhoto"),
            protocol("requestVideo"),
            template(2, "Reanudar motor(Plantilla GPRS)", "setdigout 0"),
            protocol("engineResume")
        )
        assertEquals(listOf("template_1", "template_2"), all.templatesOnly().map { it.type })
    }

    @Test
    fun `sin plantillas la lista queda vacia`() {
        assertTrue(listOf(protocol("engineStop"), protocol("custom")).templatesOnly().isEmpty())
        assertTrue(emptyList<DeviceCommand>().templatesOnly().isEmpty())
    }

    @Test
    fun `un type que solo contiene template_ pero no empieza por el no es plantilla`() {
        assertFalse(protocol("my_template_1").isPlatformTemplate())
        assertTrue(protocol("template_15").isPlatformTemplate())
    }

    // --- data no editable ---

    @Test
    fun `el cuerpo de la plantilla es su data tal cual esta en la plataforma`() {
        val command = template(1, "Apagado", "setdigout 1")
        assertEquals("setdigout 1", command.templateData())
        assertEquals(mapOf("data" to "setdigout 1"), command.templateAttributes())
    }

    @Test
    fun `una plantilla sin data envia vacio y no inventa nada`() {
        assertNull(protocol("template_9").templateData())
        assertEquals(mapOf("data" to ""), template(9, "X", null).templateAttributes())
    }

    // --- Clasificacion ---

    @Test
    fun `los titulos con apag, bloque, corte o stop son bloqueo`() {
        listOf("Apagado de motor", "Bloquear motor", "Corte de combustible", "Engine STOP").forEach {
            assertEquals(it, CommandKind.LOCK, classifyCommand(template(1, it, null)))
        }
    }

    @Test
    fun `los titulos con reanud, desbloque o activ son desbloqueo`() {
        listOf("Reanudar motor", "Desbloquear motor", "Activar motor").forEach {
            assertEquals(it, CommandKind.UNLOCK, classifyCommand(template(1, it, null)))
        }
    }

    @Test
    fun `desbloquear no se confunde con bloquear aunque contenga bloque`() {
        assertEquals(CommandKind.UNLOCK, classifyCommand(template(1, "Desbloqueo del motor", null)))
        assertEquals(CommandKind.UNLOCK, classifyCommand(template(1, "DESBLOQUEAR", null)))
    }

    @Test
    fun `no distingue mayusculas ni tildes`() {
        assertEquals(CommandKind.LOCK, classifyCommand(template(1, "APAGÁ el MOTOR", null)))
        assertEquals(CommandKind.LOCK, classifyCommand(template(1, "Cortè", null)))
        assertEquals(CommandKind.UNLOCK, classifyCommand(template(1, "REANUDÁ", null)))
    }

    @Test
    fun `el data setdigout decide aunque el titulo no diga nada`() {
        assertEquals(CommandKind.LOCK, classifyCommand(template(1, "Comando 7", "setdigout 1")))
        assertEquals(CommandKind.LOCK, classifyCommand(template(1, "Comando 7", "  SETDIGOUT   1 ")))
        assertEquals(CommandKind.UNLOCK, classifyCommand(template(1, "Comando 8", "setdigout 0")))
    }

    @Test
    fun `ante senales contradictorias gana el bloqueo, la opcion mas restrictiva`() {
        assertEquals(CommandKind.LOCK, classifyCommand(template(1, "Reanudar motor", "setdigout 1")))
        assertEquals(CommandKind.LOCK, classifyCommand(template(1, "Apagado", "setdigout 0")))
    }

    @Test
    fun `el resto es otro`() {
        assertEquals(CommandKind.OTHER, classifyCommand(template(1, "Pedir version", "getver")))
        assertEquals(CommandKind.OTHER, classifyCommand(template(1, "Reiniciar equipo", null)))
    }

    // --- Movimiento y bloqueo ---

    @Test
    fun `en movimiento es estado ONLINE o velocidad mayor que cero`() {
        assertTrue(isUnitMoving(AssetStatusType.ONLINE, 0.0))
        assertTrue(isUnitMoving(AssetStatusType.ONLINE, null))
        assertTrue(isUnitMoving(AssetStatusType.ACK, 3.0))
        assertTrue(isUnitMoving(AssetStatusType.OFFLINE, 0.1))
        assertFalse(isUnitMoving(AssetStatusType.ACK, 0.0))
        assertFalse(isUnitMoving(AssetStatusType.ENGINE, null))
        assertFalse(isUnitMoving(AssetStatusType.OFFLINE, 0.0))
    }

    @Test
    fun `bloquear en movimiento esta bloqueado, desbloquear y el resto siempre se permiten`() {
        assertTrue(isCommandBlocked(CommandKind.LOCK, target(moving = true)))
        assertFalse(isCommandBlocked(CommandKind.LOCK, target(moving = false)))
        assertFalse(isCommandBlocked(CommandKind.UNLOCK, target(moving = true)))
        assertFalse(isCommandBlocked(CommandKind.UNLOCK, target(moving = false)))
        assertFalse(isCommandBlocked(CommandKind.OTHER, target(moving = true)))
    }

    // --- Reporte antiguo ---

    @Test
    fun `un reporte de mas de 10 minutos avisa con los minutos transcurridos`() {
        assertEquals(37L, staleReportMinutes(NOW.minusSeconds(37 * 60), NOW))
        assertEquals(11L, staleReportMinutes(NOW.minusSeconds(11 * 60 + 30), NOW))
    }

    @Test
    fun `un reporte de 10 minutos o menos no avisa`() {
        assertNull(staleReportMinutes(NOW.minusSeconds(10 * 60), NOW))
        assertNull(staleReportMinutes(NOW.minusSeconds(60), NOW))
        assertNull(staleReportMinutes(NOW.plusSeconds(30), NOW))
    }

    @Test
    fun `sin fecha de ultimo reporte no hay cifra que mostrar`() {
        assertNull(staleReportMinutes(null, NOW))
    }

    @Test
    fun `el tiempo transcurrido se escribe legible`() {
        assertEquals("37 min", formatElapsed(37))
        assertEquals("119 min", formatElapsed(119))
        assertEquals("3 h 05 min", formatElapsed(185))
        assertEquals("2 d", formatElapsed(3 * 24 * 60 - 1))
    }
}
