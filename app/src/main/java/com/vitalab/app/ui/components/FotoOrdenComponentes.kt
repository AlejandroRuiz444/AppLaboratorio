package com.vitalab.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vitalab.app.foto.decodificarFoto
import com.vitalab.app.sensor.LecturaLuz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Lado mayor (px) de la miniatura del detalle: suficiente para 180 dp de alto sin cargar los ~12 MP de la cámara. */
private const val MAX_LADO_MINIATURA = 480

/** `material-icons-core` no trae cámara: se dibuja (silueta de cámara con lente). */
internal val IconoCamara: ImageVector by lazy {
    ImageVector.Builder("Camara", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
            // Cuerpo con el visor arriba.
            moveTo(9f, 2f); lineTo(7.17f, 4f); horizontalLineTo(4f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(12f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(16f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineTo(6f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            horizontalLineToRelative(-3.17f); lineTo(15f, 2f); close()
            // Aro de la lente (hueco) y centro (relleno), por regla par-impar.
            moveTo(12f, 7f); arcTo(5f, 5f, 0f, true, true, 12f, 17f); arcTo(5f, 5f, 0f, true, true, 12f, 7f); close()
            moveTo(12f, 8.8f); arcTo(3.2f, 3.2f, 0f, true, true, 12f, 15.2f); arcTo(3.2f, 3.2f, 0f, true, true, 12f, 8.8f); close()
        }
    }.build()
}

/** `material-icons-core` no trae un sol/luz: disco central y ocho rayos. */
internal val IconoLuz: ImageVector by lazy {
    ImageVector.Builder("Luz", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 8f); arcTo(4f, 4f, 0f, true, true, 12f, 16f); arcTo(4f, 4f, 0f, true, true, 12f, 8f); close()
        }
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
            moveTo(12f, 2.5f); verticalLineToRelative(3f)
            moveTo(12f, 18.5f); verticalLineToRelative(3f)
            moveTo(2.5f, 12f); horizontalLineToRelative(3f)
            moveTo(18.5f, 12f); horizontalLineToRelative(3f)
            moveTo(5.3f, 5.3f); lineToRelative(2.1f, 2.1f)
            moveTo(16.6f, 16.6f); lineToRelative(2.1f, 2.1f)
            moveTo(5.3f, 18.7f); lineToRelative(2.1f, -2.1f)
            moveTo(16.6f, 7.4f); lineToRelative(2.1f, -2.1f)
        }
    }.build()
}

/** Lo que se ve de una foto del disco. Se decodifica reducida y FUERA del hilo principal ([rememberFotoCargada]). */
internal sealed interface FotoCargada {
    /** La cita no tiene foto (o su archivo ya no existe). */
    data object SinFoto : FotoCargada

    /** Decodificando en segundo plano. */
    data object Cargando : FotoCargada

    /** El archivo existe pero no se pudo leer (dañado, sin memoria): la pantalla lo dice y deja volver a tomarla. */
    data object Ilegible : FotoCargada

    data class Lista(val imagen: ImageBitmap) : FotoCargada
}

/**
 * Decodifica `foto` (reducida a `maxLado` px) en `Dispatchers.IO`. Si `foto` cambia (foto nueva = ruta nueva) se vuelve a
 * decodificar, y mientras tanto sigue visible la anterior. Ninguna falla de lectura tumba la pantalla: queda en [FotoCargada.Ilegible].
 */
@Composable
internal fun rememberFotoCargada(foto: File?, maxLado: Int): State<FotoCargada> =
    produceState<FotoCargada>(if (foto == null) FotoCargada.SinFoto else FotoCargada.Cargando, foto, maxLado) {
        value = if (foto == null) {
            FotoCargada.SinFoto
        } else {
            val imagen = withContext(Dispatchers.IO) { runCatching { decodificarFoto(foto, maxLado)?.asImageBitmap() }.getOrNull() }
            if (imagen != null) FotoCargada.Lista(imagen) else FotoCargada.Ilegible
        }
    }

/**
 * Sección «Foto de la orden médica» del detalle de una cita.
 * - `foto`: archivo leído del disco (`CitaDetalleUiState.foto`), o null si la cita aún no tiene foto;
 * - `onAbrirFoto`: abre la pantalla de la foto (`Rutas.citaFoto(id)`), donde se toma o se vuelve a tomar.
 * Con foto muestra una miniatura decodificada en segundo plano (no carga el hilo principal); sin foto, el aviso y la acción de agregarla.
 */
@Composable
fun FotoOrdenSeccion(foto: File?, onAbrirFoto: () -> Unit, modifier: Modifier = Modifier) {
    val cargada by rememberFotoCargada(foto, MAX_LADO_MINIATURA)
    FotoOrdenSeccionContenido(cargada, onAbrirFoto, modifier)
}

@Composable
internal fun FotoOrdenSeccionContenido(foto: FotoCargada, onAbrirFoto: () -> Unit, modifier: Modifier = Modifier) {
    val hayFoto = foto != FotoCargada.SinFoto
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Foto de la orden médica", style = MaterialTheme.typography.titleMedium)
            if (hayFoto) {
                MiniaturaOrden(foto, onAbrirFoto)
                Text(
                    "Hay una foto guardada de la orden.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onAbrirFoto) { Text("Ver o cambiar la foto") }
            } else {
                Text(
                    "Aún no hay foto de la orden.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = onAbrirFoto) {
                    Icon(IconoCamara, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Fotografiar la orden")
                }
            }
        }
    }
}

@Composable
private fun MiniaturaOrden(foto: FotoCargada, onAbrirFoto: () -> Unit) {
    // Alto fijo: la tarjeta no salta cuando termina de decodificarse la imagen.
    Box(
        Modifier.fillMaxWidth().height(180.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center
    ) {
        when (foto) {
            is FotoCargada.Lista -> Image(
                bitmap = foto.imagen,
                contentDescription = "Miniatura de la foto de la orden médica",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().height(180.dp).clickable(onClickLabel = "Ver o cambiar la foto", role = Role.Button, onClick = onAbrirFoto)
            )
            FotoCargada.Ilegible -> Text(
                "No se pudo mostrar la foto.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp)
            )
            else -> CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = "Cargando la foto" }, strokeWidth = 3.dp)
        }
    }
}

/** Foto de la orden a tamaño de pantalla (con su estado: cargando, ilegible, sin foto). */
@Composable
internal fun FotoOrdenVista(foto: FotoCargada, codigoCita: String, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    when (foto) {
        is FotoCargada.Lista -> Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = c.surfaceContainer) {
            Image(
                bitmap = foto.imagen,
                contentDescription = if (codigoCita.isNotEmpty()) "Foto de la orden médica de la cita $codigoCita" else "Foto de la orden médica",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp)
            )
        }
        FotoCargada.Cargando -> MarcoVacio(modifier) {
            CircularProgressIndicator(Modifier.semantics { contentDescription = "Cargando la foto" })
        }
        FotoCargada.Ilegible -> MarcoVacio(modifier) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = c.tertiary, modifier = Modifier.size(40.dp))
            Text("No se pudo mostrar la foto guardada.", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                "Puedes volver a tomarla con el botón de abajo.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        FotoCargada.SinFoto -> MarcoVacio(modifier) {
            Icon(IconoCamara, contentDescription = null, tint = c.primary, modifier = Modifier.size(48.dp))
            Text("Aún no hay foto de la orden", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                "Toma la foto de frente y con buena luz para que se lea bien.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun MarcoVacio(modifier: Modifier, contenido: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().heightIn(min = 220.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
    ) { contenido() }
}

private data class AspectoLuz(val icono: ImageVector, val fondo: Color, val contenido: Color, val texto: String, val detalle: String? = null)

/**
 * Aviso en tiempo real según el sensor de luz: es una recomendación, no bloquea la cámara.
 * El estado se dice con texto e ícono, no solo con color.
 */
@Composable
internal fun AvisoLuz(luz: LecturaLuz, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val aspecto = when (luz) {
        LecturaLuz.Esperando -> AspectoLuz(IconoLuz, c.surfaceContainer, c.onSurfaceVariant, "Midiendo luz…")
        LecturaLuz.NoDisponible -> AspectoLuz(
            Icons.Filled.Info, c.secondaryContainer, c.onSecondaryContainer,
            "Este teléfono no tiene sensor de luz: puedes tomar la foto igual"
        )
        is LecturaLuz.Lux ->
            if (luz.pocaLuz) AspectoLuz(
                Icons.Filled.Warning, c.tertiaryContainer, c.onTertiaryContainer,
                "Poca luz (${luz.valor.roundToInt()} lux): acércate a una ventana o enciende una luz"
            ) else AspectoLuz(
                Icons.Filled.CheckCircle, c.primaryContainer, c.onPrimaryContainer,
                "Buena iluminación", "${luz.valor.roundToInt()} lux"
            )
    }
    val fondo by animateColorAsState(aspecto.fondo, label = "fondoAvisoLuz")
    val contenido by animateColorAsState(aspecto.contenido, label = "contenidoAvisoLuz")
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = fondo, contentColor = contenido) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(aspecto.icono, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(aspecto.texto, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                aspecto.detalle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/**
 * El usuario negó el permiso de la cámara: explica para qué sirve y ofrece la salida que corresponde.
 * `bloqueado` = el sistema ya no vuelve a preguntar (se negó con «No volver a preguntar»): solo se arregla en Ajustes.
 */
@Composable
internal fun AvisoPermisoCamara(bloqueado: Boolean, onReintentar: () -> Unit, onAbrirAjustes: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = c.tertiaryContainer, contentColor = c.onTertiaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Falta el permiso de la cámara", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "Necesitamos la cámara para fotografiar tu orden médica. La foto se guarda solo en este teléfono, asociada a esta cita.",
                style = MaterialTheme.typography.bodyMedium
            )
            val colores = ButtonDefaults.buttonColors(containerColor = c.tertiary, contentColor = c.onTertiary)
            if (bloqueado) {
                Text(
                    "Bloqueaste el permiso: actívalo en los ajustes de la app (Permisos > Cámara) y vuelve.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(onClick = onAbrirAjustes, colors = colores, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Abrir ajustes")
                }
            } else {
                Button(onClick = onReintentar, colors = colores, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Reintentar")
                }
            }
        }
    }
}
