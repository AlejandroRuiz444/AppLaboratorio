package com.vitalab.app

import android.content.Context
import com.vitalab.app.data.local.AppDatabase
import com.vitalab.app.data.local.CitaCompleta
import com.vitalab.app.data.local.Paciente
import com.vitalab.app.data.remote.CitasApi
import com.vitalab.app.data.remote.crearCitasApi
import com.vitalab.app.data.remote.crearMedlinePlusApi
import com.vitalab.app.data.repository.PacienteDestino
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.data.repository.RoomLabRepository
import com.vitalab.app.data.repository.SolicitudCita
import com.vitalab.app.foto.FotoStorage
import com.vitalab.app.sesion.SesionManager
import kotlinx.coroutines.runBlocking
import java.time.LocalDate

/** FotoStorage con un `content://` de mentira: ver el motivo en `FotoStorage.crearUri` (FileProvider y rutas de Windows). */
fun fotoStoragePrueba(contexto: Context) = FotoStorage(contexto) { "content://${contexto.packageName}.fileprovider/ordenes/${it.name}" }

/**
 * Todo lo necesario para probar el repositorio de verdad (Room en memoria + servidor MockAPI simulado + sesión + fotos)
 * dentro de un test de Robolectric. Empieza con la sesión de `ana` iniciada.
 */
class FixtureRepo(val contexto: Context, citasApi: CitasApi? = null, usarApiPorDefecto: Boolean = true) {
    val servidor = MockApiServidor()
    val db: AppDatabase = AppDatabase.crear(contexto, enMemoria = true)
    val sesion = SesionManager(contexto.getSharedPreferences("sesion-fixture", Context.MODE_PRIVATE), db.usuarioDao())
    val fotos = fotoStoragePrueba(contexto)
    val repo = RoomLabRepository(
        db = db,
        sesion = sesion,
        citasApi = if (usarApiPorDefecto) crearCitasApi(servidor.urlBase()) else citasApi,
        medlinePlusApi = crearMedlinePlusApi(servidor.urlBase()),
        fotos = fotos
    )

    val lunes: Long = LocalDate.of(2026, 11, 16).toEpochDay()

    init {
        entrarComo("ana")
    }

    fun entrarComo(usuario: String) = runBlocking { check(sesion.iniciarSesion(usuario, "1234") is Resultado.Exito) }

    /** Apaga el servidor: desde ese momento toda llamada falla como si no hubiera internet (conexión rechazada). */
    fun cerrarRed() {
        servidor.cerrar()
    }

    fun cerrar() {
        db.close()
        servidor.cerrar()
    }

    suspend fun nuevoPaciente(documento: String = "1020304050", nombre: String = "Ana Gómez"): Long =
        (repo.guardarPaciente(Paciente(nombre = nombre, documento = documento, telefono = "3001234567", correo = "a@correo.com")) as Resultado.Exito).valor

    /** Agrega los exámenes a la orden y agenda (POST al servidor simulado + Room). Falla el test si no se pudo. */
    suspend fun agendar(pacienteId: Long, examenes: List<Int> = listOf(1, 2), fecha: Long = lunes): CitaCompleta {
        examenes.forEach { repo.alternarEnOrden(it) }
        val r = repo.crearCitaDesdeOrden(SolicitudCita(PacienteDestino.Existente(pacienteId), fecha, "7:00 a.m.", false, ""))
        return (r as Resultado.Exito).valor
    }

    fun contarFilas(tabla: String, donde: String = "1=1"): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $tabla WHERE $donde").use { it.moveToFirst(); it.getInt(0) }
}
