package com.vitalab.app.data.remote

import com.vitalab.app.data.local.Cita
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.local.LineaCita
import com.vitalab.app.data.local.Paciente
import java.time.LocalDate

/**
 * Room -> servidor. El servidor guarda la cita "aplanada": el paciente va como copia (snapshot) dentro de la cita,
 * porque en MockAPI no existe la tabla de pacientes. `id` queda null (lo asigna el servidor al crear; al actualizar va en la URL).
 */
fun citaADto(cita: Cita, paciente: Paciente, lineas: List<LineaCita>): CitaDto = CitaDto(
    usuarioId = cita.usuarioId,
    codigo = cita.codigo,
    pacienteNombre = paciente.nombre,
    pacienteDocumento = paciente.documento,
    pacienteTelefono = paciente.telefono,
    pacienteCorreo = paciente.correo,
    fecha = cita.fechaLocal.toString(), // ISO yyyy-MM-dd
    hora = cita.hora,
    direccion = cita.direccion,
    estado = cita.estado.name,
    subtotal = cita.subtotal,
    descuentoPaquete = cita.descuentoPaquete,
    descuentoAdultoMayor = cita.descuentoAdultoMayor,
    recargoDomicilio = cita.recargoDomicilio,
    creadaEn = cita.creadaEn,
    domicilio = cita.domicilio,
    adultoMayor = cita.adultoMayor,
    examenes = lineas.map { ExamenCitaDto(examenId = it.examen.id, nombre = it.examen.nombre, precio = it.precio) }
)

/** Una cita del servidor ya validada y convertida; `cita.id`, `pacienteId` y `fotoOrden` los completa el repositorio. */
data class CitaRemota(
    val remoteId: String,
    val cita: Cita,
    val paciente: Paciente,
    /** examenId -> precio cobrado, tal como lo dice el servidor (aún sin filtrar contra el catálogo local). */
    val precios: Map<Int, Int>
)

/**
 * Servidor -> Room. Devuelve null si el registro no sirve: no es de `usuarioId` (el servidor puede ignorar el filtro del
 * GET, por eso se vuelve a filtrar aquí), o le faltan datos imprescindibles (id, código, fecha válida, hora, estado
 * válido, paciente). Los números y booleanos que falten se toman como 0 / false. Un registro malo se omite sin tumbar la sincronización.
 */
fun CitaDto.aLocal(usuarioId: Long): CitaRemota? {
    val remoteId = id?.takeIf { it.isNotBlank() } ?: return null
    if (this.usuarioId != usuarioId) return null
    val codigo = codigo?.takeIf { it.isNotBlank() } ?: return null
    val fecha = fecha?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val hora = hora?.takeIf { it.isNotBlank() } ?: return null
    val estado = estado?.let { e -> EstadoCita.entries.firstOrNull { it.name == e } } ?: return null
    val documento = pacienteDocumento?.takeIf { it.isNotBlank() } ?: return null
    val nombre = pacienteNombre?.takeIf { it.isNotBlank() } ?: return null
    return CitaRemota(
        remoteId = remoteId,
        cita = Cita(
            codigo = codigo,
            pacienteId = 0,
            fecha = fecha.toEpochDay(),
            hora = hora,
            domicilio = domicilio ?: false,
            direccion = direccion.orEmpty(),
            estado = estado,
            adultoMayor = adultoMayor ?: false,
            subtotal = subtotal ?: 0,
            descuentoPaquete = descuentoPaquete ?: 0,
            descuentoAdultoMayor = descuentoAdultoMayor ?: 0,
            recargoDomicilio = recargoDomicilio ?: 0,
            creadaEn = creadaEn ?: System.currentTimeMillis(),
            usuarioId = usuarioId,
            remoteId = remoteId
        ),
        paciente = Paciente(
            nombre = nombre, documento = documento, telefono = pacienteTelefono.orEmpty(), correo = pacienteCorreo.orEmpty(),
            usuarioId = usuarioId
        ),
        precios = examenes.orEmpty().mapNotNull { e ->
            val examenId = e.examenId
            val precio = e.precio
            if (examenId != null && precio != null) examenId to precio else null
        }.toMap()
    )
}
