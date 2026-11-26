package com.vitalab.app

import com.google.gson.JsonParser
import com.vitalab.app.data.remote.CitaDto
import com.vitalab.app.data.remote.CitasApi
import com.vitalab.app.data.remote.ExamenCitaDto
import com.vitalab.app.data.remote.MENSAJE_RESPUESTA_INESPERADA
import com.vitalab.app.data.remote.MENSAJE_SIN_CONEXION
import com.vitalab.app.data.remote.aErrorRemoto
import com.vitalab.app.data.remote.crearCitasApi
import com.vitalab.app.data.remote.urlConfigurada
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import java.io.IOException

/** `CitasApi` contra un servidor HTTP local de verdad: lo que sale por el cable y cómo se interpreta lo que vuelve. */
class CitasApiTest {
    private val mock = MockApiServidor()
    private val api: CitasApi = crearCitasApi(mock.urlBase())

    @After
    fun cerrar() {
        mock.cerrar()
    }

    private fun dto(usuario: Long = 1, codigo: String = "VL-1234", estado: String = "PROGRAMADA") = CitaDto(
        usuarioId = usuario, codigo = codigo, pacienteNombre = "Ana Gómez", pacienteDocumento = "1020304050",
        pacienteTelefono = "3001234567", pacienteCorreo = "ana@correo.com", fecha = "2026-11-16", hora = "7:00 a.m.",
        direccion = "", estado = estado, subtotal = 73_000, descuentoPaquete = 0, descuentoAdultoMayor = 0,
        recargoDomicilio = 0, creadaEn = 1_731_000_000_000L, domicilio = false, adultoMayor = false,
        examenes = listOf(ExamenCitaDto(1, "Cuadro hemático", 25_000), ExamenCitaDto(3, "Perfil lipídico", 48_000))
    )

    @Test
    fun postEnviaLaCitaCompletaSinIdYLeeElIdQueAsignaElServidor() = runBlocking {
        val creada = api.crear(dto())

        assertEquals("POST /app/citas", mock.peticiones.single())
        assertEquals("1", creada.id) // MockAPI devuelve el id como texto
        val enviado = JsonParser.parseString(mock.cuerpos.single()).asJsonObject
        assertFalse("un POST no debe mandar id: lo asigna el servidor", enviado.has("id"))
        assertEquals(1L, enviado.get("usuarioId").asLong)
        assertEquals("2026-11-16", enviado.get("fecha").asString)
        assertEquals("PROGRAMADA", enviado.get("estado").asString)
        assertEquals(false, enviado.get("domicilio").asBoolean)
        assertEquals(listOf(1, 3), enviado.getAsJsonArray("examenes").map { it.asJsonObject.get("examenId").asInt })
        // Nada de los campos basura de MockAPI (name, avatar, createdAt) viaja de vuelta.
        assertFalse(enviado.has("name") || enviado.has("avatar") || enviado.has("createdAt"))
    }

    @Test
    fun getFiltraPorUsuarioEnLaUrlEIgnoraCamposDesconocidosYFaltantes() = runBlocking {
        mock.sembrar(usuarioId = 1, codigo = "VL-1111")
        mock.sembrar(usuarioId = 2, codigo = "VL-2222")
        // Un registro sin casi nada (como los que genera el panel de MockAPI): no debe romper la lectura.
        mock.registros["99"] = JsonParser.parseString("""{"id":"99","usuarioId":1,"name":"basura","avatar":"x"}""").asJsonObject

        val lista = api.listar(1)

        assertEquals("1", mock.servidor.takeRequest().requestUrl!!.queryParameter("usuarioId"))
        assertEquals(listOf("VL-1111", null), lista.map { it.codigo })
        assertNull(lista[1].examenes) // campo ausente -> null, no lista vacía ni excepción
        assertEquals(listOf(1, 2), lista[0].examenes!!.map { it.examenId })
    }

    @Test
    fun putMandaLaCitaCompletaALaUrlDelRegistroYElServidorLaReemplaza() = runBlocking {
        val id = api.crear(dto()).id!!

        val actualizada = api.actualizar(id, dto(estado = "CANCELADA"))

        assertEquals("PUT /app/citas/$id", mock.peticiones.last()) // PUT, no PATCH
        assertEquals("CANCELADA", actualizada.estado)
        assertEquals("CANCELADA", mock.registros.getValue(id).get("estado").asString)
        // El cuerpo del PUT es el objeto completo, no solo el campo cambiado.
        val enviado = JsonParser.parseString(mock.cuerpos.last()).asJsonObject
        assertEquals("VL-1234", enviado.get("codigo").asString)
        assertEquals(2, enviado.getAsJsonArray("examenes").size())
    }

    @Test
    fun deleteBorraElRegistroYUnIdInexistenteDa404() = runBlocking {
        val id = api.crear(dto()).id!!

        api.eliminar(id)

        assertEquals("DELETE /app/citas/$id", mock.peticiones.last())
        assertTrue(mock.registros.isEmpty())
        try {
            api.eliminar(id)
            fail("debía lanzar HttpException 404")
        } catch (e: HttpException) {
            assertEquals(404, e.code())
        }
    }

    @Test
    fun listaConUsuarioSinCitasResponde404YRecursoVacioResponde200() = runBlocking {
        assertTrue(api.listar(1).isEmpty()) // recurso vacío: 200 []
        mock.sembrar(usuarioId = 2, codigo = "VL-2222")
        try {
            api.listar(1) // hay citas, pero ninguna del usuario 1: MockAPI responde 404 "Not found"
            fail("debía lanzar HttpException 404")
        } catch (e: HttpException) {
            assertEquals(404, e.code())
        }
    }

    @Test
    fun errorDelServidorYErrorDeRedSeTraducenAMensajesClaros() = runBlocking {
        mock.fallar = true
        val http = runCatching { api.listar(1) }.exceptionOrNull()!!
        assertTrue(http is HttpException)
        val e500 = http.aErrorRemoto()
        assertEquals("El servidor respondió 500.", e500.mensaje)
        assertTrue(e500.reintentable) // un 5xx puede mejorar al reintentar

        mock.fallar = false
        mock.sembrar(2, "VL-2222")
        val e404 = runCatching { api.listar(1) }.exceptionOrNull()!!.aErrorRemoto()
        assertEquals("El servidor respondió 404.", e404.mensaje)
        assertFalse(e404.reintentable) // un 404 no mejora reintentando

        mock.cerrar() // servidor apagado = sin conexión
        val red = runCatching { api.listar(1) }.exceptionOrNull()!!
        assertTrue(red is IOException)
        assertEquals(MENSAJE_SIN_CONEXION, red.aErrorRemoto().mensaje)
        assertTrue(red.aErrorRemoto().reintentable)
    }

    @Test
    fun cuerpoQueNoEsJsonEsUnaRespuestaInesperadaYNoUnProblemaDeRed() = runBlocking {
        // 200 con un string donde se esperaba un arreglo (el 404 "Not found" de MockAPI, pero con código 200).
        mock.forzada = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("\"Not found\"")
        val error = runCatching { api.listar(1) }.exceptionOrNull()!!.aErrorRemoto()
        assertEquals(MENSAJE_RESPUESTA_INESPERADA, error.mensaje)
        assertFalse(error.reintentable)
    }

    @Test
    fun laUrlBaseSinConfigurarSeDetecta() {
        assertFalse(urlConfigurada(""))
        assertFalse(urlConfigurada("https://REEMPLAZAR.mockapi.io/api/v1/"))
        assertFalse(urlConfigurada("no es una url"))
        assertTrue(urlConfigurada("https://6b07ba9658419b87a4388c1d.mockapi.io/app/"))
    }
}
