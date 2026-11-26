package com.vitalab.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.vitalab.app.data.Examen
import kotlinx.coroutines.flow.Flow

// Lecturas -> Flow (la UI se actualiza sola cuando cambia la tabla). Escrituras -> suspend.
// Todo lo que es de un usuario (pacientes, citas, orden) lleva `usuarioId` en el WHERE: así un usuario
// nunca ve ni toca datos de otro, aunque conozca un id. El catálogo de exámenes y los usuarios son globales.

@Dao
interface UsuarioDao {
    @Query("SELECT * FROM usuarios WHERE usuario = :usuario LIMIT 1")
    suspend fun porUsuario(usuario: String): Usuario?

    @Query("SELECT * FROM usuarios WHERE id = :id")
    fun observar(id: Long): Flow<Usuario?>
}

@Dao
interface ExamenDao {
    @Query("SELECT * FROM examenes WHERE activo = 1 ORDER BY id")
    fun observarActivos(): Flow<List<Examen>>

    @Query("SELECT * FROM examenes ORDER BY id")
    fun observarTodos(): Flow<List<Examen>>

    @Query("SELECT * FROM examenes WHERE id = :id")
    suspend fun obtener(id: Int): Examen?

    @Query("SELECT id FROM examenes")
    suspend fun ids(): List<Int>

    @Insert
    suspend fun insertar(examen: Examen): Long

    @Update
    suspend fun actualizar(examen: Examen)

    @Query("UPDATE examenes SET activo = :activo WHERE id = :id")
    suspend fun cambiarActivo(id: Int, activo: Boolean)
}

@Dao
interface PacienteDao {
    @Query(
        """SELECT p.*, (SELECT COUNT(*) FROM citas c WHERE c.pacienteId = p.id) AS totalCitas
           FROM pacientes p WHERE p.usuarioId = :usuarioId ORDER BY p.nombre COLLATE NOCASE"""
    )
    fun observarConConteo(usuarioId: Long): Flow<List<PacienteConConteo>>

    @Query("SELECT * FROM pacientes WHERE id = :id AND usuarioId = :usuarioId")
    suspend fun obtener(id: Long, usuarioId: Long): Paciente?

    @Query("SELECT * FROM pacientes WHERE documento = :documento AND usuarioId = :usuarioId LIMIT 1")
    suspend fun porDocumento(documento: String, usuarioId: Long): Paciente?

    @Insert
    suspend fun insertar(paciente: Paciente): Long

    @Update
    suspend fun actualizar(paciente: Paciente)

    /** Las citas del paciente se eliminan solas (FK con CASCADE). */
    @Query("DELETE FROM pacientes WHERE id = :id AND usuarioId = :usuarioId")
    suspend fun eliminar(id: Long, usuarioId: Long)
}

@Dao
abstract class CitaDao {
    @Insert
    abstract suspend fun insertar(cita: Cita): Long

    @Insert
    abstract suspend fun insertarLineas(lineas: List<CitaExamen>)

    /** Cita y sus líneas se guardan juntas o no se guarda nada. `precios`: examenId -> precio de ese momento. */
    @Transaction
    open suspend fun crearConLineas(cita: Cita, precios: Map<Int, Int>): Long {
        val id = insertar(cita)
        insertarLineas(precios.map { (examenId, precio) -> CitaExamen(id, examenId, precio) })
        return id
    }

    @Query("SELECT COUNT(*) FROM citas WHERE codigo = :codigo AND usuarioId = :usuarioId")
    abstract suspend fun contarPorCodigo(codigo: String, usuarioId: Long): Int

    // Primero las programadas (la más próxima arriba), después el historial (lo más reciente arriba).
    @Transaction
    @Query(
        """SELECT * FROM citas WHERE usuarioId = :usuarioId AND (:estado IS NULL OR estado = :estado)
           ORDER BY (estado != 'PROGRAMADA'), CASE WHEN estado = 'PROGRAMADA' THEN fecha ELSE -fecha END, id"""
    )
    abstract fun observarCompletas(usuarioId: Long, estado: EstadoCita?): Flow<List<CitaCompleta>>

    @Transaction
    @Query("SELECT * FROM citas WHERE id = :id AND usuarioId = :usuarioId")
    abstract fun observarCompleta(id: Long, usuarioId: Long): Flow<CitaCompleta?>

    @Transaction
    @Query("SELECT * FROM citas WHERE id = :id AND usuarioId = :usuarioId")
    abstract suspend fun obtenerCompleta(id: Long, usuarioId: Long): CitaCompleta?

    @Transaction
    @Query("SELECT * FROM citas WHERE usuarioId = :usuarioId AND estado = 'PROGRAMADA' AND fecha >= :desde ORDER BY fecha, id")
    abstract fun observarProgramadasDesde(usuarioId: Long, desde: Long): Flow<List<CitaCompleta>>

    /** Devuelve cuántas filas cambió: 0 si la cita no existe o ya no está PROGRAMADA. */
    @Query("UPDATE citas SET estado = :nuevo WHERE id = :id AND usuarioId = :usuarioId AND estado = 'PROGRAMADA'")
    abstract suspend fun cambiarEstadoSiProgramada(id: Long, usuarioId: Long, nuevo: EstadoCita): Int

    @Query(
        """UPDATE citas SET fecha = :fecha, hora = :hora, domicilio = :domicilio, direccion = :direccion,
           recargoDomicilio = :recargo WHERE id = :id AND usuarioId = :usuarioId AND estado = 'PROGRAMADA'"""
    )
    abstract suspend fun reprogramarSiProgramada(
        id: Long, usuarioId: Long, fecha: Long, hora: String, domicilio: Boolean, direccion: String, recargo: Int
    ): Int

    @Query("UPDATE citas SET remoteId = :remoteId WHERE id = :id AND usuarioId = :usuarioId")
    abstract suspend fun fijarRemoteId(id: Long, usuarioId: Long, remoteId: String)

    @Query("UPDATE citas SET fotoOrden = :ruta WHERE id = :id AND usuarioId = :usuarioId")
    abstract suspend fun fijarFoto(id: Long, usuarioId: Long, ruta: String?): Int

    @Query("SELECT COUNT(*) FROM citas WHERE usuarioId = :usuarioId AND fotoOrden = :ruta")
    abstract suspend fun contarConFoto(usuarioId: Long, ruta: String): Int

    @Query("DELETE FROM citas WHERE id = :id AND usuarioId = :usuarioId")
    abstract suspend fun eliminar(id: Long, usuarioId: Long): Int

    // --- Para sincronizar con el servidor y para borrar un paciente con sus citas ---

    @Query("SELECT * FROM citas WHERE id = :id AND usuarioId = :usuarioId")
    abstract suspend fun obtener(id: Long, usuarioId: Long): Cita?

    @Query("SELECT * FROM citas WHERE usuarioId = :usuarioId AND remoteId = :remoteId LIMIT 1")
    abstract suspend fun porRemoteId(usuarioId: Long, remoteId: String): Cita?

    @Query("SELECT * FROM citas WHERE usuarioId = :usuarioId AND codigo = :codigo LIMIT 1")
    abstract suspend fun porCodigo(usuarioId: Long, codigo: String): Cita?

    @Query("SELECT * FROM citas WHERE usuarioId = :usuarioId AND remoteId IS NOT NULL")
    abstract suspend fun conRemoteId(usuarioId: Long): List<Cita>

    @Query("SELECT * FROM citas WHERE pacienteId = :pacienteId AND usuarioId = :usuarioId")
    abstract suspend fun delPaciente(pacienteId: Long, usuarioId: Long): List<Cita>

    /** Actualiza la fila por su clave primaria (el repositorio ya comprobó que es del usuario). */
    @Update
    abstract suspend fun actualizar(cita: Cita)

    @Query("DELETE FROM cita_examen WHERE citaId = :citaId")
    abstract suspend fun borrarLineas(citaId: Long)

    /** Cambia las líneas de una cita por las que llegaron del servidor. */
    @Transaction
    open suspend fun reemplazarLineas(citaId: Long, precios: Map<Int, Int>) {
        borrarLineas(citaId)
        insertarLineas(precios.map { (examenId, precio) -> CitaExamen(citaId, examenId, precio) })
    }
}

@Dao
abstract class OrdenDao {
    @Query("SELECT e.* FROM examenes e JOIN orden_items o ON o.examenId = e.id WHERE o.usuarioId = :usuarioId ORDER BY e.id")
    abstract fun observarExamenes(usuarioId: Long): Flow<List<Examen>>

    @Query("SELECT e.* FROM examenes e JOIN orden_items o ON o.examenId = e.id WHERE o.usuarioId = :usuarioId ORDER BY e.id")
    abstract suspend fun examenes(usuarioId: Long): List<Examen>

    @Query("SELECT adultoMayor FROM orden_ajustes WHERE usuarioId = :usuarioId")
    abstract fun observarAdultoMayor(usuarioId: Long): Flow<Boolean?>

    @Query("SELECT adultoMayor FROM orden_ajustes WHERE usuarioId = :usuarioId")
    abstract suspend fun adultoMayor(usuarioId: Long): Boolean?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun guardarAjuste(ajuste: OrdenAjuste)

    @Query("DELETE FROM orden_items WHERE usuarioId = :usuarioId AND examenId = :examenId")
    abstract suspend fun quitar(usuarioId: Long, examenId: Int): Int

    /** Un examen desactivado sale de la orden de TODOS los usuarios (el catálogo es global). */
    @Query("DELETE FROM orden_items WHERE examenId = :examenId")
    abstract suspend fun quitarDeTodas(examenId: Int)

    // Solo agrega exámenes activos: un examen desactivado no se puede pedir.
    @Query("INSERT OR IGNORE INTO orden_items(usuarioId, examenId) SELECT :usuarioId, id FROM examenes WHERE id = :examenId AND activo = 1")
    abstract suspend fun agregarSiActivo(usuarioId: Long, examenId: Int)

    /** Agrega el examen si no está en la orden y lo quita si ya estaba. */
    @Transaction
    open suspend fun alternar(usuarioId: Long, examenId: Int) {
        if (quitar(usuarioId, examenId) == 0) agregarSiActivo(usuarioId, examenId)
    }

    @Query("DELETE FROM orden_items WHERE usuarioId = :usuarioId")
    abstract suspend fun vaciar(usuarioId: Long)
}

@Dao
interface EstadisticasDao {
    @Query("SELECT estado, COUNT(*) AS cantidad FROM citas WHERE usuarioId = :usuarioId GROUP BY estado")
    fun citasPorEstado(usuarioId: Long): Flow<List<ConteoEstado>>

    @Query(
        """SELECT COALESCE(SUM(subtotal - descuentoPaquete - descuentoAdultoMayor + recargoDomicilio), 0)
           FROM citas WHERE usuarioId = :usuarioId AND estado = 'COMPLETADA'"""
    )
    fun ingresosCompletadas(usuarioId: Long): Flow<Int>

    @Query(
        """SELECT COALESCE(SUM(descuentoPaquete + descuentoAdultoMayor), 0)
           FROM citas WHERE usuarioId = :usuarioId AND estado != 'CANCELADA'"""
    )
    fun ahorroPorDescuentos(usuarioId: Long): Flow<Int>

    @Query(
        """SELECT e.id AS examenId, e.nombre AS nombre, COUNT(*) AS veces
           FROM cita_examen ce
           JOIN citas c ON c.id = ce.citaId
           JOIN examenes e ON e.id = ce.examenId
           WHERE c.usuarioId = :usuarioId AND c.estado != 'CANCELADA'
           GROUP BY e.id ORDER BY veces DESC, e.nombre LIMIT :limite"""
    )
    fun examenesMasSolicitados(usuarioId: Long, limite: Int): Flow<List<ExamenPopular>>

    @Query(
        """SELECT p.id AS pacienteId, p.nombre AS nombre, COUNT(c.id) AS total
           FROM pacientes p JOIN citas c ON c.pacienteId = p.id
           WHERE p.usuarioId = :usuarioId
           GROUP BY p.id ORDER BY total DESC, p.nombre"""
    )
    fun citasPorPaciente(usuarioId: Long): Flow<List<CitasPorPaciente>>
}
