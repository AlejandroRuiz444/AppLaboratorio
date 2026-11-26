package com.vitalab.app.ui.citas

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.FakeLabRepository
import com.vitalab.app.data.formatoFecha
import com.vitalab.app.data.local.CitaCompleta
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.local.Paciente
import com.vitalab.app.data.remote.MENSAJE_SIN_CONEXION
import com.vitalab.app.data.repository.LabRepository
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.data.repository.SolicitudCita
import com.vitalab.app.ui.components.citaDeEjemplo
import com.vitalab.app.ui.components.textoBannerSincronizacion
import com.vitalab.app.ui.screens.citas.AgendarCitaScreen
import com.vitalab.app.ui.screens.citas.CitaDetalleScreen
import com.vitalab.app.ui.screens.citas.CitasContenido
import com.vitalab.app.ui.screens.citas.CitasScreen
import com.vitalab.app.ui.screens.citas.ReprogramarCitaScreen
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.AgendarViewModel
import com.vitalab.app.viewmodel.CitaDetalleViewModel
import com.vitalab.app.viewmodel.CitasUiState
import com.vitalab.app.viewmodel.CitasViewModel
import com.vitalab.app.viewmodel.ReprogramarCitaViewModel
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate

/** Pantallas de citas en la JVM (Robolectric + Compose) con ViewModels reales y el repositorio en memoria. */
@RunWith(RobolectricTestRunner::class)
class PantallasCitasTest {
    // Misma razón que en NavegacionArgumentosTest: la Activity de prueba se registra aquí, no con ui-test-manifest.
    @get:Rule(order = 0) val registrarActivity = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1) val compose = createComposeRule()

    private val repo = FakeLabRepository()
    private val hoy = LocalDate.of(2026, 11, 12) // jueves
    private val lunes16 = formatoFecha(LocalDate.of(2026, 11, 16))

    private fun sembrar(vararg citas: com.vitalab.app.data.local.CitaCompleta) {
        repo.listaCitas.value = citas.toList()
    }

    @Test
    fun consultaFiltraPorEstadoYBuscaYAbreElDetalle() {
        sembrar(
            citaDeEjemplo(1, codigo = "VL-1111", paciente = "Marta Ruiz"),
            citaDeEjemplo(2, EstadoCita.CANCELADA, codigo = "VL-2222", paciente = "Luis Pérez")
        )
        var abierta = -1L
        compose.setContent { VitaLabTheme { CitasScreen(CitasViewModel(repo), { abierta = it }, {}, {}) } }

        compose.onNodeWithText("Marta Ruiz").assertExists()
        compose.onNodeWithText("Luis Pérez").assertExists()

        compose.onNodeWithText("Canceladas").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Marta Ruiz").assertDoesNotExist()
        compose.onNodeWithText("Luis Pérez").assertExists()
        // El estado se dice con texto, no solo con color.
        compose.onNodeWithText("Cancelada").assertExists()

        compose.onNodeWithText("Todas").performClick()
        compose.onNodeWithText("Buscar por paciente o código").performTextInput("1111")
        compose.waitForIdle()
        compose.onNodeWithText("Luis Pérez").assertDoesNotExist()
        compose.onNodeWithText("Marta Ruiz").performClick()
        assertEquals(1L, abierta)

        compose.onNodeWithContentDescription("Borrar búsqueda").performClick()
        compose.onNodeWithText("Buscar por paciente o código").performTextInput("zzz")
        compose.waitForIdle()
        compose.onNodeWithText("No encontramos citas con esos filtros.").assertExists()
        compose.onNodeWithText("Limpiar filtros").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Marta Ruiz").assertExists()
        compose.onNodeWithText("Luis Pérez").assertExists()
    }

    @Test
    fun consultaSinCitasOfreceAgendar() {
        var agendar = false
        compose.setContent { VitaLabTheme { CitasScreen(CitasViewModel(repo), {}, { agendar = true }, {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Agendar cita").performClick()
        assertTrue(agendar)
    }

    @Test
    fun detalleCancelaConConfirmacionYLuegoElimina() {
        sembrar(citaDeEjemplo(1, codigo = "VL-1111", paciente = "Marta Ruiz"))
        var volvio = false
        compose.setContent {
            VitaLabTheme { CitaDetalleScreen(CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 1L))), { volvio = true }, {}, {}) }
        }
        compose.onNodeWithText("Programada").assertExists()
        compose.onNodeWithText("Reprogramar").performScrollTo().assertExists()

        compose.onNodeWithText("Cancelar cita").performScrollTo().performClick()
        compose.onNodeWithText("¿Cancelar la cita?").assertExists()
        // Descartar el diálogo no cambia nada.
        compose.onNodeWithText("No, volver").performClick()
        assertEquals(EstadoCita.PROGRAMADA, repo.listaCitas.value.single().cita.estado)

        compose.onNodeWithText("Cancelar cita").performScrollTo().performClick()
        compose.onNodeWithText("Sí, cancelar").performClick()
        compose.waitForIdle()
        assertEquals(EstadoCita.CANCELADA, repo.listaCitas.value.single().cita.estado)
        compose.onNodeWithText("Cita cancelada").assertExists()
        // El aviso se retira solo (y el ViewModel lo olvida): ya no tapa el botón de abajo.
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        compose.onNodeWithText("Cita cancelada").assertDoesNotExist()
        // Ya no es PROGRAMADA: no hay acciones de cambio, solo eliminar.
        compose.onNodeWithText("Reprogramar").assertDoesNotExist()

        compose.onNodeWithText("Eliminar del historial").performScrollTo().performClick()
        compose.onNodeWithText("Sí, eliminar").performClick()
        compose.waitForIdle()
        assertTrue(repo.listaCitas.value.isEmpty())
        assertTrue(volvio)
    }

    @Test
    fun reprogramarRespetaElAyunoYGuardaLaNuevaHora() {
        sembrar(citaDeEjemplo(1, codigo = "VL-1111")) // incluye perfil lipídico: ayuno de 12 h
        var volvio = false
        compose.setContent {
            VitaLabTheme {
                ReprogramarCitaScreen(
                    ReprogramarCitaViewModel(repo, SavedStateHandle(mapOf("id" to 1L)), hoy = { hoy }),
                    onVolver = { volvio = true }
                )
            }
        }
        compose.onNodeWithText("7:00 a.m.").performScrollTo().assertIsSelected() // precargada
        compose.onNodeWithText("10:00 a.m.").assertDoesNotExist() // con ayuno solo hasta las 9:00
        compose.onNodeWithContentDescription(lunes16).performScrollTo().performClick()
        compose.onNodeWithText("8:00 a.m.").performScrollTo().performClick()
        compose.onNodeWithText("Guardar cambios").performScrollTo().performClick()
        compose.waitForIdle()

        val guardada = repo.listaCitas.value.single().cita
        assertEquals("8:00 a.m.", guardada.hora)
        assertEquals(LocalDate.of(2026, 11, 16), guardada.fechaLocal)
        assertTrue(volvio)
    }

    @Test
    fun agendarValidaYConfirmaConUnPacienteRegistrado() {
        repo.ordenIds.value = listOf(1, 2)
        repo.listaPacientes.value = listOf(Paciente(1, "Ana Gómez", "1020304050", "3001234567", "ana@correo.com"))
        var verCita = -1L
        compose.setContent {
            VitaLabTheme { AgendarCitaScreen(AgendarViewModel(repo, hoy = { hoy }), {}, {}, { verCita = it }) }
        }
        // Sin elegir nada, el intento muestra los errores del ViewModel.
        compose.onNodeWithText("Confirmar cita").performScrollTo().performClick()
        compose.onNodeWithText("Selecciona un paciente").assertExists()
        compose.onNodeWithText("Revisa los campos marcados en rojo.").assertExists()

        compose.onNodeWithText("Ana Gómez").performScrollTo().performClick()
        compose.onNodeWithContentDescription(lunes16).performScrollTo().performClick()
        compose.onNodeWithText("7:00 a.m.").performScrollTo().performClick()
        compose.onNodeWithText("Confirmar cita").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("¡Cita confirmada!").assertExists()
        assertFalse(repo.listaCitas.value.isEmpty())
        compose.onNodeWithText("Ver cita").performScrollTo().performClick()
        assertEquals(repo.listaCitas.value.single().cita.id, verCita)
    }

    @Test
    fun agendarSinPacientesCreaUnoNuevoYSinOrdenVaAlCatalogo() {
        // Sin exámenes en la orden: estado vacío con salida al catálogo.
        var catalogo = false
        compose.setContent {
            VitaLabTheme { AgendarCitaScreen(AgendarViewModel(repo, hoy = { hoy }), {}, {}, {}, onVerExamenes = { catalogo = true }) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Ver exámenes").performClick()
        assertTrue(catalogo)
    }

    @Test
    fun agendarSinPacientesMuestraElFormularioDePacienteNuevo() {
        repo.ordenIds.value = listOf(1)
        compose.setContent { VitaLabTheme { AgendarCitaScreen(AgendarViewModel(repo, hoy = { hoy }), {}, {}, {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Nombre completo").assertExists()
        compose.onNodeWithText("Nombre completo").performTextInput("Ana Gómez")
        compose.onNodeWithText("Número de documento").performTextInput("123")
        compose.waitForIdle()
        compose.onNodeWithText("Solo números, entre 6 y 10 dígitos").assertExists()
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Tercer corte: citas remotas (sincronizar, enviando, errores de red, reintentar)
    // ---------------------------------------------------------------------------------------------------------------

    private fun errorDeRed() = Resultado.Error(MENSAJE_SIN_CONEXION, reintentable = true)
    private fun laCita(id: Long = 1) = citaDeEjemplo(id, codigo = "VL-1111", paciente = "Marta Ruiz")

    private fun llenarAgendar() {
        compose.onNodeWithText("Ana Gómez").performScrollTo().performClick()
        compose.onNodeWithContentDescription(lunes16).performScrollTo().performClick()
        compose.onNodeWithText("7:00 a.m.").performScrollTo().performClick()
    }

    private fun prepararAgendar() {
        repo.ordenIds.value = listOf(1, 2)
        repo.listaPacientes.value = listOf(Paciente(1, "Ana Gómez", "1020304050", "3001234567", "ana@correo.com"))
    }

    @Test
    fun citasSinConexionMuestraLosDatosGuardadosYReintenta() {
        sembrar(laCita())
        repo.resultadoSync = errorDeRed()
        compose.setContent { VitaLabTheme { CitasScreen(CitasViewModel(repo), {}, {}, {}) } }
        compose.waitForIdle()

        // La lista de Room sigue ahí y el aviso lo dice con texto (no solo con color).
        compose.onNodeWithText("Sin conexión: mostrando datos guardados").assertExists()
        compose.onNodeWithText("Revisa tu internet y vuelve a intentar.").assertExists()
        compose.onNodeWithText("Marta Ruiz").assertExists()

        repo.resultadoSync = Resultado.Exito(Unit)
        compose.onNodeWithText("Reintentar").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Sin conexión: mostrando datos guardados").assertDoesNotExist()
        compose.onNodeWithText("Marta Ruiz").assertExists()
        assertEquals(2, repo.sincronizaciones)
    }

    @Test
    fun citasSinConexionYSinDatosNoDiceQueNoHayCitas() {
        repo.resultadoSync = errorDeRed()
        compose.setContent { VitaLabTheme { CitasScreen(CitasViewModel(repo), {}, {}, {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Sin conexión").assertExists()
        compose.onNodeWithText("Aún no hay citas guardadas en este teléfono.").assertExists()
        compose.onNodeWithText("Aún no tienes citas. Agrega exámenes a tu orden y agenda tu toma de muestra.").assertDoesNotExist()
        compose.onNodeWithText("Reintentar").assertExists()
    }

    @Test
    fun citasErrorSinReintentoSeDescartaYNoOfreceReintentar() {
        sembrar(laCita())
        repo.resultadoSync = Resultado.Error("API no configurada", reintentable = false)
        compose.setContent { VitaLabTheme { CitasScreen(CitasViewModel(repo), {}, {}, {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("No se pudieron actualizar las citas").assertExists()
        compose.onNodeWithText("API no configurada. Mostrando datos guardados.").assertExists()
        compose.onNodeWithText("Reintentar").assertDoesNotExist()

        compose.onNodeWithContentDescription("Descartar aviso").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("No se pudieron actualizar las citas").assertDoesNotExist()
        compose.onNodeWithText("Marta Ruiz").assertExists()
    }

    @Test
    fun citasMientrasSincronizaMuestraLaListaYDeshabilitaActualizar() {
        sembrar(laCita())
        val lento = RepoConPuertas(repo).apply { puertaSync = CompletableDeferred() }
        compose.setContent { VitaLabTheme { CitasScreen(CitasViewModel(lento), {}, {}, {}) } }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Actualizando citas").assertIsNotEnabled()
        compose.onNodeWithText("Marta Ruiz").assertExists() // Room responde sin esperar al servidor

        lento.puertaSync!!.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Actualizar citas").assertIsEnabled()
    }

    @Test
    fun citasActualizarManualPideOtraSincronizacion() {
        compose.setContent { VitaLabTheme { CitasScreen(CitasViewModel(repo), {}, {}, {}) } }
        compose.waitForIdle()
        assertEquals(1, repo.sincronizaciones) // al abrirse
        compose.onNodeWithContentDescription("Actualizar citas").performClick()
        compose.waitForIdle()
        assertEquals(2, repo.sincronizaciones)
    }

    @Test
    fun citasArrastrarLaListaTambienActualiza() {
        sembrar(laCita())
        compose.setContent { VitaLabTheme { CitasScreen(CitasViewModel(repo), {}, {}, {}) } }
        compose.waitForIdle()
        assertEquals(1, repo.sincronizaciones)
        // El gesto empieza sobre la tarjeta (dentro de la lista) y baja lo bastante para pasar el umbral del arrastre.
        compose.onNodeWithText("Marta Ruiz").performTouchInput { swipeDown(startY = 0f, endY = 400f) }
        compose.waitForIdle()
        assertEquals(2, repo.sincronizaciones)
    }

    @Test
    fun citasSinNadaGuardadoYSincronizandoNoDiceQueNoHayCitas() {
        compose.setContent {
            VitaLabTheme { CitasContenido(CitasUiState(cargando = false, sincronizando = true), "", {}, {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("Buscando tus citas en el servidor…").assertExists()
        compose.onNodeWithText("Aún no tienes citas. Agrega exámenes a tu orden y agenda tu toma de muestra.").assertDoesNotExist()
    }

    @Test
    fun citasConservaLaBusquedaAlRotar() {
        sembrar(laCita())
        val rotacion = StateRestorationTester(compose)
        val vm = CitasViewModel(repo) // el ViewModel sobrevive a la rotación; lo que se prueba es el estado de la pantalla
        rotacion.setContent { VitaLabTheme { CitasScreen(vm, {}, {}, {}) } }
        compose.onNodeWithText("Buscar por paciente o código").performTextInput("1111")
        compose.waitForIdle()
        rotacion.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithText("1111").assertExists()
        compose.onNodeWithText("Marta Ruiz").assertExists()
    }

    @Test
    fun elBannerDeSincronizacionDiceDeVerdadQueSeMuestranDatosGuardados() {
        val sinRed = textoBannerSincronizacion(MENSAJE_SIN_CONEXION, hayDatos = true)
        assertEquals("Sin conexión: mostrando datos guardados", sinRed.titulo)
        assertEquals("Sin conexión", textoBannerSincronizacion(MENSAJE_SIN_CONEXION, hayDatos = false).titulo)
        val servidor = textoBannerSincronizacion("El servidor respondió 500.", hayDatos = true)
        assertEquals("El servidor respondió 500. Mostrando datos guardados.", servidor.detalle)
        assertEquals("API no configurada.", textoBannerSincronizacion("API no configurada", hayDatos = false).detalle)
    }

    @Test
    fun agendarMientrasEnviaDeshabilitaElBotonYNoCreaDosCitas() {
        prepararAgendar()
        val lento = RepoConPuertas(repo).apply { puertaCrear = CompletableDeferred() }
        compose.setContent { VitaLabTheme { AgendarCitaScreen(AgendarViewModel(lento, hoy = { hoy }), {}, {}, {}) } }
        llenarAgendar()
        compose.onNodeWithText("Confirmar cita").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Enviando…").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Confirmar cita").assertDoesNotExist()
        compose.onNodeWithText("Enviando…").performClick() // doble toque: no hace nada
        assertTrue(repo.listaCitas.value.isEmpty()) // el servidor aún no respondió

        lento.puertaCrear!!.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText("¡Cita confirmada!").assertExists()
        assertEquals(1, repo.listaCitas.value.size)
    }

    @Test
    fun agendarConErrorDeRedMuestraReintentarSinPerderLoLlenadoYReenvia() {
        prepararAgendar()
        repo.resultadoForzado = errorDeRed()
        compose.setContent { VitaLabTheme { AgendarCitaScreen(AgendarViewModel(repo, hoy = { hoy }), {}, {}, {}) } }
        llenarAgendar()
        compose.onNodeWithText("Confirmar cita").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("No se pudo agendar la cita").performScrollTo().assertExists()
        compose.onNodeWithText(MENSAJE_SIN_CONEXION).assertExists()
        // Nada se perdió: paciente, hora y botón siguen como estaban.
        compose.onNodeWithText("Ana Gómez").performScrollTo().assertIsSelected()
        compose.onNodeWithText("7:00 a.m.").performScrollTo().assertIsSelected()
        compose.onNodeWithText("Confirmar cita").assertIsEnabled()
        assertTrue(repo.listaCitas.value.isEmpty())

        repo.resultadoForzado = null
        compose.onNodeWithText("Reintentar").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("¡Cita confirmada!").assertExists()
        assertEquals(1, repo.listaCitas.value.size)
    }

    @Test
    fun agendarConErrorDeReglaNoOfreceReintentar() {
        prepararAgendar()
        repo.resultadoForzado = Resultado.Error("Ya existe un paciente con el documento 1020304050.")
        compose.setContent { VitaLabTheme { AgendarCitaScreen(AgendarViewModel(repo, hoy = { hoy }), {}, {}, {}) } }
        llenarAgendar()
        compose.onNodeWithText("Confirmar cita").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Ya existe un paciente con el documento 1020304050.").performScrollTo().assertExists()
        compose.onNodeWithText("Reintentar").assertDoesNotExist()
    }

    @Test
    fun reprogramarConErrorDeRedConservaLoElegidoYReintenta() {
        sembrar(laCita())
        repo.errorEscritura = errorDeRed()
        var volvio = false
        compose.setContent {
            VitaLabTheme {
                ReprogramarCitaScreen(
                    ReprogramarCitaViewModel(repo, SavedStateHandle(mapOf("id" to 1L)), hoy = { hoy }),
                    onVolver = { volvio = true }
                )
            }
        }
        compose.onNodeWithContentDescription(lunes16).performScrollTo().performClick()
        compose.onNodeWithText("8:00 a.m.").performScrollTo().performClick()
        compose.onNodeWithText("Guardar cambios").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("No se pudo guardar el cambio").performScrollTo().assertExists()
        compose.onNodeWithText(MENSAJE_SIN_CONEXION).assertExists()
        compose.onNodeWithText("8:00 a.m.").performScrollTo().assertIsSelected()
        assertFalse(volvio)
        assertEquals("7:00 a.m.", repo.listaCitas.value.single().cita.hora) // nada a medias

        repo.errorEscritura = null
        compose.onNodeWithText("Reintentar").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("8:00 a.m.", repo.listaCitas.value.single().cita.hora)
        assertTrue(volvio)
    }

    @Test
    fun reprogramarMientrasEnviaMuestraEnviandoYDeshabilitaElBoton() {
        sembrar(laCita())
        val lento = RepoConPuertas(repo).apply { puertaEscritura = CompletableDeferred() }
        var volvio = false
        compose.setContent {
            VitaLabTheme {
                ReprogramarCitaScreen(
                    ReprogramarCitaViewModel(lento, SavedStateHandle(mapOf("id" to 1L)), hoy = { hoy }),
                    onVolver = { volvio = true }
                )
            }
        }
        compose.onNodeWithText("8:00 a.m.").performScrollTo().performClick()
        compose.onNodeWithText("Guardar cambios").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Enviando…").performScrollTo().assertIsNotEnabled()
        assertFalse(volvio)

        lento.puertaEscritura!!.complete(Unit)
        compose.waitForIdle()
        assertTrue(volvio)
    }

    @Test
    fun detalleConErrorDeRedMantieneElAvisoConReintentarHastaQueFunciona() {
        sembrar(laCita())
        repo.errorEscritura = errorDeRed()
        compose.setContent {
            VitaLabTheme { CitaDetalleScreen(CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 1L))), {}, {}, {}) }
        }
        compose.onNodeWithText("Cancelar cita").performScrollTo().performClick()
        compose.onNodeWithText("Sí, cancelar").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("No se pudo completar la acción").assertExists()
        compose.onNodeWithText(MENSAJE_SIN_CONEXION).assertExists()
        assertEquals(EstadoCita.PROGRAMADA, repo.listaCitas.value.single().cita.estado)
        // Pasa el tiempo del aviso corto: el banner no desaparece solo.
        compose.mainClock.advanceTimeBy(10_000)
        compose.onNodeWithText("Reintentar").assertExists()

        repo.errorEscritura = null
        compose.onNodeWithText("Reintentar").performClick()
        compose.waitForIdle()
        assertEquals(EstadoCita.CANCELADA, repo.listaCitas.value.single().cita.estado)
        compose.onNodeWithText("Cita cancelada").assertExists()
        compose.onNodeWithText("No se pudo completar la acción").assertDoesNotExist()
    }

    @Test
    fun detalleConservaElErrorDeRedAlRotar() {
        sembrar(laCita())
        repo.errorEscritura = errorDeRed()
        val rotacion = StateRestorationTester(compose)
        val vm = CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 1L)))
        rotacion.setContent { VitaLabTheme { CitaDetalleScreen(vm, {}, {}, {}) } }
        compose.onNodeWithText("Cancelar cita").performScrollTo().performClick()
        compose.onNodeWithText("Sí, cancelar").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(MENSAJE_SIN_CONEXION).assertExists()

        rotacion.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithText(MENSAJE_SIN_CONEXION).assertExists()
        compose.onNodeWithText("Reintentar").assertExists()
    }

    @Test
    fun detalleMientrasProcesaDeshabilitaLasAccionesYDiceProcesando() {
        sembrar(laCita())
        val lento = RepoConPuertas(repo).apply { puertaEscritura = CompletableDeferred() }
        compose.setContent {
            VitaLabTheme { CitaDetalleScreen(CitaDetalleViewModel(lento, SavedStateHandle(mapOf("id" to 1L))), {}, {}, {}) }
        }
        compose.onNodeWithText("Marcar completada").performScrollTo().performClick()
        compose.onNodeWithText("Sí, completar").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Procesando…").assertExists()
        compose.onNodeWithText("Reprogramar").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Marcar completada").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Cancelar cita").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Eliminar del historial").performScrollTo().assertIsNotEnabled()

        lento.puertaEscritura!!.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText("Procesando…").assertDoesNotExist()
        assertEquals(EstadoCita.COMPLETADA, repo.listaCitas.value.single().cita.estado)
        compose.onNodeWithText("Cita marcada como completada").assertExists()
    }

    @Test
    fun detalleConErrorDeReglaDelServidorUsaElAvisoYNoOfreceReintentar() {
        sembrar(laCita())
        repo.errorEscritura = Resultado.Error("La cita ya no existe en el servidor. Actualiza la lista.")
        compose.setContent {
            VitaLabTheme { CitaDetalleScreen(CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 1L))), {}, {}, {}) }
        }
        compose.onNodeWithText("Cancelar cita").performScrollTo().performClick()
        compose.onNodeWithText("Sí, cancelar").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("La cita ya no existe en el servidor. Actualiza la lista.").assertExists()
        compose.onNodeWithText("Reintentar").assertDoesNotExist()
    }

    @Test
    fun detalleDeUnaCitaQueNoExisteOfreceVolver() {
        var volvio = false
        compose.setContent {
            VitaLabTheme { CitaDetalleScreen(CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 99L))), { volvio = true }, {}, {}) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("No encontramos esta cita. Puede que ya se haya eliminado.").assertExists()
        compose.onNodeWithText("Volver a mis citas").performClick()
        assertTrue(volvio)
    }

    @Test
    fun detalleMuestraLaSeccionDeFotoYSuBotonAbreLaPantallaDeLaFoto() {
        sembrar(laCita(id = 7))
        var abierta = -1L
        compose.setContent {
            VitaLabTheme { CitaDetalleScreen(CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 7L))), {}, {}, { abierta = it }) }
        }
        compose.onNodeWithText("Foto de la orden médica").performScrollTo().assertExists()
        // Cualquier botón de la sección de foto (el texto exacto es de ui-foto): el primero que mencione «foto» o «fotografiar».
        compose.onAllNodes(hasClickAction() and hasText("foto", substring = true, ignoreCase = true)).onFirst()
            .performScrollTo().performClick()
        assertEquals(7L, abierta)
    }
}

/**
 * Repositorio falso cuyas escrituras y la sincronización esperan una «puerta»: sirve para ver el estado «enviando»
 * antes de que el servidor (simulado) responda. El resto se delega en [base].
 */
private class RepoConPuertas(private val base: FakeLabRepository) : LabRepository by base {
    var puertaCrear: CompletableDeferred<Unit>? = null
    var puertaEscritura: CompletableDeferred<Unit>? = null
    var puertaSync: CompletableDeferred<Unit>? = null

    override suspend fun crearCitaDesdeOrden(solicitud: SolicitudCita): Resultado<CitaCompleta> {
        puertaCrear?.await()
        return base.crearCitaDesdeOrden(solicitud)
    }

    override suspend fun reprogramarCita(id: Long, fecha: Long, hora: String, domicilio: Boolean, direccion: String): Resultado<Unit> {
        puertaEscritura?.await()
        return base.reprogramarCita(id, fecha, hora, domicilio, direccion)
    }

    override suspend fun cambiarEstadoCita(id: Long, estado: EstadoCita): Resultado<Unit> {
        puertaEscritura?.await()
        return base.cambiarEstadoCita(id, estado)
    }

    override suspend fun sincronizarCitas(): Resultado<Unit> {
        puertaSync?.await()
        return base.sincronizarCitas()
    }
}
