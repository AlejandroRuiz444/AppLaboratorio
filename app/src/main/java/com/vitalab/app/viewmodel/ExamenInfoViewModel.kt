package com.vitalab.app.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vitalab.app.data.Examen
import com.vitalab.app.data.repository.InfoExterna
import com.vitalab.app.data.repository.LabRepository
import com.vitalab.app.navigation.Rutas
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Los cuatro estados de la pantalla de información son:
 * - Cargando: `examen != null && info == null` (también `cargando` mientras se lee el examen de Room);
 * - Datos: `info is InfoExterna.ConDatos`;
 * - Vacío: `info is InfoExterna.SinDatos` (sin LOINC o MedlinePlus sin fichas: no es un error);
 * - Error: `info is InfoExterna.Error` (usar `mensaje` y, si `reintentable`, mostrar «Reintentar»).
 */
data class ExamenInfoUiState(
    /** Leyendo el examen del catálogo (Room). */
    val cargando: Boolean = true,
    val noEncontrado: Boolean = false,
    val examen: Examen? = null,
    /** null = todavía consultando MedlinePlus. */
    val info: InfoExterna? = null
) {
    val consultando: Boolean get() = examen != null && info == null
}

/** «¿Qué mide este examen?»: consulta a MedlinePlus Connect (API externa, solo GET) con el LOINC del examen (id en la ruta). */
class ExamenInfoViewModel(
    private val repo: LabRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val id: Int? = savedStateHandle.get<Long>(Rutas.ARG_ID)?.toInt()

    private val _estado = MutableStateFlow(ExamenInfoUiState())
    val uiState: StateFlow<ExamenInfoUiState> = _estado.asStateFlow()

    init {
        viewModelScope.launch {
            val examen = id?.let { repo.obtenerExamen(it) }
            if (examen == null) {
                _estado.update { it.copy(cargando = false, noEncontrado = true) }
            } else {
                _estado.update { it.copy(cargando = false, examen = examen) }
                consultar(examen.id)
            }
        }
    }

    /** Vuelve a consultar tras un error. Ignorado si ya hay una consulta en curso o si no hubo error. */
    fun onReintentar() {
        val examen = _estado.value.examen ?: return
        if (_estado.value.info !is InfoExterna.Error) return
        _estado.update { it.copy(info = null) }
        viewModelScope.launch { consultar(examen.id) }
    }

    private suspend fun consultar(examenId: Int) {
        val info = repo.infoExternaExamen(examenId)
        _estado.update { it.copy(info = info) }
    }
}
