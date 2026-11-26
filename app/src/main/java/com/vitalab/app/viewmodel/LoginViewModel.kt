package com.vitalab.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vitalab.app.data.repository.LabRepository
import com.vitalab.app.data.repository.Resultado
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LoginUiState(
    val usuario: String = "",
    val clave: String = "",
    /** «Escribe tu usuario»; solo aparece después de intentar ingresar o de escribir y borrar. */
    val errorUsuario: String? = null,
    val errorClave: String? = null,
    /** Credenciales incorrectas u otro error del inicio de sesión. Se quita al volver a escribir. */
    val errorGeneral: String? = null,
    val ingresando: Boolean = false,
    val intentado: Boolean = false
)

/**
 * Inicio de sesión. Al tener éxito NO navega: la sesión queda guardada, `SesionManager.usuarioActivo` pasa a tener
 * un id y `LabRoot` cambia solo del login a la app. Este ViewModel vive en la Activity (el login no es una ruta),
 * por eso al ingresar se limpia: al cerrar sesión el siguiente usuario no debe ver la contraseña anterior.
 */
class LoginViewModel(private val repo: LabRepository) : ViewModel() {

    private val _estado = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _estado.asStateFlow()

    fun onUsuarioChange(v: String) = cambiar { it.copy(usuario = v, errorGeneral = null) }
    fun onClaveChange(v: String) = cambiar { it.copy(clave = v, errorGeneral = null) }

    fun onIngresar() {
        cambiar { it.copy(intentado = true, errorGeneral = null) }
        val s = _estado.value
        if (s.ingresando || s.errorUsuario != null || s.errorClave != null) return
        _estado.update { it.copy(ingresando = true) }
        viewModelScope.launch {
            when (val r = repo.iniciarSesion(s.usuario, s.clave)) {
                is Resultado.Exito -> _estado.value = LoginUiState()
                is Resultado.Error -> _estado.update { it.copy(ingresando = false, errorGeneral = r.mensaje) }
            }
        }
    }

    private fun cambiar(transformar: (LoginUiState) -> LoginUiState) =
        _estado.update { conErrores(transformar(it)) }

    private fun conErrores(s: LoginUiState) = s.copy(
        errorUsuario = errorVisible(s.usuario, s.intentado) { if (it.isBlank()) "Escribe tu usuario" else null },
        errorClave = errorVisible(s.clave, s.intentado) { if (it.isEmpty()) "Escribe tu contraseña" else null }
    )
}
