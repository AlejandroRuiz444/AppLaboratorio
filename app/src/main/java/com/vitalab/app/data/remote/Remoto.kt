package com.vitalab.app.data.remote

import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

const val MEDLINEPLUS_URL = "https://connect.medlineplus.gov/"
const val TIMEOUT_SEGUNDOS = 15L

const val MENSAJE_SIN_CONEXION = "Sin conexión. Revisa tu internet y vuelve a intentar."
const val MENSAJE_API_NO_CONFIGURADA = "API no configurada"
const val MENSAJE_RESPUESTA_INESPERADA = "Respuesta inesperada del servidor."

/** Cliente HTTP compartido por las dos APIs: 15 s para conectar, para escribir y para leer. */
fun crearClienteHttp(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS)
    .readTimeout(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS)
    .writeTimeout(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS)
    .build()

fun crearCitasApi(baseUrl: String, cliente: OkHttpClient = crearClienteHttp()): CitasApi = retrofit(baseUrl, cliente).create(CitasApi::class.java)

fun crearMedlinePlusApi(baseUrl: String = MEDLINEPLUS_URL, cliente: OkHttpClient = crearClienteHttp()): MedlinePlusApi =
    retrofit(baseUrl, cliente).create(MedlinePlusApi::class.java)

private fun retrofit(baseUrl: String, cliente: OkHttpClient): Retrofit = Retrofit.Builder()
    .baseUrl(if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/") // Retrofit exige la barra final
    .client(cliente)
    .addConverterFactory(GsonConverterFactory.create())
    .build()

/** false si la URL base está vacía, es el marcador `REEMPLAZAR` de la plantilla o no es una URL válida. */
fun urlConfigurada(url: String): Boolean =
    url.isNotBlank() && !url.contains("REEMPLAZAR", ignoreCase = true) && url.toHttpUrlOrNull() != null

/** Error de red ya traducido a un mensaje para mostrar; `reintentable` dice si tiene sentido ofrecer «Reintentar». */
data class ErrorRemoto(val mensaje: String, val reintentable: Boolean)

/**
 * Traduce lo que puede fallar en una llamada Retrofit:
 * - sin red, DNS o timeout (IOException) -> reintentable;
 * - el servidor respondió con error (HttpException) -> reintentable solo si es 5xx, 408 o 429 (un 404 o un 400 no mejoran reintentando);
 * - cuerpo que no se puede leer (JSON inválido, forma distinta) -> mensaje genérico, no reintentable.
 * Ojo: `MalformedJsonException` hereda de IOException, por eso se revisa antes: no es un problema de red.
 */
fun Throwable.aErrorRemoto(): ErrorRemoto = when (this) {
    is MalformedJsonException, is JsonParseException -> ErrorRemoto(MENSAJE_RESPUESTA_INESPERADA, reintentable = false)
    is IOException -> ErrorRemoto(MENSAJE_SIN_CONEXION, reintentable = true)
    is HttpException -> ErrorRemoto("El servidor respondió ${code()}.", reintentable = code() >= 500 || code() == 408 || code() == 429)
    else -> ErrorRemoto(MENSAJE_RESPUESTA_INESPERADA, reintentable = false)
}
