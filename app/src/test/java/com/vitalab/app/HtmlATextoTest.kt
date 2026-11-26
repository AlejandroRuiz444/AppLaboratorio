package com.vitalab.app

import com.vitalab.app.data.remote.htmlATextoPlano
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Limpieza del `summary` HTML de MedlinePlus: la UI muestra texto plano. */
class HtmlATextoTest {

    @Test
    fun quitaEtiquetasConservaParrafosYListasYDecodificaEntidades() {
        val html = """<p>Un <a href="https://medlineplus.gov/x" class="e">hemograma</a> mide &quot;glóbulos&quot; &amp; plaquetas.</p>""" +
            "<ul><li>Rojos</li><li>Blancos&nbsp;y m&aacute;s</li></ul><p>Fin&#33; &#x41; &iquest;Qu&eacute;?</p>"

        val texto = htmlATextoPlano(html)

        assertEquals(
            "Un hemograma mide \"glóbulos\" & plaquetas.\n\n• Rojos\n• Blancos y más\n\nFin! A ¿Qué?",
            texto
        )
        assertFalse(texto.contains("<") || texto.contains("&amp;") || texto.contains("href"))
    }

    @Test
    fun saltosDeLineaEspaciosYScriptsSeNormalizan() {
        val texto = htmlATextoPlano("<div>Uno<br/>Dos<br>  Tres   cuatro</div><script>alert(1)</script><style>p{}</style><h2>Título</h2>")
        assertEquals("Uno\nDos\nTres cuatro\n\nTítulo", texto)
    }

    @Test
    fun entradaVaciaONulaDaTextoVacioYUnaEntidadDesconocidaNoSePierde() {
        assertEquals("", htmlATextoPlano(null))
        assertEquals("", htmlATextoPlano("  <p></p> "))
        assertTrue(htmlATextoPlano("5 &zzz; 6").contains("&zzz;")) // mejor mostrarla que borrar texto
        assertEquals("a < b", htmlATextoPlano("a &lt; b")) // un &lt; decodificado NO se vuelve a tratar como etiqueta
    }
}
