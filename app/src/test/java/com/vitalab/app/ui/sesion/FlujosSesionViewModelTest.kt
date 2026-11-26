package com.vitalab.app.ui.sesion

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.FakeLabRepository
import com.vitalab.app.MainDispatcherRule
import com.vitalab.app.data.catalogoExamenes
import com.vitalab.app.data.repository.EntradaInfo
import com.vitalab.app.data.repository.InfoExterna
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.navigation.Rutas
import com.vitalab.app.ui.screens.ExamenInfoScreen
import com.vitalab.app.ui.screens.InicioScreen
import com.vitalab.app.ui.screens.login.LoginScreen
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.ExamenInfoViewModel
import com.vitalab.app.viewmodel.InicioViewModel
import com.vitalab.app.viewmodel.LoginViewModel
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Las pantallas de `ui-sesion` conectadas a sus ViewModels reales (con el repositorio falso): comprueba el cableado, no solo el dibujo. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class FlujosSesionViewModelTest {
    @get:Rule(order = 0) val registrarActivity = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1) val main = MainDispatcherRule()
    @get:Rule(order = 2) val compose = createComposeRule()

    private val repo = FakeLabRepository()
    private val ficha = EntradaInfo("Prueba de glucosa", "Resumen de la ficha.", "https://medlineplus.gov/spanish/ency/article/003482.htm")

    private fun infoVm(examenId: Long = 2L) = ExamenInfoViewModel(repo, SavedStateHandle(mapOf(Rutas.ARG_ID to examenId)))

    @Test
    fun elLoginEnviaLoEscritoAlRepositorio() {
        val vm = LoginViewModel(repo)
        compose.setContent { VitaLabTheme { LoginScreen(vm) } }

        compose.onNodeWithText("Usuario").performTextInput("ana")
        compose.onNodeWithText("Contraseña").performTextInput("1234")
        compose.onNodeWithText("Ingresar").performClick()

        assertEquals("ana" to "1234", repo.ultimoLogin)
    }

    @Test
    fun conCamposVaciosMuestraLosErroresYNoLlamaAlRepositorio() {
        val vm = LoginViewModel(repo)
        compose.setContent { VitaLabTheme { LoginScreen(vm) } }

        compose.onNodeWithText("Ingresar").performClick()

        compose.onNodeWithText("Escribe tu usuario").assertExists()
        compose.onNodeWithText("Escribe tu contraseña").assertExists()
        assertNull(repo.ultimoLogin)
    }

    @Test
    fun conCredencialesMalasMuestraElErrorGeneralYVuelveAHabilitarElBoton() {
        repo.resultadoLogin = Resultado.Error("Usuario o contraseña incorrectos.")
        val vm = LoginViewModel(repo)
        compose.setContent { VitaLabTheme { LoginScreen(vm) } }

        compose.onNodeWithText("Usuario").performTextInput("ana")
        compose.onNodeWithText("Contraseña").performTextInput("mala")
        compose.onNodeWithText("Ingresar").performClick()

        compose.onNodeWithText("Usuario o contraseña incorrectos.").assertExists()
        compose.onNodeWithText("Ingresar").assertExists() // no quedó en «Ingresando…»
    }

    @Test
    fun laInfoDelExamenPasaPorCargandoDatosYElEnlaceAbreElNavegador() {
        val puerta = CompletableDeferred<Unit>()
        repo.puertaInfo = puerta
        repo.infoForzada = InfoExterna.ConDatos(listOf(ficha))
        val vm = infoVm()
        compose.setContent { VitaLabTheme { ExamenInfoScreen(vm, onVolver = {}) } }

        compose.onNodeWithText("Consultando MedlinePlus…").assertExists()
        compose.onNodeWithText("Fuente: MedlinePlus (NIH)").assertExists()
        compose.onNodeWithText("Glucosa en ayunas").assertExists()

        puerta.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText(ficha.titulo).assertExists()
        assertEquals(listOf(2), repo.examenesConsultados)

        compose.onNodeWithText("Ver en MedlinePlus").performClick()
        val intento: Intent? = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertNotNull("debe abrir el navegador", intento)
        assertEquals(Intent.ACTION_VIEW, intento!!.action)
        assertEquals(ficha.enlace, intento.dataString)
    }

    @Test
    fun reintentarTrasUnErrorDeRedVuelveAConsultarYMuestraLosDatos() {
        repo.infoForzada = InfoExterna.Error("Sin conexión. Revisa tu internet y vuelve a intentar.", reintentable = true)
        val vm = infoVm()
        compose.setContent { VitaLabTheme { ExamenInfoScreen(vm, onVolver = {}) } }
        compose.onNodeWithText("Sin conexión. Revisa tu internet y vuelve a intentar.").assertExists()

        repo.infoForzada = InfoExterna.ConDatos(listOf(ficha))
        compose.onNodeWithText("Reintentar").performClick()

        compose.onNodeWithText(ficha.titulo).assertExists()
        assertEquals(listOf(2, 2), repo.examenesConsultados)
    }

    @Test
    fun unExamenSinLoincMuestraSuMotivoSinPedirReintentar() {
        val sinLoinc = catalogoExamenes[0].copy(id = 12, nombre = "Examen nuevo", loinc = null)
        repo.examenes.value = catalogoExamenes + sinLoinc
        repo.infoForzada = InfoExterna.SinDatos("Este examen no tiene un código LOINC asociado, así que no hay información externa.")
        val vm = infoVm(12L)
        compose.setContent { VitaLabTheme { ExamenInfoScreen(vm, onVolver = {}) } }

        compose.onNodeWithText("Examen nuevo").assertExists()
        compose.onNodeWithText("Este examen no tiene un código LOINC asociado, así que no hay información externa.").assertExists()
        compose.onNodeWithText("Reintentar").assertDoesNotExist()
    }

    @Test
    fun inicioMuestraElNombreDelRepositorioYCerrarSesionLlegaAlRepositorioSoloAlConfirmar() {
        val vm = InicioViewModel(repo)
        compose.setContent {
            VitaLabTheme { InicioScreen(vm, onVerExamenes = {}, onVerOrden = {}, onVerCita = {}, onVerEstadisticas = {}) }
        }
        compose.onNodeWithText("Hola, Ana Torres").assertExists()

        compose.onNodeWithText("Cerrar sesión").performClick()
        assertEquals(0, repo.sesionesCerradas)
        compose.onNode(hasText("Cerrar sesión") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(1, repo.sesionesCerradas)
    }
}
