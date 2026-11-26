package com.vitalab.app

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.navigation.LabRoot
import com.vitalab.app.ui.theme.VitaLabTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * `LabRoot` con el contenedor real: sin sesión muestra el login y no la app; al iniciar sesión muestra la app
 * (aquí, Inicio); al cerrarla vuelve al login. No depende de los textos del formulario de login: la sesión se
 * maneja directo con `SesionManager`, que es lo que observa `LabRoot`.
 */
@RunWith(RobolectricTestRunner::class)
class LabRootTest {
    @get:Rule(order = 0) val registrarActivity = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1) val compose = createComposeRule()

    private fun appVisible() = compose.onAllNodesWithText("Laboratorio Clínico").fetchSemanticsNodes().isNotEmpty()

    @Test
    fun sinSesionMuestraElLoginYConSesionLaAppYAlCerrarVuelveAlLogin() {
        val sesion = ApplicationProvider.getApplicationContext<VitaLabApp>().container.sesion
        assertNull(sesion.usuarioActivo.value)

        compose.setContent { VitaLabTheme { LabRoot() } }
        compose.waitForIdle()
        assertEquals("sin sesión no debe verse la app", false, appVisible())

        runBlocking { sesion.iniciarSesion("ana", "1234") }
        compose.waitUntil(10_000) { appVisible() }

        runBlocking { sesion.iniciarSesion("carlos", "1234") } // cambio directo de usuario: la app sigue visible
        compose.waitUntil(10_000) { appVisible() }
        assertEquals(2L, sesion.usuarioActivo.value)

        sesion.cerrarSesion()
        compose.waitUntil(10_000) { !appVisible() }
    }
}
