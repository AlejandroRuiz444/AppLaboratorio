package com.vitalab.app.ui.sesion

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.MainActivity
import com.vitalab.app.VitaLabApp
import com.vitalab.app.navigation.AlmacenesDeUsuario
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * La `MainActivity` real con el contenedor real (Room en memoria de Robolectric, sin red): login, rotación, cambio de usuario y Atrás.
 * No abre ninguna pantalla que llame a MedlinePlus ni a MockAPI.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class MainActivitySesionTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun hay(texto: String) = compose.onAllNodesWithText(texto).fetchSemanticsNodes().isNotEmpty()

    private fun esperar(texto: String) = compose.waitUntil(10_000) { hay(texto) }

    private fun escribirCredenciales(usuario: String, clave: String = "1234") {
        compose.onNodeWithText("Usuario").performTextInput(usuario)
        compose.onNodeWithText("Contraseña").performTextInput(clave)
        compose.onNodeWithText("Ingresar").performClick()
    }

    private fun almacenesDe(escenario: ActivityScenario<MainActivity>): AlmacenesDeUsuario {
        lateinit var almacenes: AlmacenesDeUsuario
        escenario.onActivity { almacenes = ViewModelProvider(it)[AlmacenesDeUsuario::class.java] }
        return almacenes
    }

    @Test
    fun elLoginConservaLoEscritoAlRotarYLaAppNoSeVeSinSesion() {
        ActivityScenario.launch(MainActivity::class.java).use { escenario ->
            compose.onNodeWithText("Usuarios de prueba: ana / 1234 · carlos / 1234").assertExists()
            assertTrue("sin sesión no debe verse la app", !hay("Laboratorio Clínico"))

            compose.onNodeWithText("Usuario").performTextInput("carlos")
            escenario.recreate()
            compose.waitForIdle()

            compose.onNodeWithText("carlos").assertExists()
        }
    }

    @Test
    fun ingresarMuestraAlUsuarioSobreviveALaRotacionYCerrarSesionVuelveAlLoginVacio() {
        ActivityScenario.launch(MainActivity::class.java).use { escenario ->
            escribirCredenciales("Ana") // se compara en minúsculas y recortado
            esperar("Hola, Ana Torres")
            assertEquals(setOf(1L), almacenesDe(escenario).usuarios)
            val almacenDeAna = almacenesDe(escenario).de(1)

            escenario.recreate()
            esperar("Hola, Ana Torres")
            assertSame("la rotación conserva el almacén del usuario", almacenDeAna, almacenesDe(escenario).de(1))

            compose.onNodeWithText("Cerrar sesión").performClick()
            compose.onNode(hasText("Cerrar sesión") and hasAnyAncestor(isDialog())).performClick()
            esperar("Iniciar sesión")
            assertTrue("no queda nada de Ana en pantalla", !hay("Hola, Ana Torres") && !hay("Laboratorio Clínico"))
            assertTrue("el login queda vacío: no hereda ni usuario ni clave", !hay("Ana") && !hay("ana"))
            assertEquals(emptySet<Long>(), almacenesDe(escenario).usuarios)
        }
    }

    @Test
    fun alCambiarDeUsuarioElNuevoNoVeNadaDelAnterior() {
        ActivityScenario.launch(MainActivity::class.java).use { escenario ->
            escribirCredenciales("ana")
            esperar("Hola, Ana Torres")

            // Cambio directo, sin pasar por el login: lo más duro para el aislamiento.
            val sesion = ApplicationProvider.getApplicationContext<VitaLabApp>().container.sesion
            runBlocking { sesion.iniciarSesion("carlos", "1234") }
            esperar("Hola, Carlos Mejía")

            assertTrue("no debe verse a Ana", !hay("Hola, Ana Torres"))
            assertEquals("solo queda el almacén del usuario activo", setOf(2L), almacenesDe(escenario).usuarios)
            compose.onNodeWithText("Laboratorio Clínico").assertExists()
        }
    }

    @Test
    fun unDobleToqueEnVolverSoloSaleDeUnaPantalla() {
        ActivityScenario.launch(MainActivity::class.java).use {
            escribirCredenciales("ana")
            esperar("Hola, Ana Torres")
            compose.onNodeWithText("Estadísticas").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Volver").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle() // que termine la animación de entrada: la pantalla ya está activa

            // Dos toques seguidos, sin que avance la animación entre uno y otro (como un dedo rápido).
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription("Volver").performClick()
            compose.onNodeWithContentDescription("Volver").performClick()
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()

            assertTrue("el segundo toque no debe sacar también Inicio", hay("Laboratorio Clínico"))
        }
    }
}
