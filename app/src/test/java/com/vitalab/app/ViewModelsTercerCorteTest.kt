package com.vitalab.app

import androidx.lifecycle.SavedStateHandle
import com.vitalab.app.data.FRANJAS
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.local.Paciente
import com.vitalab.app.data.local.Usuario
import com.vitalab.app.data.repository.EntradaInfo
import com.vitalab.app.data.repository.InfoExterna
import com.vitalab.app.data.repository.Resultado
import com.vitalab.app.sensor.LecturaLuz
import com.vitalab.app.sensor.LuzAmbiente
import com.vitalab.app.ui.components.citaDeEjemplo
import com.vitalab.app.viewmodel.AccionCita
import com.vitalab.app.viewmodel.AgendarViewModel
import com.vitalab.app.viewmodel.CitaDetalleViewModel
import com.vitalab.app.viewmodel.CitasViewModel
import com.vitalab.app.viewmodel.ExamenInfoViewModel
import com.vitalab.app.viewmodel.FotoOrdenViewModel
import com.vitalab.app.viewmodel.InicioViewModel
import com.vitalab.app.viewmodel.LoginViewModel
import com.vitalab.app.viewmodel.ReprogramarCitaViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

/** Estados de carga / error / reintento de los ViewModels del 3.er corte (con el repositorio en memoria). */
@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelsTercerCorteTest {
    @get:Rule val main = MainDispatcherRule()
    private val repo = FakeLabRepository()

    private val hoy = LocalDate.of(2026, 11, 12)
    private val lunes = LocalDate.of(2026, 11, 16)
    private val sinConexion = Resultado.Error("Sin conexión. Revisa tu internet y vuelve a intentar.", reintentable = true)

    private class LuzFalsa : LuzAmbiente {
        val flujo = MutableStateFlow<LecturaLuz>(LecturaLuz.Esperando)
        override val lectura: Flow<LecturaLuz> = flujo
    }

    // --- Login ---

    @Test
    fun loginValidaAntesDeLlamarAlRepositorioYMuestraElErrorDeCredenciales() = runTest {
        val vm = LoginViewModel(repo)
        assertNull(vm.uiState.value.errorUsuario) // no aparece en rojo antes de tocar nada

        vm.onIngresar()
        assertEquals("Escribe tu usuario", vm.uiState.value.errorUsuario)
        assertEquals("Escribe tu contraseña", vm.uiState.value.errorClave)
        assertNull(repo.ultimoLogin)

        repo.resultadoLogin = Resultado.Error("Usuario o contraseña incorrectos.")
        vm.onUsuarioChange("ana")
        vm.onClaveChange("mala")
        vm.onIngresar()
        assertEquals("Usuario o contraseña incorrectos.", vm.uiState.value.errorGeneral)
        assertFalse(vm.uiState.value.ingresando)

        vm.onClaveChange("1234") // volver a escribir quita el error
        assertNull(vm.uiState.value.errorGeneral)
    }

    @Test
    fun loginExitosoLimpiaElFormularioParaQueElSiguienteUsuarioNoVeaLaClave() = runTest {
        val vm = LoginViewModel(repo)
        vm.onUsuarioChange("ana")
        vm.onClaveChange("1234")

        vm.onIngresar()

        assertEquals("ana" to "1234", repo.ultimoLogin)
        assertEquals("", vm.uiState.value.clave)
        assertEquals("", vm.uiState.value.usuario)
        assertFalse(vm.uiState.value.ingresando)
    }

    // --- Inicio ---

    @Test
    fun inicioMuestraElNombreDelUsuarioYCerrarSesionLlegaAlRepositorio() = runTest {
        val vm = InicioViewModel(repo, hoy = { hoy })
        mantener(vm.uiState)
        assertEquals("Ana Torres", vm.uiState.value.nombreUsuario)

        vm.onCerrarSesion()

        assertEquals(1, repo.sesionesCerradas)
        assertEquals("", vm.uiState.value.nombreUsuario)
    }

    // --- Citas: sincronizar ---

    @Test
    fun citasSincronizaAlAbrirYSiFallaMuestraElErrorConReintentarSinPerderLaLista() = runTest {
        repo.listaCitas.value = listOf(citaDeEjemplo(1))
        repo.resultadoSync = sinConexion

        val vm = CitasViewModel(repo)
        mantener(vm.uiState)

        assertEquals(1, repo.sincronizaciones) // se pidió al servidor al abrir
        assertEquals(sinConexion.mensaje, vm.uiState.value.errorSincronizacion)
        assertTrue(vm.uiState.value.errorReintentable)
        assertFalse(vm.uiState.value.sincronizando)
        assertEquals("sin internet la lista de Room sigue visible", 1, vm.uiState.value.citas.size)

        repo.resultadoSync = Resultado.Exito(Unit)
        vm.onReintentar()

        assertEquals(2, repo.sincronizaciones)
        assertNull(vm.uiState.value.errorSincronizacion)
        assertFalse(vm.uiState.value.errorReintentable)
    }

    @Test
    fun errorDeServidorNoReintentableNoOfreceReintentarYSePuedeDescartar() = runTest {
        repo.resultadoSync = Resultado.Error("El servidor respondió 404.", reintentable = false)
        val vm = CitasViewModel(repo)
        mantener(vm.uiState)

        assertEquals("El servidor respondió 404.", vm.uiState.value.errorSincronizacion)
        assertFalse(vm.uiState.value.errorReintentable)
        vm.onDescartarError()
        assertNull(vm.uiState.value.errorSincronizacion)
    }

    // --- Agendar / Reprogramar ---

    @Test
    fun agendarConErrorDeRedMuestraReintentarYReintentarReenviaLoMismo() = runTest {
        repo.ordenIds.value = listOf(1)
        val id = (repo.guardarPaciente(Paciente(nombre = "Ana Gómez", documento = "1020304050", telefono = "3001234567", correo = "a@a.com")) as Resultado.Exito).valor
        val vm = AgendarViewModel(repo, hoy = { hoy })
        vm.onPacienteSeleccionado(id)
        vm.onFechaChange(lunes.toEpochDay())
        vm.onHoraChange(FRANJAS.first())
        repo.resultadoForzado = sinConexion

        vm.onConfirmar()

        assertEquals(sinConexion.mensaje, vm.uiState.value.errorGeneral)
        assertTrue(vm.uiState.value.errorReintentable)
        assertFalse(vm.uiState.value.enviando)
        assertNull(vm.uiState.value.confirmada)

        repo.resultadoForzado = null // vuelve la red
        vm.onReintentar()

        assertNotNull(vm.uiState.value.confirmada)
        assertNull(vm.uiState.value.errorGeneral)
        assertFalse(vm.uiState.value.errorReintentable)
        assertEquals(1, repo.listaCitas.value.size) // una sola cita, no dos
    }

    @Test
    fun reprogramarConErrorDeRedOfreceReintentarYReintentarGuarda() = runTest {
        repo.listaCitas.value = listOf(citaDeEjemplo(1, fecha = lunes))
        val vm = ReprogramarCitaViewModel(repo, SavedStateHandle(mapOf("id" to 1L)), hoy = { hoy })
        vm.onHoraChange("8:00 a.m.")
        repo.errorEscritura = sinConexion

        vm.onGuardar()
        assertEquals(sinConexion.mensaje, vm.uiState.value.errorGeneral)
        assertTrue(vm.uiState.value.errorReintentable)
        assertFalse(vm.uiState.value.guardado)
        assertEquals("7:00 a.m.", repo.listaCitas.value.single().cita.hora) // nada cambió

        repo.errorEscritura = null
        vm.onReintentar()
        assertTrue(vm.uiState.value.guardado)
        assertEquals("8:00 a.m.", repo.listaCitas.value.single().cita.hora)
    }

    // --- Detalle de la cita ---

    @Test
    fun detalleConErrorDeRedAvisaConReintentarYReintentarRepiteLaMismaAccion() = runTest {
        repo.listaCitas.value = listOf(citaDeEjemplo(1, fecha = lunes))
        val vm = CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 1L)))
        mantener(vm.uiState)
        repo.errorEscritura = sinConexion

        vm.onPedirAccion(AccionCita.CANCELAR)
        vm.onConfirmarAccion()

        assertEquals(sinConexion.mensaje, vm.uiState.value.mensaje)
        assertTrue(vm.uiState.value.mensajeReintentable)
        assertFalse(vm.uiState.value.procesando)
        assertEquals(EstadoCita.PROGRAMADA, vm.uiState.value.cita!!.cita.estado)

        vm.onMensajeMostrado() // el Snackbar ya se mostró; «Reintentar» sigue funcionando
        repo.errorEscritura = null
        vm.onReintentar()

        assertEquals(EstadoCita.CANCELADA, vm.uiState.value.cita!!.cita.estado)
        assertEquals("Cita cancelada", vm.uiState.value.mensaje)
        assertFalse(vm.uiState.value.mensajeReintentable)
    }

    @Test
    fun detalleEliminarConErrorNoVuelveAtrasYConExitoSi() = runTest {
        repo.listaCitas.value = listOf(citaDeEjemplo(1, fecha = lunes))
        val vm = CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 1L)))
        mantener(vm.uiState)
        repo.errorEscritura = Resultado.Error("El servidor respondió 500.", reintentable = true)

        vm.onPedirAccion(AccionCita.ELIMINAR)
        vm.onConfirmarAccion()
        assertFalse(vm.uiState.value.eliminada)
        assertEquals("El servidor respondió 500.", vm.uiState.value.mensaje)
        assertEquals(1, repo.listaCitas.value.size)

        repo.errorEscritura = null
        vm.onReintentar()
        assertTrue(vm.uiState.value.eliminada)
        assertNull(vm.uiState.value.mensaje) // se cierra la pantalla: no hay aviso que mostrar
        assertTrue(repo.listaCitas.value.isEmpty())
    }

    @Test
    fun detalleExponeLaFotoDeLaCitaYUnErrorNoReintentableNoDejaAccionParaRepetir() = runTest {
        val sinFoto = citaDeEjemplo(1, fecha = lunes)
        repo.listaCitas.value = listOf(sinFoto)
        val vm = CitaDetalleViewModel(repo, SavedStateHandle(mapOf("id" to 1L)))
        mantener(vm.uiState)
        assertNull(vm.uiState.value.foto)

        repo.listaCitas.value = listOf(sinFoto.copy(cita = sinFoto.cita.copy(fotoOrden = "ordenes/1_VL-4821_1.jpg")))
        assertEquals("ordenes/1_VL-4821_1.jpg", vm.uiState.value.foto!!.path.replace('\\', '/'))

        repo.errorEscritura = Resultado.Error("Solo se puede cambiar el estado de citas programadas.")
        vm.onPedirAccion(AccionCita.COMPLETAR)
        vm.onConfirmarAccion()
        assertFalse(vm.uiState.value.mensajeReintentable)
        val estadoAntes = vm.uiState.value
        vm.onReintentar() // no hay nada que reintentar
        assertEquals(estadoAntes, vm.uiState.value)
    }

    // --- Información del examen (MedlinePlus) ---

    private fun infoVm(id: Long = 1) = ExamenInfoViewModel(repo, SavedStateHandle(mapOf("id" to id)))

    @Test
    fun examenInfoPasaPorCargandoYTerminaConDatos() = runTest {
        val puerta = CompletableDeferred<Unit>()
        repo.puertaInfo = puerta
        repo.infoForzada = InfoExterna.ConDatos(listOf(EntradaInfo("Hemograma", "Mide las células de la sangre.", "https://medlineplus.gov/x")))

        val vm = infoVm()
        assertEquals("Cuadro hemático", vm.uiState.value.examen!!.nombre)
        assertTrue("mientras responde MedlinePlus: cargando", vm.uiState.value.consultando)
        assertNull(vm.uiState.value.info)

        puerta.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.consultando)
        assertEquals("Hemograma", (vm.uiState.value.info as InfoExterna.ConDatos).entradas.single().titulo)
        assertEquals(listOf(1), repo.examenesConsultados)
    }

    @Test
    fun examenInfoVacioYErrorConReintentar() = runTest {
        repo.infoForzada = InfoExterna.SinDatos("Este examen no tiene un código LOINC asociado.")
        val vacio = infoVm(5)
        assertTrue(vacio.uiState.value.info is InfoExterna.SinDatos)
        vacio.onReintentar() // un «sin datos» no es un error: no se vuelve a consultar
        assertEquals(1, repo.examenesConsultados.size)

        repo.examenesConsultados.clear()
        repo.infoForzada = InfoExterna.Error("Sin conexión. Revisa tu internet y vuelve a intentar.", reintentable = true)
        val vm = infoVm(2)
        assertEquals(repo.infoForzada, vm.uiState.value.info)

        repo.infoForzada = InfoExterna.ConDatos(listOf(EntradaInfo("Glucosa", "Azúcar en la sangre.", null)))
        vm.onReintentar()
        assertTrue(vm.uiState.value.info is InfoExterna.ConDatos)
        assertEquals(listOf(2, 2), repo.examenesConsultados)
    }

    @Test
    fun examenInfoDeUnIdInexistenteEsNoEncontrado() = runTest {
        val vm = infoVm(999)
        assertTrue(vm.uiState.value.noEncontrado)
        assertTrue(repo.examenesConsultados.isEmpty())
    }

    // --- Foto de la orden ---

    private fun fotoVm(luz: LuzAmbiente = LuzFalsa(), handle: SavedStateHandle = SavedStateHandle(mapOf("id" to 1L))): FotoOrdenViewModel {
        repo.listaCitas.value = listOf(citaDeEjemplo(1, fecha = lunes))
        return FotoOrdenViewModel(repo, luz, handle)
    }

    @Test
    fun fotoOrdenFlujoCompletoPermisoCamaraYGuardado() = runTest {
        val vm = fotoVm()
        mantener(vm.uiState)
        assertEquals("VL-4821", vm.uiState.value.codigoCita)

        vm.onResultadoPermiso(concedido = true) // ya hay permiso: se prepara el archivo y se publica el URI
        val uri = vm.uiState.value.uriParaCamara
        assertEquals("content://fake/ordenes/1.jpg", uri)
        vm.onCamaraLanzada()
        assertNull("un solo uso: al rotar no se vuelve a lanzar la cámara", vm.uiState.value.uriParaCamara)

        vm.onResultadoCamara(exito = true)

        assertEquals(1L to "ordenes/1_VL-1_1.jpg", repo.fotoConfirmada)
        assertEquals("Foto de la orden guardada", vm.uiState.value.mensaje)
        assertFalse(vm.uiState.value.guardando)
        vm.onMensajeMostrado()
        assertNull(vm.uiState.value.mensaje)
    }

    @Test
    fun fotoOrdenLaCapturaPendienteSobreviveARecrearElViewModel() = runTest {
        val handle = SavedStateHandle(mapOf("id" to 1L)) // lo que conserva el sistema entre rotación o muerte del proceso
        val primero = fotoVm(handle = handle)
        mantener(primero.uiState)
        primero.onTomarFoto()
        assertNotNull(primero.uiState.value.uriParaCamara)

        // La cámara estaba abierta: el ViewModel se recrea y recién entonces llega el resultado de la cámara.
        val segundo = FotoOrdenViewModel(repo, LuzFalsa(), handle)
        mantener(segundo.uiState)
        segundo.onResultadoCamara(exito = true)

        assertEquals(1L to "ordenes/1_VL-1_1.jpg", repo.fotoConfirmada)
        segundo.onResultadoCamara(exito = true) // un resultado repetido no confirma otra vez
        assertEquals(1, repo.capturasIniciadas)
    }

    @Test
    fun fotoOrdenCamaraCanceladaDescartaElArchivoYNoGuarda() = runTest {
        val vm = fotoVm()
        mantener(vm.uiState)
        vm.onTomarFoto()

        vm.onResultadoCamara(exito = false)

        assertEquals(listOf("ordenes/1_VL-1_1.jpg"), repo.capturasDescartadas)
        assertNull(repo.fotoConfirmada)
        assertNull(vm.uiState.value.mensaje)
    }

    @Test
    fun fotoOrdenSiNoSeGuardaDaMensajeConReintentar() = runTest {
        repo.resultadoConfirmarFoto = Resultado.Error("No se guardó la foto. Intenta de nuevo.", reintentable = true)
        val vm = fotoVm()
        mantener(vm.uiState)
        vm.onTomarFoto()

        vm.onResultadoCamara(exito = true)

        assertEquals("No se guardó la foto. Intenta de nuevo.", vm.uiState.value.mensaje)
        assertTrue(vm.uiState.value.mensajeReintentable)
    }

    @Test
    fun fotoOrdenPermisoDenegadoNoAbreLaCamaraYSeLimpiaAlConcederloEnAjustes() = runTest {
        val vm = fotoVm()
        mantener(vm.uiState)

        vm.onResultadoPermiso(concedido = false)
        assertTrue(vm.uiState.value.permisoDenegado)
        assertNull(vm.uiState.value.uriParaCamara)
        assertEquals(0, repo.capturasIniciadas)

        vm.onPermisoRevisado(concedido = false) // volvió de Ajustes sin conceder
        assertTrue(vm.uiState.value.permisoDenegado)
        vm.onPermisoRevisado(concedido = true) // concedió en Ajustes: solo se quita la explicación, no se abre la cámara
        assertFalse(vm.uiState.value.permisoDenegado)
        assertNull(vm.uiState.value.uriParaCamara)
    }

    @Test
    fun fotoOrdenUnDobleToqueNoPreparaDosArchivos() = runTest {
        val vm = fotoVm()
        mantener(vm.uiState)

        vm.onTomarFoto()
        vm.onTomarFoto()

        assertEquals(1, repo.capturasIniciadas)
    }

    @Test
    fun fotoOrdenUnToqueConLaCamaraYaLanzadaNoAbreOtraNiDescartaLaCaptura() = runTest {
        val vm = fotoVm()
        mantener(vm.uiState)

        vm.onTomarFoto()
        vm.onCamaraLanzada() // la cámara ya está abierta: uriParaCamara vuelve a null
        vm.onTomarFoto() // segundo toque tardío (visto en el emulador a ~100 ms del primero)

        assertEquals(1, repo.capturasIniciadas)
        assertNull(vm.uiState.value.uriParaCamara)
        assertTrue("no debe descartar la captura en curso", repo.capturasDescartadas.isEmpty())

        vm.onResultadoCamara(exito = true) // al volver de la cámara el botón se libera
        vm.onTomarFoto()
        assertEquals(2, repo.capturasIniciadas)
    }

    @Test
    fun fotoOrdenTrasMorirElProcesoConLaCamaraAbiertaSePuedeTomarOtraFoto() = runTest {
        val handle = SavedStateHandle(mapOf("id" to 1L))
        val primero = fotoVm(handle = handle)
        mantener(primero.uiState)
        primero.onTomarFoto()
        primero.onCamaraLanzada()

        // Proceso muerto: el ViewModel nuevo no recuerda la cámara abierta, pero el handle conserva la captura pendiente.
        val segundo = FotoOrdenViewModel(repo, LuzFalsa(), handle)
        mantener(segundo.uiState)
        segundo.onTomarFoto()

        assertEquals(2, repo.capturasIniciadas)
        assertEquals(listOf("ordenes/1_VL-1_1.jpg"), repo.capturasDescartadas) // la pendiente vieja se limpia, no queda huérfana
    }

    @Test
    fun fotoOrdenAvisaPocaLuzYSensorNoDisponible() = runTest {
        val luz = LuzFalsa()
        val vm = fotoVm(luz)
        mantener(vm.uiState)
        assertTrue(vm.uiState.value.sensorDisponible)
        assertFalse(vm.uiState.value.pocaLuz) // aún sin medida

        luz.flujo.value = LecturaLuz.Lux(30f)
        assertTrue(vm.uiState.value.pocaLuz)
        luz.flujo.value = LecturaLuz.Lux(600f)
        assertFalse(vm.uiState.value.pocaLuz)
        luz.flujo.value = LecturaLuz.NoDisponible
        assertFalse(vm.uiState.value.sensorDisponible)
        assertFalse(vm.uiState.value.pocaLuz) // sin sensor la pantalla sigue funcionando
    }

    @Test
    fun fotoOrdenElSensorSoloSeEscuchaMientrasLaPantallaSeVe() = runTest {
        val luz = LuzFalsa()
        val vm = fotoVm(luz)
        assertEquals("sin pantalla no hay colector del sensor", 0, luz.flujo.subscriptionCount.value)

        val pantalla = launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        assertEquals(1, luz.flujo.subscriptionCount.value)

        pantalla.cancel() // la pantalla sale de vista (o va al fondo)
        runCurrent() // sin avanzar el reloj virtual: con un plazo de gracia (p. ej. 5 s) el sensor seguiría escuchándose
        assertEquals("al dejar de verse se deja de escuchar el sensor, sin esperas", 0, luz.flujo.subscriptionCount.value)
    }
}
