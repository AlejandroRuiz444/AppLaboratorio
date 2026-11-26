package com.vitalab.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.data.Categoria
import com.vitalab.app.data.Examen
import com.vitalab.app.data.remote.MENSAJE_SIN_CONEXION
import com.vitalab.app.data.repository.InfoExterna
import com.vitalab.app.data.repository.Resultado
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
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
import java.io.File

/** API externa (MedlinePlus) y foto de la orden médica, a través del repositorio. */
@RunWith(RobolectricTestRunner::class)
class InfoYFotoRepositorioTest {
    private val contexto: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var f: FixtureRepo

    @Before
    fun abrir() {
        f = FixtureRepo(contexto)
    }

    @After
    fun cerrar() = f.cerrar()

    private fun respuesta(cuerpo: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(cuerpo)

    // --- MedlinePlus ---

    @Test
    fun infoDeUnExamenConLoincPideElCodigoCorrectoYDevuelveElTextoSinHtml() = runBlocking {
        f.servidor.medline = respuesta(
            """{"feed":{"entry":[{"title":{"_value":"Hemograma completo"},
               "summary":{"_value":"<p>El <a href=\"x\">hemograma</a> mide &quot;células&quot; &amp; plaquetas.</p><ul><li>Rojos</li><li>Blancos</li></ul>"},
               "link":[{"href":"https://medlineplus.gov/spanish/ency/article/003642.htm"}]}]}}"""
        )

        val info = f.repo.infoExternaExamen(1) // cuadro hemático: LOINC 58410-2

        val url = f.servidor.servidor.takeRequest().requestUrl!!
        assertEquals("2.16.840.1.113883.6.1", url.queryParameter("mainSearchCriteria.v.cs"))
        assertEquals("58410-2", url.queryParameter("mainSearchCriteria.v.c"))
        assertEquals("es", url.queryParameter("informationRecipient.languageCode.c"))
        assertEquals("application/json", url.queryParameter("knowledgeResponseType"))
        val entrada = (info as InfoExterna.ConDatos).entradas.single()
        assertEquals("Hemograma completo", entrada.titulo)
        assertEquals("El hemograma mide \"células\" & plaquetas.\n\n• Rojos\n• Blancos", entrada.resumen)
        assertEquals("https://medlineplus.gov/spanish/ency/article/003642.htm", entrada.enlace)
    }

    @Test
    fun unExamenSinLoincEsSinDatosYNoSaleALaRed() = runBlocking {
        val id = f.repo.guardarExamen(Examen(nombre = "Ferritina", categoria = Categoria.QUIMICA, precio = 35_000,
            descripcion = "Reserva de hierro.", muestra = "Sangre", ayunoHoras = 8, horasEntrega = 24)) // loinc = null

        val info = f.repo.infoExternaExamen(id)

        assertTrue(info is InfoExterna.SinDatos)
        assertTrue((info as InfoExterna.SinDatos).motivo.contains("LOINC"))
        assertEquals(0, f.servidor.peticiones.size)
        // Editar un examen desde el formulario del catálogo no debe borrarle el LOINC (el ViewModel lo conserva).
        assertEquals("1558-6", f.repo.obtenerExamen(2)!!.loinc)
    }

    @Test
    fun unCodigoQueMedlinePlusNoConoceEsSinDatosNoUnError() = runBlocking {
        f.servidor.medline = respuesta("""{"feed":{"entry":[]}}""")
        assertTrue(f.repo.infoExternaExamen(1) is InfoExterna.SinDatos)
        f.servidor.medline = respuesta("""{"feed":{}}""") // sin la clave entry
        assertTrue(f.repo.infoExternaExamen(1) is InfoExterna.SinDatos)
        f.servidor.medline = respuesta("""{}""") // sin feed
        assertTrue(f.repo.infoExternaExamen(1) is InfoExterna.SinDatos)
        f.servidor.medline = respuesta("""{"feed":{"entry":[{"title":{"_value":"Solo título"}}]}}""") // ficha sin resumen: nada que mostrar
        assertTrue(f.repo.infoExternaExamen(1) is InfoExterna.SinDatos)
    }

    @Test
    fun erroresDeMedlinePlusSeTraducenYSeMarcanReintentables() = runBlocking {
        f.servidor.fallar = true
        assertEquals(InfoExterna.Error("El servidor respondió 500.", reintentable = true), f.repo.infoExternaExamen(1))

        f.servidor.fallar = false
        f.servidor.medline = respuesta("no es json {{{")
        val raro = f.repo.infoExternaExamen(1) as InfoExterna.Error
        assertEquals("Respuesta inesperada del servidor.", raro.mensaje)
        assertFalse(raro.reintentable)

        f.cerrarRed()
        assertEquals(InfoExterna.Error(MENSAJE_SIN_CONEXION, reintentable = true), f.repo.infoExternaExamen(1))
    }

    // --- Foto de la orden ---

    private suspend fun tomarFoto(citaId: Long, contenido: ByteArray?): Pair<String, Resultado<Unit>> {
        val captura = (f.repo.iniciarCapturaFoto(citaId) as Resultado.Exito).valor
        assertTrue(captura.uri.startsWith("content://${contexto.packageName}.fileprovider/"))
        contenido?.let { f.fotos.archivo(captura.ruta)!!.writeBytes(it) } // lo que haría la cámara
        return captura.ruta to f.repo.confirmarCapturaFoto(citaId, captura.ruta)
    }

    @Test
    fun laFotoQuedaAsociadaALaCitaYSeRecuperaConUnAlmacenamientoNuevo() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())
        val bytes = byteArrayOf(0x42, 0x43, 0x44)

        val (ruta, r) = tomarFoto(cita.cita.id, bytes)

        assertTrue(r is Resultado.Exito)
        val guardada = f.repo.cita(cita.cita.id).first()!!.cita.fotoOrden
        assertEquals(ruta, guardada)
        assertTrue("ruta relativa y con el usuario y el código de la cita", guardada!!.startsWith("ordenes/1_${cita.cita.codigo}_"))
        // "Reiniciar": un FotoStorage nuevo (otro proceso) encuentra el mismo archivo con el mismo contenido.
        assertEquals(bytes.toList(), fotoStoragePrueba(contexto).archivo(guardada)!!.readBytes().toList())
        assertEquals(File(contexto.filesDir, guardada).canonicalPath, f.repo.archivoFoto(guardada)!!.canonicalPath)
    }

    @Test
    fun volverAFotografiarReemplazaYBorraLaAnteriorYCancelarLaCamaraNoTocaNada() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())
        val (primera, _) = tomarFoto(cita.cita.id, byteArrayOf(1))

        // Cámara cancelada: el archivo preparado se descarta y la foto anterior sigue ahí.
        val cancelada = (f.repo.iniciarCapturaFoto(cita.cita.id) as Resultado.Exito).valor
        f.repo.descartarCapturaFoto(cancelada.ruta)
        assertNull(f.fotos.archivo(cancelada.ruta))
        assertEquals(primera, f.repo.cita(cita.cita.id).first()!!.cita.fotoOrden)
        assertNotNull(f.fotos.archivo(primera))

        // Foto nueva confirmada: cambia la ruta (la pantalla se entera) y la vieja se borra del disco.
        val (tercera, r) = tomarFoto(cita.cita.id, byteArrayOf(3))
        assertTrue(r is Resultado.Exito)
        assertTrue(primera != tercera)
        assertEquals(tercera, f.repo.cita(cita.cita.id).first()!!.cita.fotoOrden)
        assertNull(f.fotos.archivo(primera))
        assertEquals(1, File(contexto.filesDir, "ordenes").listFiles()!!.size)
    }

    @Test
    fun unaCapturaSinContenidoSeRechazaYNoCambiaLaCita() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())

        val (ruta, r) = tomarFoto(cita.cita.id, contenido = null) // la cámara no escribió nada

        assertTrue(r is Resultado.Error && r.reintentable)
        assertNull(f.repo.cita(cita.cita.id).first()!!.cita.fotoOrden)
        assertNull(f.fotos.archivo(ruta))
    }

    @Test
    fun noSePuedeUsarNiBorrarUnaRutaFueraDeLaCarpetaDeFotos() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())
        val secreto = File(contexto.filesDir, "secreto.txt").apply { writeText("no me borres") }

        f.repo.descartarCapturaFoto("secreto.txt")
        f.repo.descartarCapturaFoto("ordenes/../secreto.txt")
        val confirmar = f.repo.confirmarCapturaFoto(cita.cita.id, "ordenes/../secreto.txt")

        assertTrue(secreto.exists())
        assertTrue(confirmar is Resultado.Error)
        assertNull(f.repo.cita(cita.cita.id).first()!!.cita.fotoOrden)
        assertNull(f.fotos.archivo("ordenes/../secreto.txt"))
    }

    @Test
    fun descartarNoBorraLaFotoQueUnaCitaYaTieneGuardada() = runBlocking {
        val cita = f.agendar(f.nuevoPaciente())
        val (ruta, _) = tomarFoto(cita.cita.id, byteArrayOf(7))

        f.repo.descartarCapturaFoto(ruta) // p. ej. un resultado de cámara repetido tras rotar

        assertNotNull(f.fotos.archivo(ruta))
    }
}
