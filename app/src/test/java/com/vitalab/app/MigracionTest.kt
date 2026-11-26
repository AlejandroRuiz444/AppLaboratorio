package com.vitalab.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonParser
import com.vitalab.app.data.catalogoExamenes
import com.vitalab.app.data.local.AppDatabase
import com.vitalab.app.data.local.hashClave
import com.vitalab.app.data.local.usuariosDePrueba
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Migración 1 -> 2 con datos reales del 2.º corte: se arma un archivo de base v1 con las sentencias de `schemas/.../1.json`
 * (lo que Room de la versión anterior habría creado), se llenan las 6 tablas y se abre con la `AppDatabase` actual.
 * Al abrir, Room valida el esquema final contra las entidades: si la migración no deja el esquema EXACTO, esto lanza excepción.
 */
@RunWith(RobolectricTestRunner::class)
class MigracionTest {
    private val contexto: Context get() = ApplicationProvider.getApplicationContext()
    private var migrada: AppDatabase? = null
    private var fresca: AppDatabase? = null

    @Before
    fun crearBaseDeLaVersion1() {
        val archivo = contexto.getDatabasePath(AppDatabase.NOMBRE)
        archivo.parentFile?.mkdirs()
        archivo.delete()
        val v1 = SQLiteDatabase.openOrCreateDatabase(archivo, null)
        val esquema = JsonParser.parseString(File("schemas/com.vitalab.app.data.local.AppDatabase/1.json").readText(Charsets.UTF_8)).asJsonObject
        for (entidad in esquema.getAsJsonObject("database").getAsJsonArray("entities").map { it.asJsonObject }) {
            val tabla = entidad.get("tableName").asString
            v1.execSQL(entidad.get("createSql").asString.replace("\${TABLE_NAME}", tabla))
            entidad.getAsJsonArray("indices").map { it.asJsonObject }.forEach {
                v1.execSQL(it.get("createSql").asString.replace("\${TABLE_NAME}", tabla))
            }
        }
        sembrarDatosDelSegundoCorte(v1)
        v1.version = 1
        v1.close()
    }

    @After
    fun cerrar() {
        migrada?.close()
        fresca?.close()
    }

    private fun sembrarDatosDelSegundoCorte(db: SQLiteDatabase) {
        catalogoExamenes.forEach { e ->
            db.insert("examenes", null, ContentValues().apply {
                put("id", e.id); put("nombre", e.nombre); put("categoria", e.categoria.name); put("precio", e.precio)
                put("descripcion", e.descripcion); put("muestra", e.muestra); put("ayunoHoras", e.ayunoHoras)
                put("horasEntrega", e.horasEntrega); put("indicacion", e.indicacion); put("activo", 1)
            })
        }
        db.execSQL("INSERT INTO pacientes (id, nombre, documento, telefono, correo, creadoEn) VALUES (1, 'Marta Ruiz', '9988776655', '3001112233', 'm@m.com', 1000)")
        db.execSQL("INSERT INTO pacientes (id, nombre, documento, telefono, correo, creadoEn) VALUES (2, 'Luis Mora', '5566778899', '3002223344', 'l@l.com', 2000)")
        val cita = "INSERT INTO citas (id, codigo, pacienteId, fecha, hora, domicilio, direccion, estado, adultoMayor, subtotal, descuentoPaquete, descuentoAdultoMayor, recargoDomicilio, creadaEn)"
        db.execSQL("$cita VALUES (10, 'VL-1111', 1, 20408, '7:00 a.m.', 0, '', 'PROGRAMADA', 0, 73000, 0, 0, 0, 3000)")
        db.execSQL("$cita VALUES (11, 'VL-2222', 2, 20409, '8:00 a.m.', 1, 'Calle 1 # 2-3', 'COMPLETADA', 1, 12000, 0, 1800, 20000, 4000)")
        db.execSQL("INSERT INTO cita_examen (citaId, examenId, precio) VALUES (10, 1, 25000), (10, 3, 48000), (11, 2, 12000)")
        db.execSQL("INSERT INTO orden_items (examenId) VALUES (3), (8)")
        db.execSQL("INSERT INTO orden_ajustes (id, adultoMayor) VALUES (1, 1)")
    }

    private fun abrirMigrada(): AppDatabase = AppDatabase.crear(contexto).also {
        it.openHelper.writableDatabase // fuerza la migración y la validación del esquema
        migrada = it
    }

    private fun contar(db: AppDatabase, sql: String): Int =
        db.openHelper.readableDatabase.query(sql).use { it.moveToFirst(); it.getInt(0) }

    @Test
    fun losDatosDelSegundoCortePasanAlUsuarioUnoSinPerderNada() = runBlocking {
        val db = abrirMigrada()

        // Usuarios sembrados por la migración.
        val ana = db.usuarioDao().porUsuario("ana")!!
        val carlos = db.usuarioDao().porUsuario("carlos")!!
        assertEquals(1L to "Ana Torres", ana.id to ana.nombre)
        assertEquals(2L to "Carlos Mejía", carlos.id to carlos.nombre)
        assertEquals(hashClave("1234"), ana.claveHash)

        // Todo lo que había es de ana: 2 pacientes, 2 citas con sus 3 líneas (el DROP/RENAME no las arrastró), orden y switch.
        assertEquals(listOf("Luis Mora", "Marta Ruiz"), db.pacienteDao().observarConConteo(1).first().map { it.paciente.nombre })
        assertEquals(listOf(1, 1), db.pacienteDao().observarConConteo(1).first().map { it.totalCitas })
        val citas = db.citaDao().observarCompletas(1, null).first()
        assertEquals(setOf("VL-1111", "VL-2222"), citas.map { it.cita.codigo }.toSet())
        assertEquals(3, contar(db, "SELECT COUNT(*) FROM cita_examen"))
        assertEquals(listOf("Cuadro hemático" to 25_000, "Perfil lipídico" to 48_000), citas.first { it.cita.id == 10L }.detalle.map { it.examen.nombre to it.precio })
        assertTrue(citas.all { it.cita.usuarioId == 1L && it.cita.remoteId == null && it.cita.fotoOrden == null })
        val completada = citas.first { it.cita.id == 11L }.cita
        assertTrue(completada.adultoMayor && completada.domicilio) // conservó sus valores
        assertEquals(12_000 - 1_800 + 20_000, completada.total)
        assertEquals(listOf(3, 8), db.ordenDao().examenes(1).map { it.id })
        assertEquals(true, db.ordenDao().adultoMayor(1))

        // Carlos arranca vacío: nada del 2.º corte es suyo.
        assertTrue(db.pacienteDao().observarConConteo(2).first().isEmpty())
        assertTrue(db.citaDao().observarCompletas(2, null).first().isEmpty())
        assertTrue(db.ordenDao().examenes(2).isEmpty())
        assertNull(db.ordenDao().adultoMayor(2))
    }

    @Test
    fun elCatalogoGanaElLoincDeLosOnceExamenes() = runBlocking {
        val db = abrirMigrada()
        val examenes = db.examenDao().observarTodos().first()
        assertEquals(11, examenes.size)
        assertEquals(catalogoExamenes.map { it.id to it.loinc }, examenes.map { it.id to it.loinc })
        assertEquals("58410-2", examenes.first { it.id == 1 }.loinc)
        assertEquals("56888-1", examenes.first { it.id == 11 }.loinc)
    }

    @Test
    fun unaBaseMigradaYUnaRecienCreadaTienenElMismoEsquemaYLasMismasSemillas() = runBlocking {
        val vieja = abrirMigrada()
        val nueva = AppDatabase.crear(contexto, enMemoria = true).also { fresca = it }
        nueva.openHelper.writableDatabase

        assertEquals(estructura(nueva.openHelper.writableDatabase), estructura(vieja.openHelper.writableDatabase))
        assertEquals(nueva.usuarioDao().porUsuario("carlos"), vieja.usuarioDao().porUsuario("carlos"))
        assertEquals(nueva.usuarioDao().porUsuario("ana"), vieja.usuarioDao().porUsuario("ana"))
        assertEquals(nueva.examenDao().observarTodos().first(), vieja.examenDao().observarTodos().first())
        assertEquals(usuariosDePrueba.map { it.usuario }, listOf("ana", "carlos"))
    }

    @Test
    fun despuesDeMigrarSeSigueEscribiendoConIdsNuevosYSinChoquesEntreUsuarios() = runBlocking {
        val db = abrirMigrada()
        val dao = db.pacienteDao()
        // El mismo documento es válido para otro usuario (el índice único ahora es por usuario) pero no dos veces para el mismo.
        val nuevo = com.vitalab.app.data.local.Paciente(nombre = "Marta Ruiz", documento = "9988776655", telefono = "3", correo = "c", usuarioId = 2)
        val id = dao.insertar(nuevo)
        assertEquals(3L, id) // el autoincremento siguió después del 2
        val repetido = runCatching { dao.insertar(nuevo) }
        assertTrue(repetido.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
    }

    /** Foto estructural de la base: columnas, claves foráneas e índices de cada tabla (ignora las tablas internas). */
    private fun estructura(db: SupportSQLiteDatabase): Map<String, List<String>> {
        val tablas = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT IN ('sqlite_sequence','room_master_table','android_metadata') ORDER BY name")
            .use { c -> generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList() }
        return tablas.associateWith { t ->
            val filas = mutableListOf<String>()
            db.query("PRAGMA table_info(`$t`)").use { c ->
                while (c.moveToNext()) filas += "col ${c.getString(1)} ${c.getString(2)} notnull=${c.getInt(3)} default=${c.getString(4)} pk=${c.getInt(5)}"
            }
            db.query("PRAGMA foreign_key_list(`$t`)").use { c ->
                while (c.moveToNext()) filas += "fk ${c.getString(3)} -> ${c.getString(2)}.${c.getString(4)} del=${c.getString(6)} upd=${c.getString(5)}"
            }
            db.query("PRAGMA index_list(`$t`)").use { c ->
                val indices = mutableListOf<Pair<String, Int>>()
                while (c.moveToNext()) indices += c.getString(1) to c.getInt(2)
                indices.filter { !it.first.startsWith("sqlite_autoindex") }.sortedBy { it.first }.forEach { (nombre, unico) ->
                    val columnas = mutableListOf<String>()
                    db.query("PRAGMA index_info(`$nombre`)").use { ci -> while (ci.moveToNext()) columnas += ci.getString(2) }
                    filas += "idx $nombre unique=$unico ${columnas.joinToString(",")}"
                }
            }
            filas
        }
    }
}
