package com.vitalab.app.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vitalab.app.data.repository.LabRepository
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.navigation.Rutas
import com.vitalab.app.sensor.LecturaLuz
import com.vitalab.app.sensor.LuzAmbiente
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class FotoOrdenUiState(
    val cargando: Boolean = true,
    val noEncontrada: Boolean = false,
    val codigoCita: String = "",
    /** La foto guardada de la orden médica de esta cita (leída del disco), o null si aún no tiene. */
    val foto: File? = null,
    /** Luz ambiente: `NoDisponible` (sin sensor), `Esperando` (sin medida aún) o `Lux(valor)`. Solo se mide mientras la pantalla está visible. */
    val luz: LecturaLuz = LecturaLuz.Esperando,
    /** El usuario negó el permiso de cámara: mostrar la explicación y el botón «Abrir ajustes». */
    val permisoDenegado: Boolean = false,
    /**
     * URI (texto `content://…`) donde la cámara debe escribir. UN SOLO USO: la pantalla hace
     * `tomarFoto.launch(Uri.parse(it))` y enseguida llama `onCamaraLanzada()`. Es texto (no `Uri`) para poder probarse sin Android.
     */
    val uriParaCamara: String? = null,
    /** Asociando la foto tomada a la cita. */
    val guardando: Boolean = false,
    /** Aviso de una sola vez (Snackbar): «Foto guardada» o un error. Llamar `onMensajeMostrado()` al mostrarlo. */
    val mensaje: String? = null,
    /** true si `mensaje` es un error que se arregla volviendo a tomar la foto. */
    val mensajeReintentable: Boolean = false
) {
    val sensorDisponible: Boolean get() = luz != LecturaLuz.NoDisponible
    /** true si la luz medida está por debajo de lo recomendado: mostrar «poca luz, acércate a una ventana». */
    val pocaLuz: Boolean get() = (luz as? LecturaLuz.Lux)?.pocaLuz == true
}

/**
 * Fotografiar (o ver) la orden médica de una cita (id en la ruta) con aviso de luz ambiente.
 *
 * Flujo de la pantalla:
 * 1. «Tomar foto»: si ya hay permiso CAMERA -> `onTomarFoto()`; si no, se pide y el resultado va a `onResultadoPermiso(concedido)`.
 * 2. El ViewModel prepara el archivo y publica `uriParaCamara`; la pantalla lanza la cámara y llama `onCamaraLanzada()`.
 * 3. Al volver de la cámara: `onResultadoCamara(exito)`.
 * La ruta de la captura pendiente se guarda en el `SavedStateHandle`: sobrevive a la rotación y a que el sistema mate el
 * proceso mientras la app de cámara está abierta.
 */
class FotoOrdenViewModel(
    private val repo: LabRepository,
    luzAmbiente: LuzAmbiente,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val citaId: Long = savedStateHandle.get<Long>(Rutas.ARG_ID) ?: -1L
    private val handle = savedStateHandle

    private data class Interno(
        val permisoDenegado: Boolean = false,
        val uriParaCamara: String? = null,
        val guardando: Boolean = false,
        val mensaje: String? = null,
        val mensajeReintentable: Boolean = false
    )

    private val interno = MutableStateFlow(Interno())
    private var preparando = false

    // La cámara ya se lanzó y aún no devolvió resultado. Solo en memoria a propósito: si el proceso muere con la cámara abierta
    // la bandera vuelve a false y el usuario puede tomar la foto de nuevo (la captura pendiente vieja se limpia en onTomarFoto).
    private var camaraAbierta = false

    // `WhileSubscribed(0)`: en cuanto la pantalla deja de colectar (sale de pantalla o va al fondo) se anula el listener del
    // sensor. Con 5 s de gracia (como el resto de pantallas) el sensor seguiría encendido ese tiempo sin que nadie lo vea.
    val uiState: StateFlow<FotoOrdenUiState> = combine(repo.cita(citaId), luzAmbiente.lectura, interno) { cita, luz, i ->
        FotoOrdenUiState(
            cargando = false,
            noEncontrada = cita == null,
            codigoCita = cita?.cita?.codigo.orEmpty(),
            foto = repo.archivoFoto(cita?.cita?.fotoOrden),
            luz = luz,
            permisoDenegado = i.permisoDenegado,
            uriParaCamara = i.uriParaCamara,
            guardando = i.guardando,
            mensaje = i.mensaje,
            mensajeReintentable = i.mensajeReintentable
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(0), FotoOrdenUiState())

    /** Resultado del diálogo del sistema que pide el permiso CAMERA. Concedido -> prepara la captura; negado -> explicación. */
    fun onResultadoPermiso(concedido: Boolean) {
        interno.update { it.copy(permisoDenegado = !concedido) }
        if (concedido) onTomarFoto()
    }

    /** La pantalla revisó el permiso al volver a primer plano (p. ej. desde Ajustes): solo actualiza la explicación, no abre la cámara. */
    fun onPermisoRevisado(concedido: Boolean) = interno.update { it.copy(permisoDenegado = it.permisoDenegado && !concedido) }

    /** Prepara el archivo de la foto nueva y publica `uriParaCamara`. Llamar solo con el permiso CAMERA concedido. */
    fun onTomarFoto() {
        val actual = interno.value
        // Un segundo toque, aunque llegue cuando la cámara ya se lanzó, no debe abrir otra ni descartar la captura en curso.
        if (preparando || camaraAbierta || actual.guardando || actual.uriParaCamara != null) return
        preparando = true // un doble toque no debe preparar dos archivos
        viewModelScope.launch {
            try {
                // Si había una captura sin resolver (la app murió con la cámara abierta), se limpia antes de empezar otra.
                handle.get<String>(CAPTURA_PENDIENTE)?.let { repo.descartarCapturaFoto(it) }
                when (val r = repo.iniciarCapturaFoto(citaId)) {
                    is Resultado.Exito -> {
                        handle[CAPTURA_PENDIENTE] = r.valor.ruta
                        interno.update { it.copy(uriParaCamara = r.valor.uri, permisoDenegado = false) }
                    }
                    is Resultado.Error -> interno.update { it.copy(mensaje = r.mensaje, mensajeReintentable = r.reintentable) }
                }
            } finally {
                preparando = false
            }
        }
    }

    /** La pantalla ya lanzó la cámara con `uriParaCamara`: se apaga la bandera para que no se vuelva a lanzar al rotar. */
    fun onCamaraLanzada() {
        camaraAbierta = true
        interno.update { it.copy(uriParaCamara = null) }
    }

    /** Resultado de `TakePicture`: `exito` es true si la cámara guardó la foto. */
    fun onResultadoCamara(exito: Boolean) {
        camaraAbierta = false
        val ruta = handle.get<String>(CAPTURA_PENDIENTE) ?: return
        handle.remove<String>(CAPTURA_PENDIENTE)
        interno.update { it.copy(uriParaCamara = null) }
        viewModelScope.launch {
            if (!exito) {
                repo.descartarCapturaFoto(ruta) // cancelada: la foto anterior (si había) queda intacta
                return@launch
            }
            interno.update { it.copy(guardando = true) }
            val r = repo.confirmarCapturaFoto(citaId, ruta)
            interno.update {
                when (r) {
                    is Resultado.Exito -> it.copy(guardando = false, mensaje = "Foto de la orden guardada", mensajeReintentable = false)
                    is Resultado.Error -> it.copy(guardando = false, mensaje = r.mensaje, mensajeReintentable = r.reintentable)
                }
            }
        }
    }

    fun onMensajeMostrado() = interno.update { it.copy(mensaje = null, mensajeReintentable = false) }

    private companion object {
        const val CAPTURA_PENDIENTE = "capturaPendiente"
    }
}
