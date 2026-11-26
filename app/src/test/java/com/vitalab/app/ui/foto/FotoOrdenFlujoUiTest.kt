package com.vitalab.app.ui.foto

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.FakeLabRepository
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.sensor.LecturaLuz
import com.vitalab.app.sensor.LuzAmbiente
import com.vitalab.app.ui.components.citaDeEjemplo
import com.vitalab.app.ui.screens.citas.FotoOrdenScreen
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.FotoOrdenViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * `FotoOrdenScreen` completa en la JVM: ViewModel real, repositorio en memoria y un `ActivityResultRegistry` falso que hace de
 * sistema (diálogo de permiso y cámara). Prueba el flujo permiso -> cámara -> guardado, las denegaciones, los errores y la rotación.
 * Sin cámara ni permisos reales: eso solo se ve en un teléfono.
 */
@RunWith(RobolectricTestRunner::class)
class FotoOrdenFlujoUiTest {
    @get:Rule(order = 0) val registrarActivity = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val repo = FakeLabRepository().apply { listaCitas.value = listOf(citaDeEjemplo(1, codigo = "VL-4821")) }
    private val luz = MutableStateFlow<LecturaLuz>(LecturaLuz.Esperando)
    private val registro = RegistroResultadosFalso()
    private val sistema = object : ActivityResultRegistryOwner {
        override val activityResultRegistry get() = registro
    }
    private var volvio = 0

    private fun nuevoVm() = FotoOrdenViewModel(
        repo,
        object : LuzAmbiente { override val lectura: Flow<LecturaLuz> = luz },
        SavedStateHandle(mapOf("id" to 1L))
    )

    @Composable
    private fun Pantalla(vm: FotoOrdenViewModel) {
        VitaLabTheme { CompositionLocalProvider(LocalActivityResultRegistryOwner provides sistema) { FotoOrdenScreen(vm) { volvio++ } } }
    }

    private fun mostrar(vm: FotoOrdenViewModel = nuevoVm()): FotoOrdenViewModel {
        compose.setContent { Pantalla(vm) }
        return vm
    }

    private fun concederCamara() = shadowOf(app).grantPermissions(Manifest.permission.CAMERA)

    private fun <O> responder(lanzamiento: RegistroResultadosFalso.Lanzamiento, resultado: O) {
        compose.runOnUiThread { registro.dispatchResult(lanzamiento.codigo, resultado) }
        compose.waitForIdle()
    }

    // Sin el waitForIdle() de cada vuelta, `waitUntil` solo no vacía la cola del hilo principal de Robolectric y espera en vano.
    private fun esperar(condicion: () -> Boolean) = compose.waitUntil(5_000) { compose.waitForIdle(); condicion() }

    private fun existe(texto: String, subcadena: Boolean = false) =
        runCatching { compose.onNodeWithText(texto, substring = subcadena).assertExists() }.isSuccess

    // --- Flujo feliz ---

    @Test
    fun conPermisoLaCamaraSeAbreConLaUriDelViewModelYAlVolverSeGuardaLaFoto() {
        concederCamara()
        mostrar()
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.camaras().isNotEmpty() }

        // Sin pedir permiso (ya estaba concedido) y con la URI que entregó el ViewModel.
        assertTrue(registro.permisos().isEmpty())
        assertEquals(Uri.parse("content://fake/ordenes/1.jpg"), registro.camaras().single().entrada)
        assertNull(repo.fotoConfirmada)

        responder(registro.camaras().single(), true)
        esperar { repo.fotoConfirmada != null }
        assertEquals(1L to "ordenes/1_VL-1_1.jpg", repo.fotoConfirmada)
        esperar { existe("Foto de la orden guardada") }
    }

    @Test
    fun siElUsuarioCancelaLaCamaraSeDescartaElArchivoYNoSeGuardaNada() {
        concederCamara()
        mostrar()
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.camaras().isNotEmpty() }

        responder(registro.camaras().single(), false)

        assertEquals(listOf("ordenes/1_VL-1_1.jpg"), repo.capturasDescartadas)
        assertNull(repo.fotoConfirmada)
        compose.onNodeWithText("Foto de la orden guardada").assertDoesNotExist()
        compose.onNodeWithText("Tomar foto").assertIsEnabled() // se puede volver a intentar
    }

    // --- Permiso ---

    @Test
    fun sinPermisoLoPideAntesDeAbrirLaCamaraYSiLoNiegaExplicaPorQue() {
        mostrar()
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.permisos().isNotEmpty() }

        assertEquals(Manifest.permission.CAMERA, registro.permisos().single().entrada)
        assertTrue("la cámara no se abre sin permiso", registro.camaras().isEmpty())
        assertEquals(0, repo.capturasIniciadas)

        responder(registro.permisos().single(), false)

        compose.onNodeWithText("Falta el permiso de la cámara").assertExists()
        compose.onNodeWithText("Necesitamos la cámara para fotografiar tu orden médica.", substring = true).assertExists()
        assertTrue(registro.camaras().isEmpty())
        assertEquals(0, repo.capturasIniciadas)
        compose.onNodeWithText("Tomar foto").assertIsEnabled() // nada se rompe: la pantalla sigue viva
    }

    @Test
    fun conLaExplicacionPosibleSeOfreceReintentarYAlConcederSeAbreLaCamara() {
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, true)
        mostrar()
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.permisos().isNotEmpty() }
        responder(registro.permisos().single(), false)

        compose.onNodeWithText("Abrir ajustes").assertDoesNotExist() // el sistema todavía pregunta
        compose.onNodeWithText("Reintentar").performClick()
        esperar { registro.permisos().size == 2 }

        concederCamara()
        responder(registro.permisos().last(), true)
        esperar { registro.camaras().isNotEmpty() }
        assertEquals(1, repo.capturasIniciadas)
        compose.onNodeWithText("Falta el permiso de la cámara").assertDoesNotExist()
    }

    @Test
    fun siElPermisoQuedaBloqueadoSeOfreceAbrirLosAjustesDeLaApp() {
        mostrar()
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.permisos().isNotEmpty() }
        responder(registro.permisos().single(), false) // sin explicación posible = el sistema ya no pregunta

        compose.onNodeWithText("Reintentar").assertDoesNotExist()
        compose.onNodeWithText("Abrir ajustes").performClick()

        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals(Uri.parse("package:${app.packageName}"), intent.data)
    }

    @Test
    fun alVolverDeAjustesConElPermisoConcedidoDesapareceLaExplicacion() {
        mostrar()
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.permisos().isNotEmpty() }
        responder(registro.permisos().single(), false)
        compose.onNodeWithText("Falta el permiso de la cámara").assertExists()

        concederCamara() // el usuario lo activó en Ajustes
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()

        compose.onNodeWithText("Falta el permiso de la cámara").assertDoesNotExist()
        assertTrue("al volver solo se quita la explicación, no se abre la cámara", registro.camaras().isEmpty())
    }

    // --- Errores ---

    @Test
    fun sinAppDeCamaraDaUnMensajeClaroYDescartaElArchivo() {
        concederCamara()
        registro.falloAlLanzarCamara = ActivityNotFoundException("sin cámara")
        mostrar()
        compose.onNodeWithText("Tomar foto").performClick()

        esperar { existe("Este teléfono no tiene una app de cámara", subcadena = true) }
        assertEquals(listOf("ordenes/1_VL-1_1.jpg"), repo.capturasDescartadas)
        compose.onNodeWithText("Tomar foto").assertIsEnabled()
    }

    @Test
    fun siNoSeGuardaLaFotoSeAvisaConReintentarYReintentarVuelveAAbrirLaCamara() {
        concederCamara()
        repo.resultadoConfirmarFoto = Resultado.Error("No se guardó la foto. Intenta de nuevo.", reintentable = true)
        mostrar()
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.camaras().isNotEmpty() }
        responder(registro.camaras().single(), true)

        esperar { existe("No se guardó la foto. Intenta de nuevo.") }
        compose.onNodeWithText("Reintentar").performClick()

        esperar { registro.camaras().size == 2 }
        assertEquals(2, repo.capturasIniciadas)
    }

    // --- Rotación ---

    @Test
    fun alRotarConLaCamaraAbiertaLaCapturaPendienteSobreviveYNoSeRelanzaLaCamara() {
        concederCamara()
        val vm = nuevoVm() // el ViewModel sobrevive a la rotación; la composición no
        val rotacion = StateRestorationTester(compose)
        rotacion.setContent { Pantalla(vm) }
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.camaras().isNotEmpty() }

        rotacion.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertEquals("no se vuelve a abrir la cámara al rotar", 1, registro.camaras().size)
        assertEquals(1, repo.capturasIniciadas)

        responder(registro.camaras().single(), true) // la foto llega con la pantalla ya recreada
        esperar { repo.fotoConfirmada != null }
        assertEquals(1L to "ordenes/1_VL-1_1.jpg", repo.fotoConfirmada)
        assertTrue(repo.capturasDescartadas.isEmpty())
    }

    @Test
    fun alRotarConElPermisoBloqueadoSigueOfreciendoAbrirAjustes() {
        val vm = nuevoVm()
        val rotacion = StateRestorationTester(compose)
        rotacion.setContent { Pantalla(vm) }
        compose.onNodeWithText("Tomar foto").performClick()
        esperar { registro.permisos().isNotEmpty() }
        responder(registro.permisos().single(), false)
        compose.onNodeWithText("Abrir ajustes").assertExists()

        rotacion.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithText("Falta el permiso de la cámara").assertExists()
        compose.onNodeWithText("Abrir ajustes").assertExists()
        compose.onNodeWithText("Reintentar").assertDoesNotExist()
    }

    // --- Sensor de luz ---

    @Test
    fun elAvisoDeLuzSigueAlSensorEnTiempoReal() {
        mostrar()
        compose.onNodeWithText("Midiendo luz…").assertExists()

        luz.value = LecturaLuz.Lux(30f)
        esperar { existe("Poca luz (30 lux): acércate a una ventana o enciende una luz") }

        luz.value = LecturaLuz.Lux(500f)
        esperar { existe("Buena iluminación") }
        compose.onNodeWithText("Poca luz", substring = true).assertDoesNotExist()

        luz.value = LecturaLuz.NoDisponible
        esperar { existe("Este teléfono no tiene sensor de luz: puedes tomar la foto igual") }
        compose.onNodeWithText("Tomar foto").assertIsEnabled()
    }

    @Test
    fun elSensorSoloSeEscuchaMientrasLaPantallaSeVe() {
        mostrar()
        compose.waitForIdle()
        assertEquals("pantalla visible: un colector", 1, luz.subscriptionCount.value)

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED) // la app pasa al fondo
        compose.waitForIdle()
        assertEquals("en el fondo no se escucha el sensor", 0, luz.subscriptionCount.value)

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals(1, luz.subscriptionCount.value)
    }

    // --- Cita y navegación ---

    @Test
    fun siLaCitaNoExisteMuestraElAvisoYNoOfreceLaCamara() {
        repo.listaCitas.value = emptyList()
        mostrar()

        esperar { existe("No encontramos esta cita. Puede que ya se haya eliminado.") }
        compose.onNodeWithText("Tomar foto").assertDoesNotExist()
        compose.onNodeWithText("Volver a mis citas").performClick()
        assertEquals(1, volvio)
    }

    @Test
    fun laFlechaVuelveAlDetalle() {
        mostrar()
        compose.onNodeWithContentDescription("Volver").performClick()
        assertEquals(1, volvio)
    }
}
