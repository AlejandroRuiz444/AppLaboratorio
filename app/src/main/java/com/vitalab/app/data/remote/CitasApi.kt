package com.vitalab.app.data.remote

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * CRUD remoto del recurso `citas` (MockAPI). La URL base ya termina en `/app/`, así que las rutas son relativas.
 *
 * Reglas del servidor ya comprobadas con datos reales (ver CONTRATO-API-3.md):
 * - `listar` con un usuario sin citas (pero con el recurso no vacío) responde 404 "Not found": lo maneja el repositorio como lista vacía.
 * - `eliminar` con un id inexistente responde 404: el repositorio lo trata como "ya estaba eliminada".
 * - Actualizar es PUT con la cita completa (no PATCH).
 */
interface CitasApi {
    @GET("citas")
    suspend fun listar(@Query("usuarioId") usuarioId: Long): List<CitaDto>

    @POST("citas")
    suspend fun crear(@Body cita: CitaDto): CitaDto

    @PUT("citas/{id}")
    suspend fun actualizar(@Path("id") id: String, @Body cita: CitaDto): CitaDto

    @DELETE("citas/{id}")
    suspend fun eliminar(@Path("id") id: String)
}

/**
 * Cita tal como viaja al servidor. TODOS los campos son anulables y con valor por defecto null: Gson no respeta los
 * valores por defecto de Kotlin y el servidor puede omitir campos o añadir los suyos (MockAPI devuelve `name`, `avatar`,
 * `createdAt`, que se ignoran al leer y nunca se envían). Gson no escribe los null, así que un POST no manda `id`.
 *
 * Tipos en el JSON: `fecha` es texto ISO `yyyy-MM-dd`; `estado` es el nombre del enum (`PROGRAMADA`, `COMPLETADA`,
 * `CANCELADA`); `creadaEn` son milisegundos; `id` lo asigna MockAPI (texto).
 */
data class CitaDto(
    val id: String? = null,
    val usuarioId: Long? = null,
    val codigo: String? = null,
    val pacienteNombre: String? = null,
    val pacienteDocumento: String? = null,
    val pacienteTelefono: String? = null,
    val pacienteCorreo: String? = null,
    val fecha: String? = null,
    val hora: String? = null,
    val direccion: String? = null,
    val estado: String? = null,
    val subtotal: Int? = null,
    val descuentoPaquete: Int? = null,
    val descuentoAdultoMayor: Int? = null,
    val recargoDomicilio: Int? = null,
    val creadaEn: Long? = null,
    val domicilio: Boolean? = null,
    val adultoMayor: Boolean? = null,
    val examenes: List<ExamenCitaDto>? = null
)

data class ExamenCitaDto(
    val examenId: Int? = null,
    val nombre: String? = null,
    val precio: Int? = null
)
