package com.vitalab.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vitalab.app.data.Examen
import com.vitalab.app.data.catalogoExamenes
import com.vitalab.app.data.repository.EntradaInfo
import com.vitalab.app.data.repository.InfoExterna
import com.vitalab.app.ui.components.EncabezadoConVolver
import com.vitalab.app.ui.components.Etiqueta
import com.vitalab.app.ui.components.EstadoMensaje
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.ExamenInfoUiState
import com.vitalab.app.viewmodel.ExamenInfoViewModel
import kotlinx.coroutines.launch

/** Crédito de la fuente: se muestra siempre, en cualquier estado de la pantalla. */
internal const val CREDITO_MEDLINEPLUS = "Fuente: MedlinePlus (NIH)"
internal const val AVISO_SIN_NAVEGADOR = "No hay ninguna app (como un navegador) que pueda abrir este enlace."

/**
 * «¿Qué mide este examen?» con la información de MedlinePlus (2.ª API, solo lectura). El id del examen llega por la ruta
 * `Rutas.EXAMEN_INFO` al ViewModel. Estados: cargando, con datos, sin datos (no es un error) y error con «Reintentar» solo si procede.
 */
@Composable
fun ExamenInfoScreen(viewModel: ExamenInfoViewModel, onVolver: () -> Unit) {
    val estado by viewModel.uiState.collectAsStateWithLifecycle()
    val contexto = LocalContext.current
    ExamenInfoContenido(estado, onVolver, onReintentar = viewModel::onReintentar, abrirEnlace = { abrirEnlace(contexto, it) })
}

/** Abre `url` en el navegador. `false` si no hay ninguna app que pueda (no se usa `resolveActivity`: la visibilidad de paquetes lo falsearía). */
internal fun abrirEnlace(contexto: Context, url: String): Boolean = try {
    contexto.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    true
} catch (_: ActivityNotFoundException) {
    false
}

/** El enlace viene de un servidor externo: solo se abre si es web (http/https), nunca otros esquemas. */
internal fun enlaceSeguro(enlace: String?): String? =
    enlace?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }

@Composable
internal fun ExamenInfoContenido(
    estado: ExamenInfoUiState,
    onVolver: () -> Unit,
    onReintentar: () -> Unit,
    abrirEnlace: (String) -> Boolean
) {
    val c = MaterialTheme.colorScheme
    val snackbar = remember { SnackbarHostState() }
    val alcance = rememberCoroutineScope()
    val info = estado.info
    val examen = estado.examen

    Column(Modifier.fillMaxSize()) {
        EncabezadoConVolver(examen?.nombre ?: "Información del examen", CREDITO_MEDLINEPLUS, onVolver)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (examen != null) ExamenConsultado(examen)
            when {
                estado.noEncontrado -> EstadoMensaje(Icons.Filled.Info, "No encontramos este examen.", textoBoton = "Volver", onClick = onVolver)
                estado.cargando || info == null -> Consultando()
                info is InfoExterna.ConDatos -> info.entradas.forEach { entrada ->
                    FichaMedlinePlus(entrada) { url ->
                        alcance.launch { if (!abrirEnlace(url)) snackbar.showSnackbar(AVISO_SIN_NAVEGADOR) }
                    }
                }
                info is InfoExterna.SinDatos -> EstadoMensaje(Icons.Filled.Info, info.motivo)
                info is InfoExterna.Error -> EstadoMensaje(
                    Icons.Filled.Warning, info.mensaje, colorIcono = c.error,
                    textoBoton = if (info.reintentable) "Reintentar" else null, onClick = onReintentar
                )
            }
        }
        SnackbarHost(snackbar)
    }
}

/** Qué examen se consulta: categoría, el código LOINC con el que se pregunta a MedlinePlus y la descripción del catálogo de VitaLab. */
@Composable
private fun ExamenConsultado(examen: Examen) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Etiqueta(examen.categoria.etiqueta)
            examen.loinc?.let { Etiqueta("LOINC $it") }
        }
        Text(examen.descripcion, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Consultando() {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 24.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
        Spacer(Modifier.width(12.dp))
        Text("Consultando MedlinePlus…", style = MaterialTheme.typography.bodyLarge)
    }
}

/** Una ficha de MedlinePlus: título, resumen en texto plano y el enlace a la ficha completa. */
@Composable
private fun FichaMedlinePlus(entrada: EntradaInfo, onAbrirEnlace: (String) -> Unit) {
    val enlace = enlaceSeguro(entrada.enlace)
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(entrada.titulo, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(entrada.resumen, style = MaterialTheme.typography.bodyMedium)
            if (enlace != null) {
                OutlinedButton(
                    onClick = { onAbrirEnlace(enlace) },
                    modifier = Modifier.semantics { contentDescription = "Ver en MedlinePlus: ${entrada.titulo}" }
                ) {
                    Text("Ver en MedlinePlus")
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

private val examenDeMuestra = catalogoExamenes[1]

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun ExamenInfoDatosPreview() {
    VitaLabTheme {
        ExamenInfoContenido(
            ExamenInfoUiState(
                cargando = false, examen = examenDeMuestra,
                info = InfoExterna.ConDatos(
                    listOf(
                        EntradaInfo(
                            "Prueba de glucosa en la sangre",
                            "La glucosa es un tipo de azúcar. Es la principal fuente de energía del cuerpo.\n• Se mide en una muestra de sangre.\n• Puede pedirse en ayunas.",
                            "https://medlineplus.gov/spanish/ency/article/003482.htm"
                        )
                    )
                )
            ),
            onVolver = {}, onReintentar = {}, abrirEnlace = { true }
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ExamenInfoCargandoPreview() {
    VitaLabTheme {
        ExamenInfoContenido(ExamenInfoUiState(cargando = false, examen = examenDeMuestra), {}, {}, { true })
    }
}

@Preview(showBackground = true)
@Composable
private fun ExamenInfoSinDatosPreview() {
    VitaLabTheme {
        ExamenInfoContenido(
            ExamenInfoUiState(cargando = false, examen = examenDeMuestra, info = InfoExterna.SinDatos("MedlinePlus no tiene información para este examen.")),
            {}, {}, { true }
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ExamenInfoErrorPreview() {
    VitaLabTheme {
        ExamenInfoContenido(
            ExamenInfoUiState(
                cargando = false, examen = examenDeMuestra,
                info = InfoExterna.Error("Sin conexión. Revisa tu internet y vuelve a intentar.", reintentable = true)
            ),
            {}, {}, { true }
        )
    }
}
