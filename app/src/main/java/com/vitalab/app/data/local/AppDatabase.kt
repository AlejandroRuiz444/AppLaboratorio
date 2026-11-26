package com.vitalab.app.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import com.vitalab.app.data.Examen
import com.vitalab.app.data.catalogoExamenes
import java.security.MessageDigest

@Database(
    entities = [
        Usuario::class, Examen::class, Paciente::class, Cita::class, CitaExamen::class, OrdenItem::class, OrdenAjuste::class
    ],
    version = 2,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun usuarioDao(): UsuarioDao
    abstract fun examenDao(): ExamenDao
    abstract fun pacienteDao(): PacienteDao
    abstract fun citaDao(): CitaDao
    abstract fun ordenDao(): OrdenDao
    abstract fun estadisticasDao(): EstadisticasDao

    companion object {
        const val NOMBRE = "vitalab.db"

        /** `enMemoria = true` crea una base que se descarta al cerrar (pruebas); también se siembra. */
        fun crear(context: Context, enMemoria: Boolean = false): AppDatabase {
            val constructor = if (enMemoria) {
                Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            } else {
                Room.databaseBuilder(context, AppDatabase::class.java, NOMBRE)
            }
            // Sin fallbackToDestructiveMigration: si falta una migración la app falla en voz alta en vez de borrar datos.
            return constructor.addMigrations(MIGRACION_1_2).addCallback(SembrarDatos).build()
        }
    }
}

/** Hash SHA-256 en hexadecimal. Ver el aviso de seguridad en [Usuario]. */
fun hashClave(clave: String): String =
    MessageDigest.getInstance("SHA-256").digest(clave.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

/** Usuarios de prueba (se siembran al crear la base y en la migración 1 -> 2). */
val usuariosDePrueba = listOf(
    Usuario(1, "ana", hashClave("1234"), "Ana Torres"),
    Usuario(2, "carlos", hashClave("1234"), "Carlos Mejía")
)

/**
 * Siembra usuarios y catálogo una sola vez, cuando Room crea el archivo de la base.
 *
 * Se escribe con el `db` que llega a `onCreate` y NO con un DAO: en ese momento la instancia de
 * AppDatabase todavía no está lista (usar `instancia.examenDao()` aquí lanza error o se cuelga).
 * Corre dentro de la transacción de creación: o queda todo o no queda nada.
 */
private object SembrarDatos : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        usuariosDePrueba.forEach { u ->
            val fila = ContentValues().apply {
                put("id", u.id)
                put("usuario", u.usuario)
                put("claveHash", u.claveHash)
                put("nombre", u.nombre)
            }
            db.insert("usuarios", SQLiteDatabase.CONFLICT_ABORT, fila)
        }
        catalogoExamenes.forEach { e ->
            val fila = ContentValues().apply {
                put("id", e.id)
                put("nombre", e.nombre)
                put("categoria", e.categoria.name)
                put("precio", e.precio)
                put("descripcion", e.descripcion)
                put("muestra", e.muestra)
                put("ayunoHoras", e.ayunoHoras)
                put("horasEntrega", e.horasEntrega)
                put("indicacion", e.indicacion)
                put("activo", if (e.activo) 1 else 0)
                put("loinc", e.loinc)
            }
            db.insert("examenes", SQLiteDatabase.CONFLICT_ABORT, fila)
        }
    }
}
