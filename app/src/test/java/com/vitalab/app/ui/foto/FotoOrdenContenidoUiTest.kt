package com.vitalab.app.ui.foto

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.sensor.LecturaLuz
import com.vitalab.app.ui.components.FotoCargada
import com.vitalab.app.ui.components.FotoOrdenSeccionContenido
import com.vitalab.app.ui.screens.citas.FotoOrdenContenido
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.FotoOrdenUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** Estados visuales de la foto de la orden (cuerpo sin estado y sección del detalle), sin ViewModel ni cámara. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // ImageBitmap necesita gráficos reales; el modo LEGACY no crea el Bitmap
class FotoOrdenContenidoUiTest {
    // Misma razón que en NavegacionArgumentosTest: la Activity de prueba se registra aquí, no con ui-test-manifest.
    @get:Rule(order = 0) val registrarActivity = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1) val compose = createComposeRule()

    private fun estado(luz: LecturaLuz = LecturaLuz.Esperando, bloque: FotoOrdenUiState.() -> FotoOrdenUiState = { this }) =
        FotoOrdenUiState(cargando = false, codigoCita = "VL-4821", luz = luz).bloque()

    private fun mostrar(
        estado: FotoOrdenUiState,
        foto: FotoCargada = FotoCargada.SinFoto,
        bloqueado: Boolean = false,
        onVolver: () -> Unit = {},
        onTomar: () -> Unit = {},
        onAjustes: () -> Unit = {}
    ) {
        compose.setContent {
            VitaLabTheme { FotoOrdenContenido(estado, foto, bloqueado, remember { SnackbarHostState() }, onVolver, onTomar, onAjustes) }
        }
    }

    private val fotoLista by lazy { FotoCargada.Lista(ImageBitmap(40, 60)) }

    // --- Sensor de luz ---

    @Test
    fun pocaLuzAvisaConLosLuxYNoBloqueaLaCamara() {
        var toques = 0
        mostrar(estado(LecturaLuz.Lux(42f)), onTomar = { toques++ })

        compose.onNodeWithText("Poca luz (42 lux): acércate a una ventana o enciende una luz").assertExists()
        // Es un aviso, no una prohibición: el botón sigue activo y funciona.
        compose.onNodeWithText("Tomar foto").assertIsEnabled().performClick()
        assertEquals(1, toques)
    }

    @Test
    fun buenaLuzLoDiceYNoMuestraElAvisoDePocaLuz() {
        mostrar(estado(LecturaLuz.Lux(450f)))

        compose.onNodeWithText("Buena iluminación").assertExists()
        compose.onNodeWithText("450 lux").assertExists()
        compose.onNodeWithText("Poca luz", substring = true).assertDoesNotExist()
    }

    @Test
    fun enElUmbralYaEsBuenaLuz() {
        mostrar(estado(LecturaLuz.Lux(com.vitalab.app.sensor.LUX_MINIMO_RECOMENDADO)))
        compose.onNodeWithText("Buena iluminación").assertExists()
    }

    @Test
    fun mientrasElSensorNoMideDiceMidiendo() {
        mostrar(estado(LecturaLuz.Esperando))
        compose.onNodeWithText("Midiendo luz…").assertExists()
        compose.onNodeWithText("Tomar foto").assertIsEnabled()
    }

    @Test
    fun sinSensorLoDiceYLaPantallaSigueFuncionando() {
        var toques = 0
        mostrar(estado(LecturaLuz.NoDisponible), onTomar = { toques++ })

        compose.onNodeWithText("Este teléfono no tiene sensor de luz: puedes tomar la foto igual").assertExists()
        compose.onNodeWithText("Aún no hay foto de la orden").assertExists()
        compose.onNodeWithText("Tomar foto").assertIsEnabled().performClick()
        assertEquals(1, toques)
    }

    // --- Foto ---

    @Test
    fun sinFotoInvitaATomarlaYConFotoOfreceVolverATomar() {
        mostrar(estado())
        compose.onNodeWithText("Aún no hay foto de la orden").assertExists()
        compose.onNodeWithText("Tomar foto").assertExists()
        compose.onNodeWithText("Volver a tomar").assertDoesNotExist()
    }

    @Test
    fun conFotoLaMuestraConDescripcionYOfreceVolverATomar() {
        mostrar(estado { copy(foto = java.io.File("ordenes/1_VL-4821_1.jpg")) }, fotoLista)

        compose.onNodeWithContentDescription("Foto de la orden médica de la cita VL-4821").assertExists()
        compose.onNodeWithText("Volver a tomar").assertIsEnabled()
        compose.onNodeWithText("Aún no hay foto de la orden").assertDoesNotExist()
    }

    @Test
    fun unaFotoIlegibleNoTumbaLaPantallaYPermiteVolverATomarla() {
        mostrar(estado { copy(foto = java.io.File("ordenes/rota.jpg")) }, FotoCargada.Ilegible)

        compose.onNodeWithText("No se pudo mostrar la foto guardada.").assertExists()
        compose.onNodeWithText("Volver a tomar").assertIsEnabled()
    }

    @Test
    fun mientrasSeDecodificaLaFotoMuestraProgresoSinBloquearElBoton() {
        mostrar(estado { copy(foto = java.io.File("ordenes/1.jpg")) }, FotoCargada.Cargando)
        compose.onNodeWithContentDescription("Cargando la foto").assertExists()
        compose.onNodeWithText("Volver a tomar").assertIsEnabled()
    }

    // --- Permiso de la cámara ---

    @Test
    fun permisoDenegadoExplicaParaQueSirveYOfreceReintentar() {
        var reintentos = 0
        mostrar(estado { copy(permisoDenegado = true) }, onTomar = { reintentos++ })

        compose.onNodeWithText("Falta el permiso de la cámara").assertExists()
        compose.onNodeWithText("Necesitamos la cámara para fotografiar tu orden médica.", substring = true).assertExists()
        compose.onNodeWithText("Abrir ajustes").assertDoesNotExist()
        compose.onNodeWithText("Reintentar").performClick()
        assertEquals(1, reintentos)
    }

    @Test
    fun permisoBloqueadoOfreceAbrirAjustesEnVezDeReintentar() {
        var ajustes = 0
        mostrar(estado { copy(permisoDenegado = true) }, bloqueado = true, onAjustes = { ajustes++ })

        compose.onNodeWithText("Reintentar").assertDoesNotExist()
        compose.onNodeWithText("Bloqueaste el permiso", substring = true).assertExists()
        compose.onNodeWithText("Abrir ajustes").performClick()
        assertEquals(1, ajustes)
    }

    @Test
    fun sinPermisoDenegadoNoSeMuestraLaExplicacion() {
        mostrar(estado())
        compose.onNodeWithText("Falta el permiso de la cámara").assertDoesNotExist()
    }

    // --- Guardado, carga y cita inexistente ---

    @Test
    fun mientrasSeGuardaLaFotoElBotonSeDeshabilita() {
        mostrar(estado { copy(guardando = true) })
        compose.onNodeWithText("Guardando la foto…").assertIsNotEnabled()
    }

    @Test
    fun mientrasCargaLaCitaMuestraProgresoYNoLaCamara() {
        compose.setContent {
            VitaLabTheme { FotoOrdenContenido(FotoOrdenUiState(), FotoCargada.SinFoto, false, remember { SnackbarHostState() }, {}, {}, {}) }
        }
        compose.onNodeWithText("Cargando la cita…").assertExists()
        compose.onNodeWithText("Tomar foto").assertDoesNotExist()
        compose.onNodeWithText("Midiendo luz…").assertDoesNotExist()
    }

    @Test
    fun siLaCitaNoExisteLoDiceYOfreceVolver() {
        var volvio = 0
        mostrar(FotoOrdenUiState(cargando = false, noEncontrada = true), onVolver = { volvio++ })

        compose.onNodeWithText("No encontramos esta cita. Puede que ya se haya eliminado.").assertExists()
        compose.onNodeWithText("Tomar foto").assertDoesNotExist()
        compose.onNodeWithText("Volver a mis citas").performClick()
        assertEquals(1, volvio)
    }

    @Test
    fun elTituloYElCodigoDeLaCitaSeVen() {
        mostrar(estado())
        compose.onNodeWithText("Foto de la orden médica").assertExists()
        compose.onNodeWithText("Cita VL-4821").assertExists()
    }

    // --- Sección del detalle de la cita ---

    @Test
    fun laSeccionSinFotoInvitaAFotografiarLaOrden() {
        var abierta = 0
        compose.setContent { VitaLabTheme { FotoOrdenSeccionContenido(FotoCargada.SinFoto, { abierta++ }) } }

        compose.onNodeWithText("Foto de la orden médica").assertExists()
        compose.onNodeWithText("Aún no hay foto de la orden.").assertExists()
        compose.onNodeWithText("Fotografiar la orden").performClick()
        assertEquals(1, abierta)
    }

    @Test
    fun laSeccionConFotoMuestraLaMiniaturaYSeAbreAlTocarla() {
        var abierta = 0
        compose.setContent { VitaLabTheme { FotoOrdenSeccionContenido(fotoLista, { abierta++ }) } }

        compose.onNodeWithText("Aún no hay foto de la orden.").assertDoesNotExist()
        compose.onNodeWithText("Hay una foto guardada de la orden.").assertExists()
        compose.onNodeWithContentDescription("Miniatura de la foto de la orden médica").performClick()
        compose.onNodeWithText("Ver o cambiar la foto").performClick()
        assertEquals(2, abierta)
    }

    @Test
    fun laSeccionConUnaFotoIlegibleLoDiceYSigueOfreciendoAbrirla() {
        var abierta = 0
        compose.setContent { VitaLabTheme { FotoOrdenSeccionContenido(FotoCargada.Ilegible, { abierta++ }) } }

        compose.onNodeWithText("No se pudo mostrar la foto.").assertExists()
        compose.onNodeWithText("Ver o cambiar la foto").performClick()
        assertEquals(1, abierta)
    }
}
