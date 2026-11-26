package com.vitalab.app.ui.foto

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import androidx.activity.ComponentActivity
import androidx.lifecycle.SavedStateHandle
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.FakeLabRepository
import com.vitalab.app.foto.decodificarFoto
import com.vitalab.app.sensor.LecturaLuz
import com.vitalab.app.sensor.LuzAmbiente
import com.vitalab.app.ui.components.FotoOrdenSeccion
import com.vitalab.app.ui.components.citaDeEjemplo
import com.vitalab.app.ui.screens.citas.FotoOrdenScreen
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.FotoOrdenViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Con un JPEG real creado en la prueba: `decodificarFoto` (reducción por `inSampleSize` y giro EXIF) y cómo lo muestran la
 * sección del detalle y la pantalla (decodificación en segundo plano, archivo ilegible). Gráficos NATIVOS de Robolectric:
 * el modo por defecto (LEGACY) no decodifica imágenes de verdad.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FotoOrdenFotoRealUiTest {
    @get:Rule(order = 0) val registrarActivity = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1) val carpeta = TemporaryFolder()
    @get:Rule(order = 2) val compose = createComposeRule()

    /** JPEG de `ancho` x `alto` px; `exif` = valor de `TAG_ORIENTATION` si se quiere simular una foto "acostada". */
    private var contador = 0

    private fun crearJpeg(ancho: Int, alto: Int, exif: Int? = null): File {
        val archivo = carpeta.newFile("orden_${ancho}x${alto}_${contador++}.jpg")
        val bitmap = Bitmap.createBitmap(ancho, alto, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(240, 235, 220)) }
        FileOutputStream(archivo).use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
        exif?.let {
            ExifInterface(archivo.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, it.toString()); saveAttributes() }
        }
        return archivo
    }

    private fun archivoRoto(): File = carpeta.newFile("rota.jpg").apply { writeText("esto no es una imagen") }

    // La decodificación corre en Dispatchers.IO (hilo real): se sondea hasta que termina.
    private fun esperar(condicion: () -> Boolean) = compose.waitUntil(10_000) { compose.waitForIdle(); condicion() }

    private fun existeDescripcion(texto: String) = runCatching { compose.onNodeWithContentDescription(texto).assertExists() }.isSuccess

    private fun existeTexto(texto: String) = runCatching { compose.onNodeWithText(texto).assertExists() }.isSuccess

    // --- decodificarFoto ---

    @Test
    fun decodificarFotoReduceUnaFotoGrandeSinPerderLaProporcion() {
        val bitmap = decodificarFoto(crearJpeg(2400, 1800), maxLado = 600)

        assertNotNull(bitmap)
        // inSampleSize es potencia de 2: el lado mayor queda entre maxLado y 2 * maxLado, y la proporción 4:3 se conserva.
        assertTrue("lado mayor ${bitmap!!.width}", bitmap.width in 600 until 1200)
        assertEquals(4.0 / 3.0, bitmap.width.toDouble() / bitmap.height, 0.02)
    }

    @Test
    fun decodificarFotoNoReduceUnaFotoQueYaEsPequena() {
        val bitmap = decodificarFoto(crearJpeg(400, 300), maxLado = 1280)
        assertEquals(400, bitmap!!.width)
        assertEquals(300, bitmap.height)
    }

    @Test
    fun decodificarFotoGiraLaFotoSegunSuOrientacionExif() {
        // Muchos teléfonos guardan la foto "acostada" (400x300) y lo indican con ROTATE_90: debe quedar de pie (300x400).
        val girada = decodificarFoto(crearJpeg(400, 300, exif = ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(300, girada!!.width)
        assertEquals(400, girada.height)

        val normal = decodificarFoto(crearJpeg(400, 300, exif = ExifInterface.ORIENTATION_NORMAL))
        assertEquals(400, normal!!.width)
    }

    @Test
    fun decodificarFotoDevuelveNullSiElArchivoNoSePuedeLeer() {
        assertNull(decodificarFoto(archivoRoto()))
        assertNull(decodificarFoto(File(carpeta.root, "no-existe.jpg")))
    }

    // --- Sección del detalle ---

    @Test
    fun laSeccionDecodificaLaMiniaturaEnSegundoPlano() {
        val foto = crearJpeg(2400, 1800)
        var abierta = 0
        compose.setContent { VitaLabTheme { FotoOrdenSeccion(foto = foto, onAbrirFoto = { abierta++ }) } }

        compose.onNodeWithText("Aún no hay foto de la orden.").assertDoesNotExist()
        esperar { existeDescripcion("Miniatura de la foto de la orden médica") }
        compose.onNodeWithContentDescription("Miniatura de la foto de la orden médica").performClick()
        assertEquals(1, abierta)
    }

    @Test
    fun laSeccionSinArchivoInvitaAFotografiar() {
        compose.setContent { VitaLabTheme { FotoOrdenSeccion(foto = null, onAbrirFoto = {}) } }
        compose.onNodeWithText("Aún no hay foto de la orden.").assertExists()
        compose.onNodeWithText("Fotografiar la orden").assertExists()
    }

    @Test
    fun laSeccionConUnArchivoRotoNoSeCaeYLoDice() {
        val roto = archivoRoto()
        compose.setContent { VitaLabTheme { FotoOrdenSeccion(foto = roto, onAbrirFoto = {}) } }

        esperar { existeTexto("No se pudo mostrar la foto.") }
        compose.onNodeWithText("Ver o cambiar la foto").assertExists()
    }

    // --- Pantalla con la foto de la cita (recuperada del disco) ---

    private fun pantallaConFoto(archivo: File) {
        val repo = FakeLabRepository().apply {
            // El repositorio en memoria resuelve la ruta tal cual (en la app real es relativa a filesDir).
            listaCitas.value = listOf(citaDeEjemplo(1, codigo = "VL-4821").let { it.copy(cita = it.cita.copy(fotoOrden = archivo.path)) })
        }
        val vm = FotoOrdenViewModel(
            repo,
            object : LuzAmbiente { override val lectura: Flow<LecturaLuz> = flowOf(LecturaLuz.Lux(300f)) },
            SavedStateHandle(mapOf("id" to 1L))
        )
        compose.setContent { VitaLabTheme { FotoOrdenScreen(vm) {} } }
    }

    @Test
    fun laPantallaMuestraLaFotoGuardadaDeLaCitaYOfreceVolverATomar() {
        pantallaConFoto(crearJpeg(2400, 1800))

        esperar { existeDescripcion("Foto de la orden médica de la cita VL-4821") }
        compose.onNodeWithText("Volver a tomar").assertExists()
        compose.onNodeWithText("Tomar foto").assertDoesNotExist()
        compose.onNodeWithText("Buena iluminación").assertExists()
    }

    @Test
    fun laPantallaConUnArchivoIlegibleLoDiceYSigueFuncionando() {
        pantallaConFoto(archivoRoto())

        esperar { existeTexto("No se pudo mostrar la foto guardada.") }
        compose.onNodeWithText("Volver a tomar").assertExists()
    }
}
