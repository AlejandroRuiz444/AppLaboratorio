package com.vitalab.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vitalab.app.data.local.CitaCompleta
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.repository.LabRepository
import com.vitalab.app.data.repository.Resultado
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CitasUiState(
    /** Ya filtradas. Primero las programadas (la más próxima arriba), después el historial. */
    val citas: List<CitaCompleta> = emptyList(),
    val estadoFiltro: EstadoCita? = null,
    val busqueda: String = "",
    val cargando: Boolean = true,
    /** true mientras se pide la lista al servidor (la pantalla muestra progreso; la lista de Room sigue visible). */
    val sincronizando: Boolean = false,
    /** Mensaje de la última sincronización fallida (sin conexión, error del servidor...), o null. Listo para mostrar. */
    val errorSincronizacion: String? = null,
    /** true si conviene ofrecer «Reintentar» junto al error. */
    val errorReintentable: Boolean = false
) {
    val hayFiltros: Boolean get() = estadoFiltro != null || busqueda.isNotBlank()
}

/**
 * "Mis citas": lista (siempre desde Room, funciona sin internet) con filtro por estado y búsqueda por paciente/documento/código.
 * Al abrirse pide las citas al servidor (`sincronizarCitas`); si falla, la lista de Room sigue ahí y se muestra el error.
 */
class CitasViewModel(private val repo: LabRepository) : ViewModel() {

    private data class Filtros(val estado: EstadoCita? = null, val busqueda: String = "")
    private data class Sincronizacion(val enCurso: Boolean = false, val error: String? = null, val reintentable: Boolean = false)

    private val filtros = MutableStateFlow(Filtros())
    private val sincronizacion = MutableStateFlow(Sincronizacion())

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<CitasUiState> = combine(
        filtros, filtros.flatMapLatest { repo.citas(it.estado, it.busqueda) }, sincronizacion
    ) { f, citas, sync ->
        CitasUiState(
            citas, f.estado, f.busqueda, cargando = false,
            sincronizando = sync.enCurso, errorSincronizacion = sync.error, errorReintentable = sync.reintentable
        )
    }.stateIn(viewModelScope, Suscripcion, CitasUiState())

    init {
        onRefrescar()
    }

    /** Pide la lista al servidor y reconcilia Room. Ignorada si ya hay una en curso. Sirve también para «Reintentar». */
    fun onRefrescar() {
        if (sincronizacion.value.enCurso) return
        sincronizacion.value = Sincronizacion(enCurso = true)
        viewModelScope.launch {
            sincronizacion.value = when (val r = repo.sincronizarCitas()) {
                is Resultado.Exito -> Sincronizacion()
                is Resultado.Error -> Sincronizacion(error = r.mensaje, reintentable = r.reintentable)
            }
        }
    }

    fun onReintentar() = onRefrescar()

    /** Oculta el banner de error (la lista de Room no cambia). */
    fun onDescartarError() = sincronizacion.update { it.copy(error = null) }

    fun onEstadoFiltroChange(estado: EstadoCita?) = filtros.update { it.copy(estado = estado) }
    fun onBusquedaChange(texto: String) = filtros.update { it.copy(busqueda = texto) }
    fun onLimpiarFiltros() = filtros.update { Filtros() }
}
