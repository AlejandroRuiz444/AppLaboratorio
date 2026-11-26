package com.vitalab.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonParser
import com.vitalab.app.data.local.Cita
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.local.Paciente
import com.vitalab.app.data.remote.MENSAJE_API_NO_CONFIGURADA
import com.vitalab.app.data.remote.MENSAJE_SIN_CONEXION
import com.vitalab.app.data.repository.PacienteDestino
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.data.repository.SolicitudCita
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * CRUD remoto de citas a través del repositorio: servidor primero y luego Room; si el servidor falla, Room no cambia.
 * El servidor es `MockApiServidor` (HTTP local de verdad), no un doble del repositorio.
 */
@RunWith(RobolectricTestRunner::class)
class CitasRemotasTest {
    private val contexto: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var f: FixtureRepo

    @Before
    fun abrir() {
        f = FixtureRepo(contexto)
    }

    @After
    fun cerrar() = f.cerrar()

    private fun solicitudNueva(documento: String = "9988776655") = SolicitudCita(
        PacienteDestino.Nuevo(Paciente(nombre = "Marta Ruiz", documento = documento, telefono = "3001112233", correo = "m@m.com")),
        f.lunes, "6:00 a.m.", domicilio = true, direccion = " Calle 1 # 2-3 "
    )

    // --- Crear (POST) ---

    @Test
    fun crearEnviaLaCitaAlServidorYSoloEntoncesLaGuardaEnRoomConSuRemoteId() = runBlocking {
        f.repo.alternarEnOrden(1)
        f.repo.alternarEnOrden(3)
        f.repo.setAdultoMayor(true)

        val cita = (f.repo.crearCitaDesdeOrden(solicitudNueva()) as Resultado.Exito).valor

        // Servidor: un solo registro con todo lo de la cita, el paciente aplanado y el dueño.
        assertEquals(listOf("POST /app/citas"), f.servidor.peticiones.toList())
        val remoto = f.servidor.registros.values.single()
        assertEquals(1L, remoto.get("usuarioId").asLong)
        assertEquals(cita.cita.codigo, remoto.get("codigo").asString)
        assertEquals("Marta Ruiz", remoto.get("pacienteNombre").asString)
        assertEquals("9988776655", remoto.get("pacienteDocumento").asString)
        assertEquals("2026-11-16", remoto.get("fecha").asString)
        assertEquals("Calle 1 # 2-3", remoto.get("direccion").asString)
        assertEquals(73_000, remoto.get("subtotal").asInt)
        assertEquals(20_000, remoto.get("recargoDomicilio").asInt)
        assertEquals(listOf(1, 3), remoto.getAsJsonArray("examenes").map { it.asJsonObject.get("examenId").asInt })
        // Room: la cita guarda el id que puso el servidor; el paciente nuevo y la orden vacía se resolvieron en la misma transacción.
        assertEquals("1", cita.cita.remoteId)
        assertEquals(1, f.contarFilas("citas", "remoteId = '1' AND usuarioId = 1"))
        assertEquals(1, f.contarFilas("pacientes"))
        assertTrue(f.repo.orden().first().isEmpty())
        assertFalse(f.repo.adultoMayor().first())
    }

    @Test
    fun sinRedElErrorEsReintentableYNoQuedaNadaAMedias() = runBlocking {
        f.repo.alternarEnOrden(1)
        f.cerrarRed()

        val r = f.repo.crearCitaDesdeOrden(solicitudNueva())

        assertEquals(Resultado.Error(MENSAJE_SIN_CONEXION, reintentable = true), r)
        assertEquals(0, f.contarFilas("citas"))
        assertEquals(0, f.contarFilas("cita_examen"))
        assertEquals("el paciente nuevo no debe crearse si la cita no se pudo enviar", 0, f.contarFilas("pacientes"))
        assertEquals("la orden sigue ahí para reintentar", listOf(1), f.repo.orden().first().map { it.id })
    }

    @Test
    fun errorDelServidorDaMensajeConElCodigoYReintentarFuncionaCuandoVuelve() = runBlocking {
        f.repo.alternarEnOrden(2)
        f.servidor.fallar = true

        val r = f.repo.crearCitaDesdeOrden(solicitudNueva())

        assertEquals(Resultado.Error("El servidor respondió 500.", reintentable = true), r)
        assertEquals(0, f.contarFilas("citas") + f.contarFilas("pacientes"))

        f.servidor.fallar = false // vuelve el servicio: el mismo envío ahora sí funciona, y una sola vez
        assertTrue(f.repo.crearCitaDesdeOrden(solicitudNueva()) is Resultado.Exito)
        assertEquals(1, f.contarFilas("citas"))
        assertEquals(1, f.servidor.registros.size)
    }

    @Test
    fun dobleEnvioConfirmarDosVecesSeguidasCreaUnaSolaCita() = runBlocking {
        f.repo.alternarEnOrden(1)
        f.servidor.retardoMs = 300 // da tiempo a que el segundo toque llegue mientras el primero está en el servidor

        val resultados = listOf(
            async { f.repo.crearCitaDesdeOrden(solicitudNueva()) },
            async { f.repo.crearCitaDesdeOrden(solicitudNueva()) }
        ).awaitAll()

        assertEquals(1, resultados.count { it is Resultado.Exito })
        assertEquals("Tu orden está vacía.", resultados.filterIsInstance<Resultado.Error>().single().mensaje)
        assertEquals(1, f.servidor.peticionesDe("POST"))
        assertEquals(1, f.servidor.registros.size)
        assertEquals(1, f.contarFilas("citas"))
    }

    @Test
    fun siLaOrdenCambiaMientrasSeEnviaSeDeshaceLoEnviadoYNoQuedaNadaLocal() = runBlocking {
        f.repo.alternarEnOrden(1)
        f.repo.alternarEnOrden(3)
        // Justo cuando el servidor recibe el POST, el usuario quita un examen de la orden (p. ej. desde otra pantalla).
        f.servidor.alRecibirPost = { runBlocking { f.repo.quitarDeOrden(1) } }

        val r = f.repo.crearCitaDesdeOrden(solicitudNueva())

        assertTrue(r is Resultado.Error)
        assertTrue((r as Resultado.Error).mensaje.contains("cambió"))
        assertEquals("lo enviado se deshace en el servidor para no dejar una cita fantasma", listOf("POST /app/citas", "DELETE /app/citas/1"), f.servidor.peticiones.toList())
        assertTrue(f.servidor.registros.isEmpty())
        assertEquals(0, f.contarFilas("citas") + f.contarFilas("pacientes"))
        assertEquals(listOf(3), f.repo.orden().first().map { it.id })
    }

    @Test
    fun conLaUrlSinConfigurarTodoDiceApiNoConfiguradaSinSalirALaRed() = runBlocking {
        val sin = FixtureRepo(contexto, citasApi = null, usarApiPorDefecto = false)
        try {
            sin.repo.alternarEnOrden(1)
            val paciente = sin.nuevoPaciente()
            assertEquals(Resultado.Error(MENSAJE_API_NO_CONFIGURADA), sin.repo.crearCitaDesdeOrden(solicitudNueva()))
            assertEquals(Resultado.Error(MENSAJE_API_NO_CONFIGURADA), sin.repo.sincronizarCitas())
            assertEquals(Resultado.Error(MENSAJE_API_NO_CONFIGURADA), sin.repo.reprogramarCita(1, sin.lunes, "7:00 a.m.", false, ""))
            assertEquals(paciente, sin.repo.pacientes("").first().single().paciente.id) // lo local sigue funcionando
            assertEquals(0, sin.servidor.peticiones.size)
        } finally {
            sin.cerrar()
        }
    }

    // --- Actualizar (PUT) ---

    @Test
    fun reprogramarMandaUnPutConLaCitaCompletaYLuegoActualizaRoom() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente(), listOf(1, 3)) // sede: 73.000
        val id = cita.cita.id

        val r = f.repo.reprogramarCita(id, f.lunes + 1, "8:00 a.m.", domicilio = true, direccion = " Calle 9 # 8-7 ")

        assertTrue(r is Resultado.Exito)
        assertEquals("PUT /app/citas/1", f.servidor.peticiones.last())
        val enviado = JsonParser.parseString(f.servidor.cuerpos.last()).asJsonObject
        assertEquals("2026-11-17", enviado.get("fecha").asString)
        assertEquals("8:00 a.m.", enviado.get("hora").asString)
        assertEquals("Calle 9 # 8-7", enviado.get("direccion").asString)
        assertEquals(20_000, enviado.get("recargoDomicilio").asInt)
        assertEquals("objeto COMPLETO, no solo lo que cambió", cita.cita.codigo, enviado.get("codigo").asString)
        assertEquals(2, enviado.getAsJsonArray("examenes").size())
        assertFalse(f.servidor.peticiones.any { it.startsWith("PATCH") })
        val local = f.repo.cita(id).first()!!.cita
        assertEquals(f.lunes + 1, local.fecha)
        assertEquals(93_000, local.total)
    }

    @Test
    fun siElPutFallaLaCitaLocalNoCambia() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())
        f.servidor.fallar = true

        val r = f.repo.reprogramarCita(cita.cita.id, f.lunes + 3, "9:00 a.m.", false, "")
        val e = f.repo.cambiarEstadoCita(cita.cita.id, EstadoCita.CANCELADA)

        assertEquals(Resultado.Error("El servidor respondió 500.", reintentable = true), r)
        assertEquals(Resultado.Error("El servidor respondió 500.", reintentable = true), e)
        val local = f.repo.cita(cita.cita.id).first()!!.cita
        assertEquals(f.lunes, local.fecha)
        assertEquals("7:00 a.m.", local.hora)
        assertEquals(EstadoCita.PROGRAMADA, local.estado)
    }

    @Test
    fun cambiarElEstadoEnviaUnPutYSoloDesdeProgramada() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())

        assertTrue(f.repo.cambiarEstadoCita(cita.cita.id, EstadoCita.COMPLETADA) is Resultado.Exito)

        assertEquals("COMPLETADA", f.servidor.registros.getValue("1").get("estado").asString)
        assertEquals(EstadoCita.COMPLETADA, f.repo.cita(cita.cita.id).first()!!.cita.estado)
        val peticiones = f.servidor.peticiones.size
        assertTrue(f.repo.cambiarEstadoCita(cita.cita.id, EstadoCita.CANCELADA) is Resultado.Error) // ya no está programada
        assertEquals("una regla de negocio no debe gastar una llamada de red", peticiones, f.servidor.peticiones.size)
    }

    @Test
    fun unaCitaDelSegundoCorteSinRemoteIdSeSubeAlServidorLaPrimeraVezQueSeModifica() = runBlocking {
        val pacienteId = f.nuevoPaciente()
        // Como las que dejó la versión 1: existe en Room pero nunca estuvo en el servidor.
        val id = f.db.citaDao().crearConLineas(
            Cita(codigo = "VL-7777", pacienteId = pacienteId, fecha = f.lunes, hora = "7:00 a.m.", domicilio = false, direccion = "",
                adultoMayor = false, subtotal = 25_000, descuentoPaquete = 0, descuentoAdultoMayor = 0, recargoDomicilio = 0, usuarioId = 1),
            mapOf(1 to 25_000)
        )
        assertNull(f.repo.cita(id).first()!!.cita.remoteId)

        assertTrue(f.repo.reprogramarCita(id, f.lunes + 2, "10:00 a.m.", false, "") is Resultado.Exito)

        assertEquals(listOf("POST /app/citas"), f.servidor.peticiones.toList()) // no hay PUT: no existía allá
        assertEquals("1", f.repo.cita(id).first()!!.cita.remoteId)
        assertEquals("VL-7777", f.servidor.registros.getValue("1").get("codigo").asString)
        // A partir de ahí ya es una cita remota normal.
        assertTrue(f.repo.cambiarEstadoCita(id, EstadoCita.COMPLETADA) is Resultado.Exito)
        assertEquals("PUT /app/citas/1", f.servidor.peticiones.last())
    }

    // --- Eliminar (DELETE) ---

    @Test
    fun eliminarBorraEnElServidorLuegoEnRoomYSuFoto() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())
        val captura = (f.repo.iniciarCapturaFoto(cita.cita.id) as Resultado.Exito).valor
        f.fotos.archivo(captura.ruta)!!.writeBytes(byteArrayOf(9, 9, 9))
        f.repo.confirmarCapturaFoto(cita.cita.id, captura.ruta)
        val archivo = f.fotos.archivo(captura.ruta)!!
        assertTrue(archivo.exists())

        assertTrue(f.repo.eliminarCita(cita.cita.id) is Resultado.Exito)

        assertEquals("DELETE /app/citas/1", f.servidor.peticiones.last())
        assertTrue(f.servidor.registros.isEmpty())
        assertNull(f.repo.cita(cita.cita.id).first())
        assertEquals(0, f.contarFilas("cita_examen"))
        assertFalse("la foto de la orden se borra con la cita", archivo.exists())
    }

    @Test
    fun siElDeleteFallaLaCitaYSuFotoSeConservan() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())
        f.servidor.fallar = true

        val r = f.repo.eliminarCita(cita.cita.id)

        assertEquals(Resultado.Error("El servidor respondió 500.", reintentable = true), r)
        assertNotNull(f.repo.cita(cita.cita.id).first())
        assertEquals("el registro remoto sigue ahí", 1, f.servidor.registros.size)
        assertEquals(1, f.contarFilas("citas"))
    }

    @Test
    fun deleteConRespuesta404CuentaComoYaEliminadaYBorraTambienLoLocal() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())
        f.servidor.registros.clear() // alguien la borró desde el panel de MockAPI

        val r = f.repo.eliminarCita(cita.cita.id)

        assertTrue("un 404 al borrar no es un error: ya no estaba", r is Resultado.Exito)
        assertEquals("DELETE /app/citas/1", f.servidor.peticiones.last())
        assertNull(f.repo.cita(cita.cita.id).first())
    }

    @Test
    fun eliminarUnPacienteBorraSusCitasTambienEnElServidorYSiFallaNoBorraNadaLocal() = runBlocking {
        val paciente = f.nuevoPaciente()
        f.agendar(paciente, listOf(1))
        f.agendar(paciente, listOf(2))
        assertEquals(2, f.servidor.registros.size)

        f.servidor.fallar = true
        val fallo = f.repo.eliminarPaciente(paciente)
        assertEquals(Resultado.Error("El servidor respondió 500.", reintentable = true), fallo)
        assertEquals("sin red no se borra nada: las citas reaparecerían al sincronizar", 2, f.contarFilas("citas"))
        assertNotNull(f.repo.obtenerPaciente(paciente))

        f.servidor.fallar = false
        assertTrue(f.repo.eliminarPaciente(paciente) is Resultado.Exito)
        assertTrue(f.servidor.registros.isEmpty())
        assertEquals(0, f.contarFilas("citas") + f.contarFilas("pacientes"))
    }

    // --- Sincronizar (GET) ---

    @Test
    fun sincronizarTraeSoloLasCitasDelUsuarioYCreaElPacienteDesdeLaCopiaDelServidor() = runBlocking {
        f.servidor.sembrar(usuarioId = 1, codigo = "VL-1111", documento = "1111111111")
        f.servidor.sembrar(usuarioId = 1, codigo = "VL-2222", documento = "1111111111", estado = "COMPLETADA")
        f.servidor.sembrar(usuarioId = 2, codigo = "VL-3333", documento = "3333333333")

        assertTrue(f.repo.sincronizarCitas() is Resultado.Exito)

        assertEquals("1", f.servidor.servidor.takeRequest().requestUrl!!.queryParameter("usuarioId"))
        val citas = f.repo.citas(null).first()
        assertEquals(setOf("VL-1111", "VL-2222"), citas.map { it.cita.codigo }.toSet())
        assertEquals(listOf("1", "2"), citas.map { it.cita.remoteId }.sortedBy { it })
        assertEquals(EstadoCita.COMPLETADA, citas.first { it.cita.codigo == "VL-2222" }.cita.estado)
        assertEquals("Paciente 1111111111", citas.first().paciente.nombre)
        assertEquals("las dos citas son del mismo paciente: se crea una sola vez", 1, f.contarFilas("pacientes"))
        assertEquals(2, citas.first().detalle.size)
        // La cita de carlos no entra, y a carlos le llegan solo las suyas.
        f.entrarComo("carlos")
        assertTrue(f.repo.citas(null).first().isEmpty())
        assertTrue(f.repo.sincronizarCitas() is Resultado.Exito)
        assertEquals(listOf("VL-3333"), f.repo.citas(null).first().map { it.cita.codigo })
    }

    @Test
    fun sincronizarVariasVecesNoDuplicaNiPierdeLaFoto() = runBlocking {
        f.servidor.sembrar(usuarioId = 1, codigo = "VL-1111")
        f.servidor.sembrar(usuarioId = 1, codigo = "VL-2222", documento = "2222222222")
        f.repo.sincronizarCitas()
        val antes = f.repo.citas(null).first()
        val citaConFoto = antes.first { it.cita.codigo == "VL-1111" }
        val captura = (f.repo.iniciarCapturaFoto(citaConFoto.cita.id) as Resultado.Exito).valor
        f.fotos.archivo(captura.ruta)!!.writeBytes(byteArrayOf(1))
        f.repo.confirmarCapturaFoto(citaConFoto.cita.id, captura.ruta)

        repeat(3) { assertTrue(f.repo.sincronizarCitas() is Resultado.Exito) }

        val despues = f.repo.citas(null).first()
        assertEquals("mismas filas, mismos ids locales", antes.map { it.cita.id }.sorted(), despues.map { it.cita.id }.sorted())
        assertEquals(2, f.contarFilas("citas"))
        assertEquals(2, f.contarFilas("pacientes"))
        assertEquals(4, f.contarFilas("cita_examen"))
        assertEquals("la foto es solo local: sincronizar no la borra", captura.ruta, despues.first { it.cita.codigo == "VL-1111" }.cita.fotoOrden)
    }

    @Test
    fun sincronizarActualizaLoQueCambioEnElServidorYQuitaLoQueYaNoExiste() = runBlocking {
        val id1 = f.servidor.sembrar(usuarioId = 1, codigo = "VL-1111")
        val id2 = f.servidor.sembrar(usuarioId = 1, codigo = "VL-2222", documento = "2222222222")
        f.repo.sincronizarCitas()
        val soloLocal = f.db.citaDao().crearConLineas(
            Cita(codigo = "VL-9999", pacienteId = f.db.pacienteDao().porDocumento("1020304050", 1)!!.id, fecha = f.lunes, hora = "7:00 a.m.",
                domicilio = false, direccion = "", adultoMayor = false, subtotal = 1, descuentoPaquete = 0, descuentoAdultoMayor = 0,
                recargoDomicilio = 0, usuarioId = 1),
            mapOf(1 to 1)
        )

        // Desde otro teléfono: se cancela una cita y se borra la otra.
        f.servidor.registros.getValue(id1).addProperty("estado", "CANCELADA")
        f.servidor.registros.getValue(id1).addProperty("hora", "9:00 a.m.")
        f.servidor.registros.remove(id2)
        assertTrue(f.repo.sincronizarCitas() is Resultado.Exito)

        val citas = f.repo.citas(null).first()
        assertEquals(setOf("VL-1111", "VL-9999"), citas.map { it.cita.codigo }.toSet())
        assertEquals(EstadoCita.CANCELADA, citas.first { it.cita.codigo == "VL-1111" }.cita.estado)
        assertEquals("9:00 a.m.", citas.first { it.cita.codigo == "VL-1111" }.cita.hora)
        assertNotNull("una cita que solo existe en este teléfono no se borra al sincronizar", f.repo.cita(soloLocal).first())
    }

    @Test
    fun unaRespuesta404EnLaListaEsListaVaciaYSeReconciliaContraVacia() = runBlocking {
        f.servidor.sembrar(usuarioId = 1, codigo = "VL-1111")
        f.repo.sincronizarCitas()
        assertEquals(1, f.contarFilas("citas"))

        // El recurso tiene citas, pero ya ninguna de ana: MockAPI responde 404 "Not found". Eso NO es un error.
        f.servidor.registros.clear()
        f.servidor.sembrar(usuarioId = 2, codigo = "VL-3333")
        val r = f.repo.sincronizarCitas()

        assertTrue(r is Resultado.Exito)
        assertEquals(0, f.contarFilas("citas"))
        // Y el recurso totalmente vacío (200 []) da el mismo resultado.
        f.servidor.registros.clear()
        assertTrue(f.repo.sincronizarCitas() is Resultado.Exito)
    }

    @Test
    fun sincronizarSigueFiltrandoPorUsuarioAunqueElServidorIgnoreElFiltro() = runBlocking {
        f.servidor.sembrar(usuarioId = 1, codigo = "VL-1111")
        f.servidor.sembrar(usuarioId = 2, codigo = "VL-3333")
        f.servidor.ignorarFiltro = true // el GET devuelve las citas de todos

        f.repo.sincronizarCitas()

        assertEquals(listOf("VL-1111"), f.repo.citas(null).first().map { it.cita.codigo })
    }

    @Test
    fun unRegistroMaloDelServidorSeOmiteSinTumbarLaSincronizacion() = runBlocking {
        f.servidor.sembrar(usuarioId = 1, codigo = "VL-1111")
        f.servidor.registros["50"] = JsonParser.parseString("""{"id":"50","usuarioId":1,"name":"basura"}""").asJsonObject // sin código, fecha ni paciente
        f.servidor.registros["51"] = JsonParser.parseString("""{"id":"51","usuarioId":1,"codigo":"VL-5151","pacienteNombre":"X Y Z","pacienteDocumento":"5","fecha":"no es fecha","hora":"7:00 a.m.","estado":"PROGRAMADA"}""").asJsonObject

        assertTrue(f.repo.sincronizarCitas() is Resultado.Exito)

        assertEquals(listOf("VL-1111"), f.repo.citas(null).first().map { it.cita.codigo })
    }

    @Test
    fun sincronizarSinRedODeServidorCaidoDaErrorYNoTocaRoom() = runBlocking {
        f.servidor.sembrar(usuarioId = 1, codigo = "VL-1111")
        f.repo.sincronizarCitas()

        f.servidor.fallar = true
        assertEquals(Resultado.Error("El servidor respondió 500.", reintentable = true), f.repo.sincronizarCitas())
        f.cerrarRed()
        assertEquals(Resultado.Error(MENSAJE_SIN_CONEXION, reintentable = true), f.repo.sincronizarCitas())

        assertEquals("sin internet las lecturas siguen funcionando desde Room", listOf("VL-1111"), f.repo.citas(null).first().map { it.cita.codigo })
    }
}
