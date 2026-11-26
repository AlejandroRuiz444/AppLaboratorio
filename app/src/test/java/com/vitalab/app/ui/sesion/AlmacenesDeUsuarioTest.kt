package com.vitalab.app.ui.sesion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.vitalab.app.navigation.AlmacenesDeUsuario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Un almacén de ViewModels por usuario: es lo que impide que el usuario nuevo herede estado del anterior (ver `LabRoot`). */
class AlmacenesDeUsuarioTest {

    private class Marca : ViewModel() {
        var destruido = false
        override fun onCleared() { destruido = true }
    }

    private val fabricaDeMarcas = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = Marca() as T
    }

    private fun marcaEn(almacen: ViewModelStore) = ViewModelProvider(almacen, fabricaDeMarcas)[Marca::class.java]

    @Test
    fun cadaUsuarioTieneSuAlmacenYElMismoUsuarioReutilizaElSuyo() {
        val almacenes = AlmacenesDeUsuario()

        assertSame("tras una rotación debe ser el mismo", almacenes.de(1), almacenes.de(1))
        assertNotSame(almacenes.de(1), almacenes.de(2))
        assertEquals(setOf(1L, 2L), almacenes.usuarios)
    }

    @Test
    fun alCambiarDeUsuarioSeDestruyenLosViewModelsDelAnteriorYSoloEsos() {
        val almacenes = AlmacenesDeUsuario()
        val deAna = marcaEn(almacenes.de(1))
        val deCarlos = marcaEn(almacenes.de(2))

        almacenes.conservarSolo(2)

        assertTrue(deAna.destruido)
        assertFalse(deCarlos.destruido)
        assertEquals(setOf(2L), almacenes.usuarios)
        // Si Ana vuelve a entrar empieza de cero: no recupera el ViewModel destruido.
        assertFalse(marcaEn(almacenes.de(1)) === deAna)
    }

    @Test
    fun conservarAlMismoUsuarioNoDestruyeNada() {
        val almacenes = AlmacenesDeUsuario()
        val deAna = marcaEn(almacenes.de(1))

        almacenes.conservarSolo(1)

        assertFalse(deAna.destruido)
        assertEquals(setOf(1L), almacenes.usuarios)
    }

    @Test
    fun sinSesionSeDestruyeTodoYAlCerrarLaActivitySeLiberaLoQueQuedaba() {
        val almacenes = AlmacenesDeUsuario()
        val deAna = marcaEn(almacenes.de(1))
        almacenes.conservarSolo(null)
        assertTrue(deAna.destruido)
        assertEquals(emptySet<Long>(), almacenes.usuarios)

        // La Activity se destruye (no una rotación): el ViewModel que guarda los almacenes también limpia.
        val actividad = ViewModelStore()
        val guardado = ViewModelProvider(actividad, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = AlmacenesDeUsuario() as T
        })[AlmacenesDeUsuario::class.java]
        val deCarlos = marcaEn(guardado.de(2))
        actividad.clear()
        assertTrue(deCarlos.destruido)
    }
}
