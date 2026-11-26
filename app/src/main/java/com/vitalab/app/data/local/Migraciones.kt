package com.vitalab.app.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 (2.º corte) -> v2 (3.er corte): usuarios, datos por usuario, citas remotas y foto, LOINC.
 *
 * Todo lo que ya existía pasa al usuario 1 (ana). Las tablas con clave o índice nuevos se recrean (crear -> copiar ->
 * borrar -> renombrar) con EXACTAMENTE el esquema que Room genera para las entidades; así una base migrada y una
 * recién creada quedan idénticas (la prueba de migración lo comprueba). Esta migración está congelada en el tiempo:
 * no usa las clases actuales (catálogo, hashClave...) para que un cambio futuro no la altere.
 *
 * Room corre las migraciones con las claves foráneas apagadas (se activan después, en `onOpen`), por eso `DROP TABLE citas`
 * no arrastra a `cita_examen` por CASCADE; la prueba comprueba que las líneas sobreviven.
 */
val MIGRACION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // --- Usuarios (hash SHA-256 de "1234") ---
        db.execSQL("CREATE TABLE IF NOT EXISTS `usuarios` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `usuario` TEXT NOT NULL, `claveHash` TEXT NOT NULL, `nombre` TEXT NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_usuarios_usuario` ON `usuarios` (`usuario`)")
        db.execSQL("INSERT INTO usuarios (id, usuario, claveHash, nombre) VALUES (1, 'ana', '$HASH_1234', 'Ana Torres')")
        db.execSQL("INSERT INTO usuarios (id, usuario, claveHash, nombre) VALUES (2, 'carlos', '$HASH_1234', 'Carlos Mejía')")

        // --- Exámenes: columna LOINC (nullable) y valores de los 11 del catálogo ---
        db.execSQL("ALTER TABLE examenes ADD COLUMN `loinc` TEXT")
        LOINC_CATALOGO.forEach { (id, codigo) -> db.execSQL("UPDATE examenes SET loinc = '$codigo' WHERE id = $id") }

        // --- Pacientes: usuarioId + índice único (usuarioId, documento) ---
        db.execSQL("CREATE TABLE `pacientes_nueva` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `nombre` TEXT NOT NULL, `documento` TEXT NOT NULL, `telefono` TEXT NOT NULL, `correo` TEXT NOT NULL, `creadoEn` INTEGER NOT NULL, `usuarioId` INTEGER NOT NULL)")
        db.execSQL("INSERT INTO pacientes_nueva (id, nombre, documento, telefono, correo, creadoEn, usuarioId) SELECT id, nombre, documento, telefono, correo, creadoEn, 1 FROM pacientes")
        db.execSQL("DROP TABLE pacientes")
        db.execSQL("ALTER TABLE pacientes_nueva RENAME TO pacientes")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_pacientes_usuarioId_documento` ON `pacientes` (`usuarioId`, `documento`)")

        // --- Citas: usuarioId, remoteId, fotoOrden + índice único (usuarioId, codigo) ---
        db.execSQL("CREATE TABLE `citas_nueva` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `codigo` TEXT NOT NULL, `pacienteId` INTEGER NOT NULL, `fecha` INTEGER NOT NULL, `hora` TEXT NOT NULL, `domicilio` INTEGER NOT NULL, `direccion` TEXT NOT NULL, `estado` TEXT NOT NULL, `adultoMayor` INTEGER NOT NULL, `subtotal` INTEGER NOT NULL, `descuentoPaquete` INTEGER NOT NULL, `descuentoAdultoMayor` INTEGER NOT NULL, `recargoDomicilio` INTEGER NOT NULL, `creadaEn` INTEGER NOT NULL, `usuarioId` INTEGER NOT NULL, `remoteId` TEXT, `fotoOrden` TEXT, FOREIGN KEY(`pacienteId`) REFERENCES `pacientes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("INSERT INTO citas_nueva (id, codigo, pacienteId, fecha, hora, domicilio, direccion, estado, adultoMayor, subtotal, descuentoPaquete, descuentoAdultoMayor, recargoDomicilio, creadaEn, usuarioId, remoteId, fotoOrden) SELECT id, codigo, pacienteId, fecha, hora, domicilio, direccion, estado, adultoMayor, subtotal, descuentoPaquete, descuentoAdultoMayor, recargoDomicilio, creadaEn, 1, NULL, NULL FROM citas")
        db.execSQL("DROP TABLE citas")
        db.execSQL("ALTER TABLE citas_nueva RENAME TO citas")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_citas_pacienteId` ON `citas` (`pacienteId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_citas_usuarioId_codigo` ON `citas` (`usuarioId`, `codigo`)")

        // --- Orden en curso: la clave pasa a ser (usuarioId, examenId) ---
        db.execSQL("CREATE TABLE `orden_items_nueva` (`usuarioId` INTEGER NOT NULL, `examenId` INTEGER NOT NULL, PRIMARY KEY(`usuarioId`, `examenId`), FOREIGN KEY(`examenId`) REFERENCES `examenes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("INSERT INTO orden_items_nueva (usuarioId, examenId) SELECT 1, examenId FROM orden_items")
        db.execSQL("DROP TABLE orden_items")
        db.execSQL("ALTER TABLE orden_items_nueva RENAME TO orden_items")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_orden_items_examenId` ON `orden_items` (`examenId`)")

        // --- Ajustes de la orden: una fila por usuario (antes una sola con id = 1) ---
        db.execSQL("CREATE TABLE `orden_ajustes_nueva` (`usuarioId` INTEGER NOT NULL, `adultoMayor` INTEGER NOT NULL, PRIMARY KEY(`usuarioId`))")
        db.execSQL("INSERT INTO orden_ajustes_nueva (usuarioId, adultoMayor) SELECT 1, adultoMayor FROM orden_ajustes")
        db.execSQL("DROP TABLE orden_ajustes")
        db.execSQL("ALTER TABLE orden_ajustes_nueva RENAME TO orden_ajustes")
    }
}

private const val HASH_1234 = "03ac674216f3e15c761ee1a5e255f067953623c8b388b4459e13f978d7c846f4"

private val LOINC_CATALOGO = mapOf(
    1 to "58410-2", 2 to "1558-6", 3 to "57698-3", 4 to "4548-4", 5 to "2160-0", 6 to "3016-3",
    7 to "21198-7", 8 to "24357-6", 9 to "630-4", 10 to "5196-1", 11 to "56888-1"
)
