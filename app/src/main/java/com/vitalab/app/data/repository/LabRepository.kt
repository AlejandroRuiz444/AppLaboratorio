package com.vitalab.app.data.repository

import com.vitalab.app.data.Examen
import com.vitalab.app.data.local.CitaCompleta
import com.vitalab.app.data.local.CitasPorPaciente
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.local.ExamenPopular
import com.vitalab.app.data.local.Paciente
import com.vitalab.app.data.local.PacienteConConteo
import com.vitalab.app.data.local.Usuario
import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * Resultado de una operación que puede fallar. `mensaje` ya está listo para mostrar.
 * `reintentable` = true cuando volver a intentar tiene sentido (sin conexión, error 5xx del servidor): la pantalla
 * debe ofrecer «Reintentar». Es false en errores de reglas ("tu orden está vacía") o 4xx.
 */
sealed interface Resultado<out T> {
    data class Exito<out T>(val valor: T) : Resultado<T>
    data class Error(val mensaje: String, val reintentable: Boolean = false) : Resultado<Nothing>
}

/** Para quién es la cita: un paciente que ya existe, o uno nuevo que se crea en la misma transacción. */
sealed interface PacienteDestino {
    data class Existente(val id: Long) : PacienteDestino
    data class Nuevo(val paciente: Paciente) : PacienteDestino
}

/** Datos que elige el usuario al agendar; los exámenes y descuentos salen de la orden guardada. */
data class SolicitudCita(
    val paciente: PacienteDestino,
    /** `LocalDate.toEpochDay()` */
    val fecha: Long,
    val hora: String,
    val domicilio: Boolean,
    val direccion: String
)

data class Estadisticas(
    /** Siempre trae las tres claves (con 0 si no hay citas en ese estado). */
    val citasPorEstado: Map<EstadoCita, Int> = EstadoCita.entries.associateWith { 0 },
    /** Suma de lo cobrado en citas COMPLETADAS. */
    val ingresos: Int = 0,
    /** Descuentos (paquete + adulto mayor) de las citas no canceladas. */
    val ahorro: Int = 0,
    /** Top 5, sin contar citas canceladas. */
    val topExamenes: List<ExamenPopular> = emptyList(),
    /** Todas las citas de cada paciente (cualquier estado), de mayor a menor. */
    val citasPorPaciente: List<CitasPorPaciente> = emptyList()
) {
    val totalCitas: Int get() = citasPorEstado.values.sum()
}

/** Una ficha de información de MedlinePlus sobre un examen. `resumen` ya es texto plano (sin HTML). */
data class EntradaInfo(val titulo: String, val resumen: String, val enlace: String?)

/** Qué respondió la API externa (MedlinePlus) para un examen. */
sealed interface InfoExterna {
    data class ConDatos(val entradas: List<EntradaInfo>) : InfoExterna

    /** El examen no tiene código LOINC o MedlinePlus no tiene fichas para él. No es un error. */
    data class SinDatos(val motivo: String) : InfoExterna

    data class Error(val mensaje: String, val reintentable: Boolean) : InfoExterna
}

/**
 * Una foto que la cámara va a escribir. `ruta` es relativa a `filesDir` (es la que se guarda en la cita al confirmar);
 * `uri` es el `content://` del FileProvider en texto (se pasa a `TakePicture.launch(Uri.parse(uri))`).
 */
data class CapturaFoto(val ruta: String, val uri: String)

/**
 * Único punto de acceso a los datos para los ViewModels.
 * Todo lo de un usuario (pacientes, citas, orden, estadísticas) se filtra por el usuario de la sesión; con la sesión
 * cerrada las lecturas emiten vacío y las escrituras devuelven un error («Inicia sesión para continuar.») o no hacen nada.
 */
interface LabRepository {
    // --- Sesión ---
    /** El usuario con sesión iniciada (para el saludo), o null. Se re-emite al cambiar de usuario. */
    fun usuarioActual(): Flow<Usuario?>
    /** Error con mensaje claro si faltan datos o no coinciden. En éxito la sesión queda iniciada y guardada. */
    suspend fun iniciarSesion(usuario: String, clave: String): Resultado<Usuario>
    fun cerrarSesion()

    // --- Catálogo de exámenes (global, igual para todos los usuarios) ---
    fun examenesActivos(): Flow<List<Examen>>
    /** Incluye los desactivados (para la pantalla de administración). */
    fun todosLosExamenes(): Flow<List<Examen>>
    suspend fun obtenerExamen(id: Int): Examen?
    /** `examen.id == 0` crea uno nuevo; otro id lo actualiza. Devuelve el id. */
    suspend fun guardarExamen(examen: Examen): Int
    /** Borrado lógico. Al desactivar, el examen sale también de la orden en curso (de todos los usuarios). */
    suspend fun cambiarActivoExamen(id: Int, activo: Boolean)
    /** Información de MedlinePlus (API externa, solo GET) sobre qué mide el examen, según su código LOINC. */
    suspend fun infoExternaExamen(examenId: Int): InfoExterna

    // --- Orden en curso (persistente, una por usuario) ---
    fun orden(): Flow<List<Examen>>
    fun adultoMayor(): Flow<Boolean>
    suspend fun alternarEnOrden(examenId: Int)
    suspend fun quitarDeOrden(examenId: Int)
    suspend fun setAdultoMayor(valor: Boolean)

    // --- Pacientes (CRUD, solo local, del usuario de la sesión) ---
    /** Filtra por nombre o documento; sin distinguir mayúsculas ni tildes. `""` devuelve todos. */
    fun pacientes(consulta: String = ""): Flow<List<PacienteConConteo>>
    suspend fun obtenerPaciente(id: Long): Paciente?
    /** `paciente.id == 0` crea; otro id actualiza. Error si el documento ya pertenece a otro paciente del usuario. */
    suspend fun guardarPaciente(paciente: Paciente): Resultado<Long>
    /**
     * Elimina también sus citas (CASCADE). Las citas del paciente que existen en el servidor se borran allí primero:
     * si eso falla (sin red) devuelve Error reintentable y no borra nada local, para que no reaparezcan al sincronizar.
     */
    suspend fun eliminarPaciente(id: Long): Resultado<Unit>

    // --- Citas (CRUD remoto en MockAPI + caché en Room; la lectura es siempre desde Room) ---
    /** `estado == null` = todas. `consulta` busca en nombre/documento del paciente y en el código. */
    fun citas(estado: EstadoCita?, consulta: String = ""): Flow<List<CitaCompleta>>
    fun cita(id: Long): Flow<CitaCompleta?>
    fun citasProgramadasDesde(epochDay: Long): Flow<List<CitaCompleta>>
    /**
     * POST al servidor y, solo si responde bien, guarda en Room cita + líneas con precio congelado y vacía la orden
     * (una transacción). Si la red falla no cambia nada local: Error(reintentable = true). Un solo envío a la vez.
     */
    suspend fun crearCitaDesdeOrden(solicitud: SolicitudCita): Resultado<CitaCompleta>
    /** Solo citas PROGRAMADA. PUT de la cita completa al servidor y luego Room. Recalcula el recargo de domicilio. */
    suspend fun reprogramarCita(id: Long, fecha: Long, hora: String, domicilio: Boolean, direccion: String): Resultado<Unit>
    /** Solo desde PROGRAMADA hacia COMPLETADA o CANCELADA. PUT al servidor y luego Room. */
    suspend fun cambiarEstadoCita(id: Long, estado: EstadoCita): Resultado<Unit>
    /** DELETE en el servidor y luego Room; borra también el archivo de la foto. Si el servidor dice 404, ya estaba borrada: éxito. */
    suspend fun eliminarCita(id: Long): Resultado<Unit>
    /** GET de las citas del usuario y reconciliación de Room por `remoteId` (inserta, actualiza y quita las que ya no existen allá). */
    suspend fun sincronizarCitas(): Resultado<Unit>

    // --- Foto de la orden médica de una cita (solo local; no se sube al servidor) ---
    /** Prepara el archivo y el URI para la cámara. Nada cambia en la cita hasta [confirmarCapturaFoto]. */
    suspend fun iniciarCapturaFoto(citaId: Long): Resultado<CapturaFoto>
    /** Asocia la foto tomada a la cita y borra la anterior. Error si la cámara no escribió nada. */
    suspend fun confirmarCapturaFoto(citaId: Long, ruta: String): Resultado<Unit>
    /** La cámara se canceló o falló: borra el archivo preparado. */
    suspend fun descartarCapturaFoto(ruta: String)
    /** El archivo de una ruta guardada en `Cita.fotoOrden`, o null si no hay ruta o el archivo ya no existe. */
    fun archivoFoto(ruta: String?): File?

    // --- Estadísticas (del usuario de la sesión) ---
    fun estadisticas(): Flow<Estadisticas>
}
