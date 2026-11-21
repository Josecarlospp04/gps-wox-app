package pe.soltelematic.mobile.data.mapper

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.data.remote.dto.DeviceServiceDto
import pe.soltelematic.mobile.domain.model.ServiceCreateRequest
import pe.soltelematic.mobile.domain.model.ServiceExpirationBy

class DeviceServiceMapperTest {

    @Test
    fun `el servicio conserva lo necesario para editarlo`() {
        val dto = DeviceServiceDto(
            id = 5, name = "Aceite", expirationBy = "odometer", interval = 5000, lastService = "2218",
            triggerEventLeft = 500, renewAfterExpiration = true, expires = "Odómetro Restante (4949)",
            expired = false, description = "Filtro", email = "a@b.pe"
        )
        val service = dto.toDomain()
        assertEquals("odometer", service.expirationBy)
        assertEquals(5000, service.interval)
        assertEquals("2218", service.lastService)
        assertEquals(500, service.triggerEventLeft)
        assertTrue(service.renewAfterExpiration)
        assertEquals("a@b.pe", service.email)
        assertEquals("Odómetro Restante (4949)", service.expiresText)
    }

    @Test
    fun `descripcion y correo vacios pasan a null y la renovacion ausente a falso`() {
        val service = DeviceServiceDto(id = 1, description = "", email = " ").toDomain()
        assertNull(service.description)
        assertNull(service.email)
        assertFalse(service.renewAfterExpiration)
        assertFalse(service.expired)
    }

    @Test
    fun `el cuerpo reenvia renovacion y correo y tipa last_service segun la rama`() {
        val numeric = ServiceCreateRequest(
            name = "Aceite", expirationBy = ServiceExpirationBy.ODOMETER, interval = 5000, lastService = "2218",
            triggerEventLeft = 500, description = null, renewAfterExpiration = true, email = "a@b.pe"
        ).toDto()
        assertEquals(1, numeric.renewAfterExpiration)
        assertEquals("a@b.pe", numeric.email)
        val numericLast = numeric.lastService as JsonPrimitive
        assertFalse(numericLast.isString)
        assertEquals("2218", numericLast.content)

        val days = ServiceCreateRequest(
            name = "Revision", expirationBy = ServiceExpirationBy.DAYS, interval = 365,
            lastService = "2026-09-18 00:00:00", triggerEventLeft = 30, description = "x"
        ).toDto()
        assertEquals(0, days.renewAfterExpiration)
        assertEquals("", days.email)
        assertTrue((days.lastService as JsonPrimitive).isString)
    }
}
