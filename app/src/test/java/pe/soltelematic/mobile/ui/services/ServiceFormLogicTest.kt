package pe.soltelematic.mobile.ui.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.soltelematic.mobile.domain.model.DeviceService
import pe.soltelematic.mobile.domain.model.ServiceExpirationBy
import java.time.LocalDate
import java.time.ZoneId

private val LIMA: ZoneId = ZoneId.of("America/Lima")

private fun validForm() = ServiceFormState(
    name = "Cambio de aceite",
    expirationBy = ServiceExpirationBy.ODOMETER,
    intervalInput = "5000",
    lastServiceInput = "2218",
    triggerEventLeftInput = "500"
)

private fun service(
    by: String? = ServiceExpirationBy.ODOMETER,
    lastService: String? = "2218",
    interval: Int? = 5000,
    trigger: Int? = 500
) = DeviceService(
    id = 7,
    name = "Cambio de aceite",
    expiresText = "Odómetro Restante (4949)",
    expired = false,
    description = "Filtro y aceite",
    expirationBy = by,
    interval = interval,
    lastService = lastService,
    triggerEventLeft = trigger,
    renewAfterExpiration = true,
    email = "taller@ejemplo.pe"
)

class ServiceFormLogicTest {

    // --- Validacion ---

    @Test
    fun `un formulario completo es valido`() {
        assertTrue(validForm().isFormValid())
    }

    @Test
    fun `faltan nombre, intervalo o aviso y el formulario no es valido`() {
        assertFalse(validForm().copy(name = "  ").isFormValid())
        assertFalse(validForm().copy(intervalInput = "").isFormValid())
        assertFalse(validForm().copy(intervalInput = "0").isFormValid())
        assertFalse(validForm().copy(triggerEventLeftInput = "").isFormValid())
        assertFalse(validForm().copy(triggerEventLeftInput = "0").isFormValid())
    }

    @Test
    fun `el aviso debe ser menor que el intervalo`() {
        assertFalse(validForm().copy(intervalInput = "500", triggerEventLeftInput = "500").isFormValid())
        assertFalse(validForm().copy(intervalInput = "500", triggerEventLeftInput = "600").isFormValid())
        assertTrue(validForm().copy(intervalInput = "500", triggerEventLeftInput = "499").isFormValid())
    }

    @Test
    fun `el ultimo servicio numerico es obligatorio salvo en la rama de dias`() {
        assertFalse(validForm().copy(lastServiceInput = "").isFormValid())
        assertTrue(validForm().copy(expirationBy = ServiceExpirationBy.DAYS, lastServiceInput = "").isFormValid())
    }

    // --- Cuerpo de la peticion ---

    @Test
    fun `la rama numerica envia el ultimo servicio tal cual y limpia nombre y descripcion`() {
        val request = validForm().copy(name = "  Aceite  ", description = "   ").toRequest()!!
        assertEquals("Aceite", request.name)
        assertEquals("2218", request.lastService)
        assertEquals(5000, request.interval)
        assertEquals(500, request.triggerEventLeft)
        assertNull(request.description)
    }

    @Test
    fun `la rama de dias envia medianoche LOCAL de la fecha elegida, sin convertir a UTC`() {
        val request = validForm().copy(
            expirationBy = ServiceExpirationBy.DAYS,
            lastServiceDate = LocalDate.of(2026, 9, 18)
        ).toRequest()!!
        assertEquals("2026-09-18 00:00:00", request.lastService)
    }

    @Test
    fun `un intervalo o aviso no numericos no generan peticion`() {
        assertNull(validForm().copy(intervalInput = "abc").toRequest())
        assertNull(validForm().copy(triggerEventLeftInput = "").toRequest())
    }

    @Test
    fun `una alta no arrastra renovacion ni correo`() {
        val request = validForm().toRequest()!!
        assertFalse(request.renewAfterExpiration)
        assertEquals("", request.email)
    }

    // --- Edicion: prellenado ---

    @Test
    fun `editar prellena el formulario con los valores del servicio`() {
        val form = service().toFormState(LIMA)
        assertEquals(7, form.editingServiceId)
        assertTrue(form.isEditing)
        assertEquals("Cambio de aceite", form.name)
        assertEquals(ServiceExpirationBy.ODOMETER, form.expirationBy)
        assertEquals("5000", form.intervalInput)
        assertEquals("2218", form.lastServiceInput)
        assertEquals("500", form.triggerEventLeftInput)
        assertEquals("Filtro y aceite", form.description)
        assertTrue(form.isLoadingMetadata)
    }

    @Test
    fun `editar y guardar sin tocar nada reenvia lo que el formulario no muestra`() {
        val request = service().toFormState(LIMA).toRequest()!!
        assertTrue(request.renewAfterExpiration)
        assertEquals("taller@ejemplo.pe", request.email)
        assertEquals("2218", request.lastService)
    }

    @Test
    fun `un odometro con decimales se redondea en vez de perderse como cero`() {
        assertEquals("2219", prefillLastServiceNumber("2218.5"))
        assertEquals("2218", prefillLastServiceNumber(" 2218 "))
        assertEquals("", prefillLastServiceNumber("abc"))
        assertEquals("", prefillLastServiceNumber(null))
    }

    @Test
    fun `la fecha de un servicio por dias vuelve en UTC y se muestra como dia local`() {
        // Un servicio creado con 2026-09-18 00:00:00 en Lima (UTC-5) vuelve como 05:00:00 UTC.
        assertEquals(LocalDate.of(2026, 9, 18), parseServiceLastServiceDate("2026-09-18 05:00:00", LIMA))
        // 03:00 UTC son las 22:00 del dia anterior en Lima.
        assertEquals(LocalDate.of(2026, 9, 17), parseServiceLastServiceDate("2026-09-18 03:00:00", LIMA))
    }

    @Test
    fun `una fecha no interpretable no se inventa`() {
        assertNull(parseServiceLastServiceDate("ayer", LIMA))
        assertNull(parseServiceLastServiceDate("", LIMA))
        assertNull(parseServiceLastServiceDate(null, LIMA))
    }

    @Test
    fun `editar un servicio por dias y guardar sin tocar la fecha no la desplaza`() {
        val days = service(by = ServiceExpirationBy.DAYS, lastService = "2026-09-18 05:00:00", interval = 365, trigger = 30)
        val form = days.toFormState(LIMA)
        assertEquals(LocalDate.of(2026, 9, 18), form.lastServiceDate)
        assertEquals("", form.lastServiceInput)
        // Se reenvia medianoche local del mismo dia: el servidor lo guarda otra vez como 05:00:00 UTC.
        assertEquals("2026-09-18 00:00:00", form.toRequest()!!.lastService)
    }

    @Test
    fun `un servicio sin tipo de expiracion se edita como odometro`() {
        assertEquals(ServiceExpirationBy.ODOMETER, service(by = null).toFormState(LIMA).expirationBy)
    }
}
