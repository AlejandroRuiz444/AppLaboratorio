package com.vitalab.app

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Imita MockAPI sobre HTTP local (MockWebServer) con los comportamientos comprobados contra el servidor real:
 * - POST responde 201 con `id` en texto ("1", "2"...) y añade campos basura (`name`, `avatar`, `createdAt`);
 * - GET /citas?usuarioId=N responde 404 "Not found" (un string JSON) si el recurso tiene citas pero ninguna de ese
 *   usuario, y 200 [] si el recurso está totalmente vacío;
 * - PUT/DELETE de un id inexistente responden 404 "Not found";
 * - PATCH también existe, pero la app usa PUT.
 * Registra cada petición ("POST /app/citas") para poder afirmar qué salió a la red.
 */
class MockApiServidor : Dispatcher() {
    val servidor = MockWebServer()
    val registros: MutableMap<String, JsonObject> = java.util.Collections.synchronizedMap(LinkedHashMap())
    val peticiones = CopyOnWriteArrayList<String>()
    val cuerpos = CopyOnWriteArrayList<String>()

    /** Si es true, todas las peticiones responden HTTP 500. */
    @Volatile var fallar = false
    /** Milisegundos que tarda en responder cada petición (para provocar solapamientos). */
    @Volatile var retardoMs = 0L
    /** Si es true, el GET ignora `?usuarioId=` y devuelve todas las citas (para probar el filtro del cliente). */
    @Volatile var ignorarFiltro = false
    /** Lo que responde `GET /app/service` (MedlinePlus Connect simulado en el mismo servidor). Por defecto: sin entradas. */
    @Volatile var medline: MockResponse? = null
    /** Si no es null, todas las peticiones responden esto (p. ej. un cuerpo que no es JSON válido). */
    @Volatile var forzada: MockResponse? = null
    /** Se ejecuta (en el hilo del servidor) justo antes de responder a un POST: permite provocar un cambio local a mitad del envío. */
    @Volatile var alRecibirPost: (() -> Unit)? = null

    private var siguienteId = 1

    init {
        servidor.dispatcher = this
        servidor.start()
    }

    /** URL base como la de la app: termina en `/app/` y el recurso es `citas`. */
    fun urlBase(): String = servidor.url("/app/").toString()

    fun cerrar() = runCatching { servidor.shutdown() }

    fun peticionesDe(metodo: String) = peticiones.count { it.startsWith("$metodo ") }

    /** Siembra un registro como si ya existiera en el servidor (p. ej. creado desde otro teléfono). */
    fun sembrar(usuarioId: Long, codigo: String, documento: String = "1020304050", estado: String = "PROGRAMADA", examenIds: List<Int> = listOf(1, 2)): String {
        val id = (siguienteId++).toString()
        registros[id] = JsonObject().apply {
            addProperty("id", id)
            addProperty("usuarioId", usuarioId)
            addProperty("codigo", codigo)
            addProperty("pacienteNombre", "Paciente $documento")
            addProperty("pacienteDocumento", documento)
            addProperty("pacienteTelefono", "3001234567")
            addProperty("pacienteCorreo", "p@correo.com")
            addProperty("fecha", "2026-11-16")
            addProperty("hora", "7:00 a.m.")
            addProperty("direccion", "")
            addProperty("estado", estado)
            addProperty("subtotal", 37_000)
            addProperty("descuentoPaquete", 0)
            addProperty("descuentoAdultoMayor", 0)
            addProperty("recargoDomicilio", 0)
            addProperty("creadaEn", 1_731_000_000_000L)
            addProperty("domicilio", false)
            addProperty("adultoMayor", false)
            add("examenes", JsonArray().apply {
                examenIds.forEach { e -> add(JsonObject().apply { addProperty("examenId", e); addProperty("nombre", "Examen $e"); addProperty("precio", 10_000) }) }
            })
        }
        return id
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        peticiones += "${request.method} ${request.requestUrl?.encodedPath}"
        request.body.clone().readUtf8().takeIf { it.isNotEmpty() }?.let { cuerpos += it }
        if (retardoMs > 0) Thread.sleep(retardoMs)
        if (request.requestUrl!!.encodedPath.endsWith("/service")) {
            if (fallar) return MockResponse().setResponseCode(500)
            return medline ?: json(200, "{\"feed\":{\"entry\":[]}}")
        }
        forzada?.let { return it }
        if (fallar) return MockResponse().setResponseCode(500).setBody("Internal Server Error")

        val ruta = request.requestUrl!!.encodedPath.removePrefix("/app/citas")
        val id = ruta.removePrefix("/").takeIf { it.isNotEmpty() }
        return when {
            request.method == "GET" && id == null -> listar(request)
            request.method == "POST" && id == null -> crear(request)
            request.method == "PUT" && id != null -> actualizar(id, request)
            request.method == "PATCH" && id != null -> actualizar(id, request)
            request.method == "DELETE" && id != null -> eliminar(id)
            else -> MockResponse().setResponseCode(404).setBody("\"Not found\"")
        }
    }

    private fun listar(request: RecordedRequest): MockResponse {
        if (registros.isEmpty()) return json(200, "[]")
        val filtro = request.requestUrl?.queryParameter("usuarioId")
        val coinciden = registros.values.filter { ignorarFiltro || filtro == null || it.get("usuarioId")?.asString == filtro }
        // Comportamiento real de MockAPI: sin coincidencias -> 404 con el texto "Not found" (no un arreglo).
        if (coinciden.isEmpty()) return json(404, "\"Not found\"")
        return json(200, JsonArray().apply { coinciden.forEach { add(it) } }.toString())
    }

    private fun crear(request: RecordedRequest): MockResponse {
        alRecibirPost?.invoke()
        val cuerpo = JsonParser.parseString(request.body.clone().readUtf8()).asJsonObject
        val id = (siguienteId++).toString()
        cuerpo.addProperty("id", id)
        cuerpo.addProperty("name", "basura $id")
        cuerpo.addProperty("avatar", "https://example.com/avatar.png")
        cuerpo.addProperty("createdAt", "2026-11-12T10:00:00.000Z")
        registros[id] = cuerpo
        return json(201, cuerpo.toString())
    }

    private fun actualizar(id: String, request: RecordedRequest): MockResponse {
        if (id !in registros) return json(404, "\"Not found\"")
        val cuerpo = JsonParser.parseString(request.body.clone().readUtf8()).asJsonObject
        cuerpo.addProperty("id", id)
        registros[id] = cuerpo
        return json(200, cuerpo.toString())
    }

    private fun eliminar(id: String): MockResponse {
        val borrado = registros.remove(id) ?: return json(404, "\"Not found\"")
        return json(200, borrado.toString())
    }

    private fun json(codigo: Int, cuerpo: String) = MockResponse()
        .setResponseCode(codigo)
        .setHeader("Content-Type", "application/json")
        .setBody(cuerpo)
}
