package com.vitalab.app.data.remote

import com.google.gson.annotations.SerializedName
import retrofit2.http.GET
import retrofit2.http.Query

/** OID del sistema de códigos LOINC, que MedlinePlus Connect pide para buscar por código. */
const val OID_LOINC = "2.16.840.1.113883.6.1"

/**
 * MedlinePlus Connect (NIH): API pública de solo lectura, sin clave. Sirve para explicar «qué mide este examen».
 * Un código que no conoce responde HTTP 200 con `entry` vacío (es el caso "sin datos", no un error).
 */
interface MedlinePlusApi {
    @GET("service")
    suspend fun buscar(
        @Query("mainSearchCriteria.v.cs") sistema: String,
        @Query("mainSearchCriteria.v.c") codigo: String,
        @Query("informationRecipient.languageCode.c") idioma: String,
        @Query("knowledgeResponseType") tipo: String
    ): MedlinePlusRespuesta
}

/** Atajo con los valores fijos de la app (LOINC, español, JSON). */
suspend fun MedlinePlusApi.buscarPorLoinc(loinc: String): MedlinePlusRespuesta =
    buscar(sistema = OID_LOINC, codigo = loinc, idioma = "es", tipo = "application/json")

// Forma de la respuesta: feed.entry[].title._value / .summary._value (HTML) / .link[0].href. Todo anulable.
data class MedlinePlusRespuesta(val feed: MedlinePlusFeed? = null)
data class MedlinePlusFeed(val entry: List<MedlinePlusEntrada>? = null)
data class MedlinePlusEntrada(
    val title: MedlinePlusValor? = null,
    val summary: MedlinePlusValor? = null,
    val link: List<MedlinePlusEnlace>? = null
)
data class MedlinePlusValor(@SerializedName("_value") val valor: String? = null)
data class MedlinePlusEnlace(val href: String? = null)
