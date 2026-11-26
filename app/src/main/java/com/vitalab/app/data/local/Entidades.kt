package com.vitalab.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.vitalab.app.data.Examen
import com.vitalab.app.data.Resumen
import java.time.LocalDate

enum class EstadoCita(val etiqueta: String) {
    PROGRAMADA("Programada"),
    COMPLETADA("Completada"),
    CANCELADA("Cancelada")
}

/**
 * Persona que inicia sesión. La clave se guarda como hash SHA-256 (sin sal: es una app de práctica con
 * usuarios de prueba, no autenticación real). El nombre de usuario va siempre en minúsculas.
 */
@Entity(tableName = "usuarios", indices = [Index(value = ["usuario"], unique = true)])
data class Usuario(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val usuario: String,
    val claveHash: String,
    /** Nombre para mostrar (saludo). */
    val nombre: String
)

/**
 * Quien se hace los exámenes. Pertenece a un usuario: el documento es único solo dentro de ese usuario.
 * `usuarioId = 0` significa "sin asignar": el repositorio siempre lo sobrescribe con el usuario de la sesión al guardar.
 */
@Entity(tableName = "pacientes", indices = [Index(value = ["usuarioId", "documento"], unique = true)])
data class Paciente(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nombre: String,
    val documento: String,
    val telefono: String,
    val correo: String,
    val creadoEn: Long = System.currentTimeMillis(),
    val usuarioId: Long = 0
)

/**
 * Toma de muestra agendada. Guarda una "foto" del costo (subtotal, descuentos, recargo) para que
 * cambiar precios del catálogo después no altere citas ya agendadas.
 * Si se elimina el paciente, sus citas se eliminan con él (CASCADE).
 */
@Entity(
    tableName = "citas",
    foreignKeys = [ForeignKey(Paciente::class, parentColumns = ["id"], childColumns = ["pacienteId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("pacienteId"), Index(value = ["usuarioId", "codigo"], unique = true)]
)
data class Cita(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val codigo: String,
    val pacienteId: Long,
    /** Día de la cita como `LocalDate.toEpochDay()`. */
    val fecha: Long,
    /** Texto tomado de `FRANJAS`, p. ej. "7:30 a.m.". */
    val hora: String,
    val domicilio: Boolean,
    val direccion: String,
    val estado: EstadoCita = EstadoCita.PROGRAMADA,
    val adultoMayor: Boolean,
    val subtotal: Int,
    val descuentoPaquete: Int,
    val descuentoAdultoMayor: Int,
    val recargoDomicilio: Int,
    val creadaEn: Long = System.currentTimeMillis(),
    /** Dueño de la cita (el repositorio lo fija con el usuario de la sesión). */
    val usuarioId: Long = 0,
    /** Id que le puso el servidor (MockAPI, texto). null = cita que solo existe en este teléfono (p. ej. la del 2.º corte). */
    val remoteId: String? = null,
    /** Ruta RELATIVA a `filesDir` de la foto de la orden médica (`ordenes/…jpg`), o null si no tiene foto. */
    val fotoOrden: String? = null
) {
    // Propiedades derivadas (sin campo): Room no las guarda.
    val fechaLocal: LocalDate get() = LocalDate.ofEpochDay(fecha)
    val resumen: Resumen get() = Resumen(subtotal, descuentoPaquete, descuentoAdultoMayor, recargoDomicilio)
    val total: Int get() = resumen.total
}

/** Tabla puente Cita N—M Examen, con el precio que tenía el examen al agendar. */
@Entity(
    tableName = "cita_examen",
    primaryKeys = ["citaId", "examenId"],
    foreignKeys = [
        ForeignKey(Cita::class, parentColumns = ["id"], childColumns = ["citaId"], onDelete = ForeignKey.CASCADE),
        // Sin CASCADE: un examen con citas no se puede borrar de verdad (solo desactivar).
        ForeignKey(Examen::class, parentColumns = ["id"], childColumns = ["examenId"])
    ],
    indices = [Index("examenId")]
)
data class CitaExamen(
    val citaId: Long,
    val examenId: Int,
    val precio: Int
)

/** Un examen dentro de la orden en curso de un usuario (el "carrito"). Persiste al cerrar la app. */
@Entity(
    tableName = "orden_items",
    primaryKeys = ["usuarioId", "examenId"],
    foreignKeys = [ForeignKey(Examen::class, parentColumns = ["id"], childColumns = ["examenId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("examenId")]
)
data class OrdenItem(val usuarioId: Long, val examenId: Int)

/**
 * Ajustes de la orden en curso de un usuario: una fila por usuario. Vive en Room y no en un ViewModel porque
 * el switch "adulto mayor" lo leen varias pantallas, cada una con su propio ViewModel.
 */
@Entity(tableName = "orden_ajustes")
data class OrdenAjuste(@PrimaryKey val usuarioId: Long, val adultoMayor: Boolean)
