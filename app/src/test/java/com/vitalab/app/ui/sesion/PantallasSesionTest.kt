package com.vitalab.app.ui.sesion

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.data.Examen
import com.vitalab.app.data.catalogoExamenes
import com.vitalab.app.data.repository.EntradaInfo
import com.vitalab.app.data.repository.InfoExterna
import com.vitalab.app.ui.screens.AVISO_SIN_NAVEGADOR
import com.vitalab.app.ui.screens.CREDITO_MEDLINEPLUS
import com.vitalab.app.ui.screens.ExamenInfoContenido
import com.vitalab.app.ui.screens.ExamenesContenido
import com.vitalab.app.ui.screens.InicioContenido
import com.vitalab.app.ui.screens.enlaceSeguro
import com.vitalab.app.ui.screens.login.LoginContenido
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.CatalogoUiState
import com.vitalab.app.viewmodel.ExamenInfoUiState
import com.vitalab.app.viewmodel.InicioUiState
import com.vitalab.app.viewmodel.LoginUiState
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
import org.robolectric.annotation.Config

/**
 * Pantallas del tercer corte que toca `ui-sesion` (login, información externa del examen, botón «Más información» del
 * catálogo y cierre de sesión en Inicio), con las versiones sin estado: comprueban qué se dibuja y qué eventos salen.
 * Pantalla alta (411x891 dp): con la de fábrica (320x470) los botones de abajo quedan fuera de la ventana y el clic no llega.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PantallasSesionTest {
    @get:Rule(order = 0) val registrarActivity = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1) val compose = createComposeRule()

    private val glucosa = catalogoExamenes[1]
    private val ficha = EntradaInfo(
        "Prueba de glucosa en la sangre", "La glucosa es un tipo de azúcar.\n• Se mide en sangre.",
        "https://medlineplus.gov/spanish/ency/article/003482.htm"
    )

    // --- Login ---

    @Test
    fun elLoginMuestraLaNotaDeUsuariosDePruebaYEmiteLosEventos() {
        // Un campo sin estado real se revierte al escribir en otro: se simula el ViewModel con un estado propio.
        var estado by mutableStateOf(LoginUiState())
        var ingresos = 0
        compose.setContent {
            VitaLabTheme {
                LoginContenido(estado, { estado = estado.copy(usuario = it) }, { estado = estado.copy(clave = it) }, { ingresos++ })
            }
        }

        compose.onNodeWithText("Usuarios de prueba: ana / 1234 · carlos / 1234").assertExists()
        compose.onNodeWithText("Usuario").performTextInput("ana")
        compose.onNodeWithText("Contraseña").performTextInput("1234")
        compose.onNodeWithText("Ingresar").performClick()

        assertEquals("ana", estado.usuario)
        assertEquals("1234", estado.clave)
        assertEquals(1, ingresos)
    }

    @Test
    fun elLoginMuestraLosErroresTalComoLosEntregaElViewModel() {
        compose.setContent {
            VitaLabTheme {
                LoginContenido(
                    LoginUiState(
                        usuario = "ana", errorUsuario = "Escribe tu usuario", errorClave = "Escribe tu contraseña",
                        errorGeneral = "Usuario o contraseña incorrectos.", intentado = true
                    ),
                    {}, {}, {}
                )
            }
        }
        compose.onNodeWithText("Escribe tu usuario").assertExists()
        compose.onNodeWithText("Escribe tu contraseña").assertExists()
        compose.onNodeWithText("Usuario o contraseña incorrectos.").assertExists()
    }

    @Test
    fun mientrasIngresaElBotonSeDeshabilitaYMuestraProgreso() {
        compose.setContent { VitaLabTheme { LoginContenido(LoginUiState(usuario = "ana", clave = "1234", ingresando = true), {}, {}, {}) } }

        compose.onNodeWithText("Ingresando…").assertIsNotEnabled()
        compose.onNodeWithText("Ingresar").assertDoesNotExist()
    }

    @Test
    fun laContrasenaSePuedeMostrarYOcultar() {
        compose.setContent { VitaLabTheme { LoginContenido(LoginUiState(clave = "1234"), {}, {}, {}) } }

        compose.onNodeWithContentDescription("Mostrar contraseña").performClick()
        compose.onNodeWithContentDescription("Ocultar contraseña").assertExists()
        compose.onNodeWithText("Ocultar").performClick()
        compose.onNodeWithContentDescription("Mostrar contraseña").assertExists()
    }

    // --- Información externa del examen ---

    private fun mostrarInfo(
        estado: ExamenInfoUiState,
        volver: () -> Unit = {},
        reintentar: () -> Unit = {},
        abrir: (String) -> Boolean = { true }
    ) = compose.setContent { VitaLabTheme { ExamenInfoContenido(estado, volver, reintentar, abrir) } }

    @Test
    fun consultandoMuestraElProgresoElExamenYElCredito() {
        mostrarInfo(ExamenInfoUiState(cargando = false, examen = glucosa))

        compose.onNodeWithText("Consultando MedlinePlus…").assertExists()
        compose.onNodeWithText(glucosa.nombre).assertExists()
        compose.onNodeWithText(glucosa.descripcion).assertExists()
        compose.onNodeWithText("LOINC ${glucosa.loinc}").assertExists()
        compose.onNodeWithText(CREDITO_MEDLINEPLUS).assertExists()
    }

    @Test
    fun conDatosMuestraLaFichaYElEnlaceAbreElNavegador() {
        val abiertos = mutableListOf<String>()
        mostrarInfo(
            ExamenInfoUiState(cargando = false, examen = glucosa, info = InfoExterna.ConDatos(listOf(ficha))),
            abrir = { abiertos += it; true }
        )

        compose.onNodeWithText(ficha.titulo).assertExists()
        compose.onNodeWithText(ficha.resumen).assertExists()
        compose.onNodeWithText(CREDITO_MEDLINEPLUS).assertExists()
        compose.onNodeWithText("Ver en MedlinePlus").performClick()
        assertEquals(listOf(ficha.enlace), abiertos)
        compose.onNodeWithText(AVISO_SIN_NAVEGADOR).assertDoesNotExist()
    }

    @Test
    fun siNoHayAppQueAbraElEnlaceSeAvisa() {
        mostrarInfo(
            ExamenInfoUiState(cargando = false, examen = glucosa, info = InfoExterna.ConDatos(listOf(ficha))),
            abrir = { false }
        )

        compose.onNodeWithText("Ver en MedlinePlus").performClick()
        compose.onNodeWithText(AVISO_SIN_NAVEGADOR).assertExists()
    }

    @Test
    fun soloSeAbrenEnlacesWebYUnaFichaSinEnlaceNoTraeBoton() {
        assertEquals("https://medlineplus.gov/x", enlaceSeguro(" https://medlineplus.gov/x "))
        assertEquals("http://medlineplus.gov/x", enlaceSeguro("http://medlineplus.gov/x"))
        assertNull(enlaceSeguro("javascript:alert(1)"))
        assertNull(enlaceSeguro("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(enlaceSeguro("   "))
        assertNull(enlaceSeguro(null))

        mostrarInfo(ExamenInfoUiState(cargando = false, examen = glucosa, info = InfoExterna.ConDatos(listOf(ficha.copy(enlace = "javascript:alert(1)")))))
        compose.onNodeWithText(ficha.titulo).assertExists()
        compose.onNodeWithText("Ver en MedlinePlus").assertDoesNotExist()
    }

    @Test
    fun sinDatosMuestraElMotivoSinReintentarYConElCredito() {
        mostrarInfo(ExamenInfoUiState(cargando = false, examen = glucosa, info = InfoExterna.SinDatos("MedlinePlus no tiene información para este examen.")))

        compose.onNodeWithText("MedlinePlus no tiene información para este examen.").assertExists()
        compose.onNodeWithText("Reintentar").assertDoesNotExist()
        compose.onNodeWithText(CREDITO_MEDLINEPLUS).assertExists()
    }

    @Test
    fun elErrorOfreceReintentarSoloSiEsReintentable() {
        var reintentos = 0
        val sinRed = InfoExterna.Error("Sin conexión. Revisa tu internet y vuelve a intentar.", reintentable = true)
        mostrarInfo(ExamenInfoUiState(cargando = false, examen = glucosa, info = sinRed), reintentar = { reintentos++ })

        compose.onNodeWithText(sinRed.mensaje).assertExists()
        compose.onNodeWithText("Reintentar").performClick()
        assertEquals(1, reintentos)
    }

    @Test
    fun unErrorNoReintentableNoTraeBotonPeroMuestraElMensajeYElCredito() {
        mostrarInfo(ExamenInfoUiState(cargando = false, examen = glucosa, info = InfoExterna.Error("El servidor respondió 404.", reintentable = false)))

        compose.onNodeWithText("El servidor respondió 404.").assertExists()
        compose.onNodeWithText("Reintentar").assertDoesNotExist()
        compose.onNodeWithText(CREDITO_MEDLINEPLUS).assertExists()
    }

    @Test
    fun examenNoEncontradoYBotonVolver() {
        var volver = 0
        mostrarInfo(ExamenInfoUiState(cargando = false, noEncontrado = true), volver = { volver++ })

        compose.onNodeWithText("No encontramos este examen.").assertExists()
        compose.onNodeWithText("Volver").performClick()
        compose.onNodeWithContentDescription("Volver").performClick()
        assertEquals(2, volver)
    }

    // --- Catálogo: «Más información» ---

    private fun mostrarCatalogo(estado: CatalogoUiState, vistos: MutableList<Int> = mutableListOf(), editados: MutableList<Int> = mutableListOf()) =
        compose.setContent {
            VitaLabTheme {
                ExamenesContenido(
                    estado, onBusquedaChange = {}, onCategoriaChange = {}, onLimpiarFiltros = {}, onModoAdminChange = {},
                    onAlternarOrden = {}, onCambiarActivo = {}, onVerOrden = {}, onNuevoExamen = {},
                    onEditarExamen = { editados += it }, onVerInfo = { vistos += it }
                )
            }
        }

    @Test
    fun cadaTarjetaTraeMasInformacionQueAbreLaInfoDeESEExamen() {
        val vistos = mutableListOf<Int>()
        mostrarCatalogo(CatalogoUiState(examenes = catalogoExamenes.take(2), totalActivos = 2, cargando = false), vistos)

        compose.onAllNodesWithText("Más información").assertCountEquals(2)
        compose.onNodeWithContentDescription("Más información sobre ${catalogoExamenes[1].nombre}").performClick()
        assertEquals(listOf(catalogoExamenes[1].id), vistos)
        // Lo de antes sigue ahí.
        compose.onAllNodesWithText("Agregar").assertCountEquals(2)
    }

    @Test
    fun enModoAdminMasInformacionConvivConEditarYDesactivar() {
        val vistos = mutableListOf<Int>()
        val editados = mutableListOf<Int>()
        val inactivo: Examen = catalogoExamenes[3].copy(activo = false)
        mostrarCatalogo(
            CatalogoUiState(examenes = listOf(catalogoExamenes[0], inactivo), totalActivos = 1, modoAdmin = true, cargando = false),
            vistos, editados
        )

        compose.onAllNodesWithText("Más información").assertCountEquals(2)
        compose.onAllNodesWithText("Editar").assertCountEquals(2)
        compose.onNodeWithText("Desactivar").assertExists()
        compose.onNodeWithText("Reactivar").assertExists()
        compose.onNodeWithContentDescription("Más información sobre ${inactivo.nombre}").performClick()
        compose.onNodeWithContentDescription("Editar ${catalogoExamenes[0].nombre}").performClick()
        assertEquals(listOf(inactivo.id), vistos)
        assertEquals(listOf(catalogoExamenes[0].id), editados)
    }

    // --- Inicio: usuario activo y cierre de sesión ---

    private fun mostrarInicio(nombre: String, cerrar: () -> Unit) = compose.setContent {
        VitaLabTheme {
            InicioContenido(
                InicioUiState(nombreUsuario = nombre, totalExamenes = 11, cargando = false),
                onVerExamenes = {}, onVerOrden = {}, onVerCita = {}, onVerEstadisticas = {}, onCerrarSesion = cerrar
            )
        }
    }

    private fun botonDelDialogo(texto: String) = compose.onNode(hasText(texto) and hasAnyAncestor(isDialog()))

    @Test
    fun inicioSaludaAlUsuarioActivoYPideConfirmacionAntesDeCerrarSesion() {
        var cierres = 0
        mostrarInicio("Ana Torres") { cierres++ }

        compose.onNodeWithText("Hola, Ana Torres").assertExists()
        compose.onNodeWithText("Laboratorio Clínico").assertExists()
        compose.onNodeWithText("Cerrar sesión").performClick()
        assertEquals("abrir el diálogo no cierra la sesión", 0, cierres)

        botonDelDialogo("Cancelar").performClick()
        assertEquals(0, cierres)
        assertTrue(compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())

        compose.onNodeWithText("Cerrar sesión").performClick()
        botonDelDialogo("Cerrar sesión").performClick()
        assertEquals(1, cierres)
    }

    @Test
    fun sinNombreCargadoNoSaludaPeroCerrarSesionSigueDisponible() {
        mostrarInicio("") {}

        compose.onAllNodesWithText("Hola,", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Cerrar sesión").assertExists()
    }
}
