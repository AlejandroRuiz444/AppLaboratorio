package com.vitalab.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vitalab.app.VitaLabApp
import com.vitalab.app.ui.labViewModel
import com.vitalab.app.ui.screens.login.LoginScreen

/**
 * Puerta de entrada de la app: sin sesión muestra el login; con sesión, la app completa.
 * El login NO es una ruta del NavHost: así no queda en la pila ni se puede volver a él con Atrás.
 *
 * Al cambiar de usuario no debe quedar nada del anterior:
 * - `key(usuarioId)` descarta la composición completa de `LabApp` (NavHost, pila de pantallas, estados recordados).
 * - Todos los ViewModels de la app (los de cada pantalla, los de la barra inferior y la propia pila de navegación) se piden a un
 *   almacén propio de ese usuario ([AlmacenesDeUsuario]) y no al de la Activity. Al dejar de ser el usuario activo, su almacén se
 *   destruye: ni conserva el último valor que vio (p. ej. la insignia «Mi orden» de otra cuenta durante un instante) ni sigue vivo en memoria.
 *   Con la rotación el almacén del usuario activo sobrevive, igual que antes.
 */
@Composable
fun LabRoot() {
    val app = LocalContext.current.applicationContext as VitaLabApp
    val usuarioId by app.container.sesion.usuarioActivo.collectAsStateWithLifecycle()
    val almacenes: AlmacenesDeUsuario = viewModel()
    val id = usuarioId
    // Con otro usuario (o sin sesión) se destruye el almacén de los demás. Mismo usuario tras una rotación: no pasa nada.
    LaunchedEffect(id) { almacenes.conservarSolo(id) }
    if (id == null) {
        LoginScreen(viewModel = labViewModel())
    } else {
        key(id) {
            val dueno = remember(almacenes, id) { DuenoDeViewModels(almacenes.de(id)) }
            CompositionLocalProvider(LocalViewModelStoreOwner provides dueno) { LabApp() }
        }
    }
}

private class DuenoDeViewModels(override val viewModelStore: ViewModelStore) : ViewModelStoreOwner

/**
 * Un `ViewModelStore` por usuario con sesión, guardado en la Activity para sobrevivir a la rotación.
 * Se destruyen (se llama `onCleared` de sus ViewModels) cuando el usuario deja de ser el activo.
 */
internal class AlmacenesDeUsuario : ViewModel() {
    private val almacenes = HashMap<Long, ViewModelStore>()

    /** Usuarios que hoy tienen almacén. */
    val usuarios: Set<Long> get() = almacenes.keys.toSet()

    fun de(usuarioId: Long): ViewModelStore = almacenes.getOrPut(usuarioId) { ViewModelStore() }

    /** Destruye el almacén de todos menos de `usuarioId` (`null` = sin sesión: de todos). */
    fun conservarSolo(usuarioId: Long?) {
        val sobran = almacenes.keys.filter { it != usuarioId }
        sobran.forEach { almacenes.remove(it)?.clear() }
    }

    override fun onCleared() = conservarSolo(null)
}
