package com.vitalab.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.sesion.SesionManager
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Login con dos usuarios de prueba y separación de datos: lo de `ana` no aparece en `carlos` y viceversa. */
@RunWith(RobolectricTestRunner::class)
class SesionYAislamientoTest {
    private val contexto: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var f: FixtureRepo

    @Before
    fun abrir() {
        f = FixtureRepo(contexto)
    }

    @After
    fun cerrar() = f.cerrar()

    // --- Sesión ---

    @Test
    fun iniciarSesionGuardaLaSesionQueSobreviveAlReinicioYCerrarlaLaBorra() = runBlocking {
        f.sesion.cerrarSesion()
        assertNull(f.sesion.usuarioActivo.value)

        val r = f.sesion.iniciarSesion("  CARLOS ", "1234") // el usuario no distingue mayúsculas ni espacios
        assertEquals("Carlos Mejía", (r as Resultado.Exito).valor.nombre)
        assertEquals(2L, f.sesion.usuarioActivo.value)
        assertEquals("Carlos Mejía", f.repo.usuarioActual().first()!!.nombre)

        // "Reiniciar la app": otro SesionManager sobre las mismas SharedPreferences.
        val prefs = contexto.getSharedPreferences("sesion-fixture", Context.MODE_PRIVATE)
        assertEquals(2L, SesionManager(prefs, f.db.usuarioDao()).usuarioActivo.value)

        f.repo.cerrarSesion()
        assertNull(f.sesion.usuarioActivo.value)
        assertNull(SesionManager(prefs, f.db.usuarioDao()).usuarioActivo.value)
        assertNull(f.repo.usuarioActual().first())
    }

    @Test
    fun credencialesIncorrectasDanUnErrorClaroYNoInicianSesion() = runBlocking {
        f.sesion.cerrarSesion()
        val claveMala = f.sesion.iniciarSesion("ana", "0000")
        val usuarioMalo = f.sesion.iniciarSesion("nadie", "1234")
        val vacio = f.sesion.iniciarSesion("", "")

        assertEquals("Usuario o contraseña incorrectos.", (claveMala as Resultado.Error).mensaje)
        assertEquals(claveMala.mensaje, (usuarioMalo as Resultado.Error).mensaje) // no se revela cuál de los dos falló
        assertEquals("Escribe tu usuario y tu contraseña.", (vacio as Resultado.Error).mensaje)
        assertNull(f.sesion.usuarioActivo.value)
    }

    @Test
    fun sinSesionLasLecturasSalenVaciasYLasEscriturasFallanSinTocarLaRed() = runBlocking {
        val paciente = f.nuevoPaciente()
        f.repo.alternarEnOrden(1)
        f.sesion.cerrarSesion()

        assertTrue(f.repo.pacientes("").first().isEmpty())
        assertTrue(f.repo.citas(null).first().isEmpty())
        assertTrue(f.repo.orden().first().isEmpty())
        assertEquals(0, f.repo.estadisticas().first().totalCitas)
        assertNull(f.repo.obtenerPaciente(paciente))
        assertTrue(f.repo.guardarPaciente(com.vitalab.app.data.local.Paciente(nombre = "X Y Z", documento = "1", telefono = "3", correo = "c")) is Resultado.Error)
        assertTrue(f.repo.sincronizarCitas() is Resultado.Error)
        f.repo.alternarEnOrden(2) // no hace nada y no revienta
        assertEquals(0, f.servidor.peticiones.size)
        f.entrarComo("ana")
        assertEquals(listOf(1), f.repo.orden().first().map { it.id }) // lo de ana seguía ahí
    }

    // --- Aislamiento ---

    @Test
    fun loQueCreaUnUsuarioNoApareceEnElOtroNiSePuedeTocarConSuId() = runBlocking {
        // ana: paciente, orden con el switch de adulto mayor, una cita y una foto.
        val pacienteAna = f.nuevoPaciente("1020304050", "Ana Gómez")
        val citaAna = f.agendar(pacienteAna, listOf(1, 3))
        f.repo.alternarEnOrden(5)
        f.repo.setAdultoMayor(true)
        val captura = (f.repo.iniciarCapturaFoto(citaAna.cita.id) as Resultado.Exito).valor
        f.fotos.archivo(captura.ruta)!!.writeBytes(byteArrayOf(1, 2, 3))
        f.repo.confirmarCapturaFoto(citaAna.cita.id, captura.ruta)
        assertNotNull(f.repo.archivoFoto(f.repo.cita(citaAna.cita.id).first()!!.cita.fotoOrden))

        f.entrarComo("carlos")

        // Carlos no ve NADA de ana.
        assertTrue(f.repo.pacientes("").first().isEmpty())
        assertTrue(f.repo.citas(null).first().isEmpty())
        assertTrue(f.repo.citasProgramadasDesde(0).first().isEmpty())
        assertTrue(f.repo.orden().first().isEmpty())
        assertFalse(f.repo.adultoMayor().first())
        assertEquals(0, f.repo.estadisticas().first().totalCitas)
        // Aunque conozca los ids, no puede leer, editar, reprogramar, cambiar el estado, borrar ni fotografiar lo de ana.
        assertNull(f.repo.obtenerPaciente(pacienteAna))
        assertNull(f.repo.cita(citaAna.cita.id).first())
        val peticionesAntes = f.servidor.peticiones.size
        assertTrue(f.repo.guardarPaciente(f.db.pacienteDao().obtener(pacienteAna, 1)!!.copy(nombre = "Hackeado")) is Resultado.Error)
        assertTrue(f.repo.reprogramarCita(citaAna.cita.id, f.lunes + 1, "8:00 a.m.", false, "") is Resultado.Error)
        assertTrue(f.repo.cambiarEstadoCita(citaAna.cita.id, EstadoCita.CANCELADA) is Resultado.Error)
        assertTrue(f.repo.iniciarCapturaFoto(citaAna.cita.id) is Resultado.Error)
        f.repo.eliminarCita(citaAna.cita.id)
        f.repo.eliminarPaciente(pacienteAna)
        assertEquals("nada de eso debió salir a la red", peticionesAntes, f.servidor.peticiones.size)

        // Carlos trabaja con su propia información, incluso con el MISMO documento que ana.
        val pacienteCarlos = f.nuevoPaciente("1020304050", "Carlos Paciente")
        f.agendar(pacienteCarlos, listOf(2))
        assertEquals(listOf("Carlos Paciente"), f.repo.pacientes("").first().map { it.paciente.nombre })
        assertEquals(1, f.repo.citas(null).first().size)
        assertEquals(1, f.repo.estadisticas().first().totalCitas)

        // Al volver, ana conserva todo intacto y no ve lo de carlos.
        f.entrarComo("ana")
        val anaPacientes = f.repo.pacientes("").first()
        assertEquals(listOf("Ana Gómez"), anaPacientes.map { it.paciente.nombre })
        assertEquals(listOf(citaAna.cita.id), f.repo.citas(null).first().map { it.cita.id })
        assertEquals(listOf(5), f.repo.orden().first().map { it.id })
        assertTrue(f.repo.adultoMayor().first())
        assertNotNull(f.repo.archivoFoto(f.repo.cita(citaAna.cita.id).first()!!.cita.fotoOrden))
        assertEquals("Ana Gómez", f.repo.obtenerPaciente(pacienteAna)!!.nombre)
    }

    @Test
    fun alCambiarDeUsuarioLasListasQueYaEstabanObservadasSeReemitenSolas() = runBlocking {
        f.nuevoPaciente("1020304050", "Ana Gómez")
        assertEquals(1, f.repo.pacientes("").first().size)

        // Alguien ya está observando la lista de pacientes (como lo hace la pantalla) cuando cambia el usuario.
        val vacia = async { f.repo.pacientes("").first { it.isEmpty() } }
        f.entrarComo("carlos")

        withTimeout(5_000) { vacia.await() } // si el filtro por usuario no reaccionara al cambio, esto no terminaría
        Unit
    }

    @Test
    fun desactivarUnExamenLoSacaDeLaOrdenDeTodosLosUsuarios() = runBlocking {
        f.repo.alternarEnOrden(2)
        f.entrarComo("carlos")
        f.repo.alternarEnOrden(2)
        f.repo.alternarEnOrden(3)

        f.repo.cambiarActivoExamen(2, activo = false)

        assertEquals(listOf(3), f.repo.orden().first().map { it.id })
        f.entrarComo("ana")
        assertTrue(f.repo.orden().first().isEmpty())
    }
}
