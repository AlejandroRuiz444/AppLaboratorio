package com.vitalab.app.sesion

import android.content.SharedPreferences
import com.vitalab.app.data.local.Usuario
import com.vitalab.app.data.local.UsuarioDao
import com.vitalab.app.data.local.hashClave
import com.vitalab.app.data.repository.Resultado
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Sesión del usuario: guarda solo el id en SharedPreferences, así sobrevive a cerrar la app y se borra al cerrar sesión.
 * No hay tokens ni autenticación real (lo dice el enunciado): se comparan usuario y hash de la clave con la tabla `usuarios`.
 */
class SesionManager(
    private val prefs: SharedPreferences,
    private val usuarios: UsuarioDao
) {
    private val _usuarioActivo = MutableStateFlow(prefs.getLong(CLAVE_USUARIO, SIN_SESION).takeIf { it != SIN_SESION })

    /** Id del usuario con sesión iniciada, o null. Es lo que usa el repositorio para filtrar todos los datos. */
    val usuarioActivo: StateFlow<Long?> = _usuarioActivo.asStateFlow()

    /**
     * Error con mensaje listo para mostrar si falta algo o no coincide. El mensaje es el mismo para usuario inexistente
     * y para clave equivocada (no se revela cuál de los dos falló).
     */
    suspend fun iniciarSesion(usuario: String, clave: String): Resultado<Usuario> {
        val nombre = usuario.trim().lowercase()
        if (nombre.isEmpty() || clave.isEmpty()) return Resultado.Error("Escribe tu usuario y tu contraseña.")
        val encontrado = usuarios.porUsuario(nombre)
        if (encontrado == null || encontrado.claveHash != hashClave(clave)) {
            return Resultado.Error("Usuario o contraseña incorrectos.")
        }
        // commit() y no apply(): la sesión debe quedar escrita ya, por si el proceso muere justo después.
        prefs.edit().putLong(CLAVE_USUARIO, encontrado.id).commit()
        _usuarioActivo.value = encontrado.id
        return Resultado.Exito(encontrado)
    }

    fun cerrarSesion() {
        prefs.edit().remove(CLAVE_USUARIO).commit()
        _usuarioActivo.value = null
    }

    private companion object {
        const val CLAVE_USUARIO = "usuarioId"
        const val SIN_SESION = -1L
    }
}
