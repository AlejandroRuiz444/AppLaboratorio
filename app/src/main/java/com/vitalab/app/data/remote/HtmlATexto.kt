package com.vitalab.app.data.remote

/**
 * Convierte el HTML del `summary` de MedlinePlus en texto plano para mostrarlo en pantalla:
 * los cierres de bloque (`</p>`, `<br>`, `</li>`, `</ul>`, `</h2>`...) pasan a saltos de línea, cada `<li>` a una viñeta,
 * se quita el resto de las etiquetas y se decodifican las entidades (`&amp;`, `&nbsp;`, `&#241;`, `&aacute;`...).
 * No es un parser de HTML completo (no hace falta: el resumen solo trae texto, listas y enlaces).
 */
fun htmlATextoPlano(html: String?): String {
    if (html.isNullOrBlank()) return ""
    var t = html
    t = Regex("(?is)<(script|style)[^>]*>.*?</\\1>").replace(t, "")
    t = Regex("(?i)<br\\s*/?>").replace(t, "\n")
    t = Regex("(?i)<li(\\s[^>]*)?>").replace(t, "• ")
    t = Regex("(?i)</(p|div|li|ul|ol|h[1-6]|tr|table)\\s*>").replace(t, "\n")
    t = Regex("(?i)<(p|div|ul|ol|h[1-6])[^>]*>").replace(t, "\n")
    t = Regex("<[^>]*>").replace(t, "")
    t = decodificarEntidades(t)
    return t.replace(' ', ' ')
        .lines().joinToString("\n") { it.replace(Regex("[ \\t]+"), " ").trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

private val ENTIDADES = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "aacute" to "á", "eacute" to "é", "iacute" to "í", "oacute" to "ó", "uacute" to "ú",
    "Aacute" to "Á", "Eacute" to "É", "Iacute" to "Í", "Oacute" to "Ó", "Uacute" to "Ú",
    "ntilde" to "ñ", "Ntilde" to "Ñ", "uuml" to "ü", "Uuml" to "Ü", "iquest" to "¿", "iexcl" to "¡",
    "ndash" to "–", "mdash" to "—", "laquo" to "«", "raquo" to "»", "hellip" to "…"
)

private fun decodificarEntidades(texto: String): String =
    Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);").replace(texto) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)?.let(::codigoATexto)
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let(::codigoATexto)
            else -> ENTIDADES[e]
        } ?: m.value // entidad desconocida: se deja tal cual en vez de perder texto
    }

private fun codigoATexto(codigo: Int): String? =
    if (codigo in 1..0x10FFFF) String(Character.toChars(codigo)) else null
