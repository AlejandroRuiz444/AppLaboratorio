package com.vitalab.app.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vitalab.app.data.indicacionesPreparacion
import com.vitalab.app.data.local.CitaCompleta
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.local.LineaCita
import com.vitalab.app.data.repository.LabRepository
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.navigation.Rutas
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Acciones que piden confirmación en el detalle de una cita. */
enum class AccionCita { CANCELAR, COMPLETAR, ELIMINAR }

data class CitaDetalleUiState(
    val cargando: Boolean = true,
    /** null mientras carga o si la cita no existe. */
    val cita: CitaCompleta? = null,
    val noEncontrada: Boolean = false,
    /** Exámenes con el precio que se cobró al agendar. */
    val lineas: List<LineaCita> = emptyList(),
    val indicaciones: List<String> = emptyList(),
    /** true solo si está PROGRAMADA: entonces se puede reprogramar, cancelar o completar. */
    val puedeModificar: Boolean = false,
    /** Si no es null, la pantalla muestra el diálogo de confirmación de esa acción. */
    val accionPendiente: AccionCita? = null,
    /** true mientras una operación remota (PUT/DELETE al servidor) está en curso: deshabilitar los botones. */
    val procesando: Boolean = false,
    /** Aviso de una sola vez (Snackbar): éxito o error ya redactado. Llamar `onMensajeMostrado()` al mostrarlo. */
    val mensaje: String? = null,
    /** true si `mensaje` es un error de red/servidor: ofrecer «Reintentar» (que llama `onReintentar()`). */
    val mensajeReintentable: Boolean = false,
    /** Pasa a true cuando se eliminó: la pantalla debe volver atrás. */
    val eliminada: Boolean = false,
    /** Foto de la orden médica de esta cita leída del disco, o null si no tiene (o el archivo ya no existe). */
    val foto: File? = null
)

/** Detalle de una cita (id en la ruta) con cambio de estado y eliminación (ambos contra el servidor) y su foto. */
class CitaDetalleViewModel(
    private val repo: LabRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val id: Long = savedStateHandle.get<Long>(Rutas.ARG_ID) ?: -1L

    private data class Interno(
        val accion: AccionCita? = null,
        val procesando: Boolean = false,
        val mensaje: String? = null,
        val mensajeReintentable: Boolean = false,
        val eliminada: Boolean = false
    )

    private val interno = MutableStateFlow(Interno())

    /** La última acción que falló por red: es lo que repite `onReintentar()` (sobrevive a que el aviso ya se haya mostrado). */
    private var accionFallida: AccionCita? = null

    val uiState: StateFlow<CitaDetalleUiState> = combine(repo.cita(id), interno) { cita, i ->
        val detalle = cita?.detalle.orEmpty()
        CitaDetalleUiState(
            cargando = false,
            cita = cita,
            // Tras eliminarla el flujo emite null: no es "no encontrada", es que ya se fue.
            noEncontrada = cita == null && !i.eliminada,
            lineas = detalle,
            indicaciones = indicacionesPreparacion(detalle.map { it.examen }),
            puedeModificar = cita?.cita?.estado == EstadoCita.PROGRAMADA,
            accionPendiente = i.accion,
            procesando = i.procesando,
            mensaje = i.mensaje,
            mensajeReintentable = i.mensajeReintentable,
            eliminada = i.eliminada,
            foto = repo.archivoFoto(cita?.cita?.fotoOrden)
        )
    }.stateIn(viewModelScope, Suscripcion, CitaDetalleUiState())

    fun onPedirAccion(accion: AccionCita) = interno.update { it.copy(accion = accion) }
    fun onDescartarAccion() = interno.update { it.copy(accion = null) }
    fun onMensajeMostrado() = interno.update { it.copy(mensaje = null, mensajeReintentable = false) }

    fun onConfirmarAccion() {
        val accion = interno.value.accion ?: return
        interno.update { it.copy(accion = null) }
        ejecutar(accion)
    }

    /** Repite la última acción que falló por red (cancelar, completar o eliminar). No hace nada si no hubo fallo. */
    fun onReintentar() {
        val accion = accionFallida ?: return
        ejecutar(accion)
    }

    private fun ejecutar(accion: AccionCita) {
        if (interno.value.procesando) return // un solo envío a la vez
        accionFallida = null
        interno.update { it.copy(procesando = true, mensaje = null, mensajeReintentable = false) }
        viewModelScope.launch {
            val resultado: Resultado<Unit>
            val aviso: String
            when (accion) {
                AccionCita.ELIMINAR -> {
                    resultado = repo.eliminarCita(id)
                    aviso = "Cita eliminada"
                }
                AccionCita.CANCELAR -> {
                    resultado = repo.cambiarEstadoCita(id, EstadoCita.CANCELADA)
                    aviso = "Cita cancelada"
                }
                AccionCita.COMPLETAR -> {
                    resultado = repo.cambiarEstadoCita(id, EstadoCita.COMPLETADA)
                    aviso = "Cita marcada como completada"
                }
            }
            when (resultado) {
                is Resultado.Exito -> interno.update {
                    // Al eliminar no hay aviso: la pantalla se cierra y vuelve a la lista.
                    it.copy(procesando = false, mensaje = aviso.takeIf { accion != AccionCita.ELIMINAR }, eliminada = accion == AccionCita.ELIMINAR)
                }
                is Resultado.Error -> {
                    if (resultado.reintentable) accionFallida = accion
                    interno.update { it.copy(procesando = false, mensaje = resultado.mensaje, mensajeReintentable = resultado.reintentable) }
                }
            }
        }
    }
}
