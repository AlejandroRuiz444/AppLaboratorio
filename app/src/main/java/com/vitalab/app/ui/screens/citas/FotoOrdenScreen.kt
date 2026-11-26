package com.vitalab.app.ui.screens.citas

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vitalab.app.sensor.LecturaLuz
import com.vitalab.app.ui.components.AvisoLuz
import com.vitalab.app.ui.components.AvisoPermisoCamara
import com.vitalab.app.ui.components.EncabezadoConVolver
import com.vitalab.app.ui.components.EstadoVacio
import com.vitalab.app.ui.components.FotoCargada
import com.vitalab.app.ui.components.FotoOrdenVista
import com.vitalab.app.ui.components.IconoCamara
import com.vitalab.app.ui.components.rememberFotoCargada
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.FotoOrdenUiState
import com.vitalab.app.viewmodel.FotoOrdenViewModel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Fotografiar (o ver) la orden médica de una cita, con aviso de luz ambiente. El id de la cita llega por la ruta al ViewModel.
 *
 * Flujo (la lógica vive en [FotoOrdenViewModel]; aquí solo se conectan los lanzadores del sistema):
 * 1. «Tomar foto»: con permiso CAMERA -> `onTomarFoto()`; sin él se pide y el resultado va a `onResultadoPermiso`.
 * 2. El ViewModel publica `uriParaCamara` (un solo uso): se lanza `TakePicture` y enseguida `onCamaraLanzada()`.
 * 3. El resultado de la cámara va a `onResultadoCamara`. La captura pendiente vive en el ViewModel, no aquí: sobrevive a la rotación.
 */
@Composable
fun FotoOrdenScreen(viewModel: FotoOrdenViewModel, onVolver: () -> Unit) {
    val estado by viewModel.uiState.collectAsStateWithLifecycle()
    val contexto = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val alcance = rememberCoroutineScope()
    // El sistema ya no pregunta (se negó con «No volver a preguntar»): solo se arregla en Ajustes. Sobrevive a la rotación.
    var permisoBloqueado by rememberSaveable { mutableStateOf(false) }

    val tomarFoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { exito -> viewModel.onResultadoCamara(exito) }
    val pedirPermiso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { concedido ->
        // Sin permiso y sin explicación posible = el sistema ya no volverá a preguntar.
        permisoBloqueado = !concedido && !contexto.puedeExplicarPermiso()
        viewModel.onResultadoPermiso(concedido)
    }

    val iniciarCaptura: () -> Unit = {
        snackbar.currentSnackbarData?.dismiss() // un error anterior ya no aplica: se está reintentando
        if (contexto.tienePermisoCamara()) viewModel.onTomarFoto() else pedirPermiso.launch(Manifest.permission.CAMERA)
    }
    val abrirAjustes: () -> Unit = {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", contexto.packageName, null))
        try {
            contexto.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            alcance.launch { snackbar.showSnackbar("No se pudieron abrir los ajustes. Ábrelos desde el teléfono y permite la cámara a la app.") }
        }
    }

    // Al volver a primer plano (p. ej. desde Ajustes) se revisa el permiso: si ya está concedido desaparece la explicación.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val concedido = contexto.tienePermisoCamara()
        if (concedido) permisoBloqueado = false
        viewModel.onPermisoRevisado(concedido)
    }

    // El ViewModel preparó el archivo: se abre la cámara una sola vez.
    val uri = estado.uriParaCamara
    LaunchedEffect(uri) {
        if (uri == null) return@LaunchedEffect
        try {
            tomarFoto.launch(Uri.parse(uri))
            viewModel.onCamaraLanzada()
        } catch (_: ActivityNotFoundException) {
            viewModel.onResultadoCamara(false) // no hubo cámara: se descarta el archivo vacío
            alcance.launch { snackbar.showSnackbar("Este teléfono no tiene una app de cámara, así que no se puede tomar la foto.") }
        } catch (_: SecurityException) {
            viewModel.onResultadoCamara(false)
            alcance.launch { snackbar.showSnackbar("No se pudo abrir la cámara. Revisa el permiso de la cámara e inténtalo de nuevo.") }
        }
    }

    // Aviso de una sola vez. Un error que se arregla reintentando queda hasta que el usuario lo atienda; se limpia al terminar de mostrarse.
    LaunchedEffect(estado.mensaje) {
        val mensaje = estado.mensaje ?: return@LaunchedEffect
        val conReintento = estado.mensajeReintentable
        val resultado = snackbar.showSnackbar(
            message = mensaje,
            actionLabel = if (conReintento) "Reintentar" else null,
            withDismissAction = conReintento,
            duration = if (conReintento) SnackbarDuration.Indefinite else SnackbarDuration.Short
        )
        viewModel.onMensajeMostrado()
        if (resultado == SnackbarResult.ActionPerformed) iniciarCaptura()
    }

    val foto by rememberFotoCargada(estado.foto, MAX_LADO_FOTO)
    FotoOrdenContenido(
        estado = estado,
        foto = foto,
        permisoBloqueado = permisoBloqueado,
        snackbar = snackbar,
        onVolver = onVolver,
        onTomarFoto = iniciarCaptura,
        onAbrirAjustes = abrirAjustes
    )
}

/** Lado mayor (px) de la foto a pantalla completa: la orden médica debe poder leerse. */
private const val MAX_LADO_FOTO = 1280

private fun Context.tienePermisoCamara() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun Context.puedeExplicarPermiso(): Boolean {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return ActivityCompat.shouldShowRequestPermissionRationale(c, Manifest.permission.CAMERA)
        c = c.baseContext
    }
    return false
}

/** Cuerpo sin estado (previsualizable y probable): encabezado, aviso de luz, foto y el botón de la cámara siempre a mano. */
@Composable
internal fun FotoOrdenContenido(
    estado: FotoOrdenUiState,
    foto: FotoCargada,
    permisoBloqueado: Boolean,
    snackbar: SnackbarHostState,
    onVolver: () -> Unit,
    onTomarFoto: () -> Unit,
    onAbrirAjustes: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) }
    ) { relleno ->
        Column(Modifier.padding(relleno).fillMaxSize()) {
            EncabezadoConVolver(
                titulo = "Foto de la orden médica",
                subtitulo = when {
                    estado.codigoCita.isNotEmpty() -> "Cita ${estado.codigoCita}"
                    estado.cargando -> "Cargando la cita…"
                    else -> ""
                },
                onVolver = onVolver
            )
            if (estado.guardando) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                estado.noEncontrada -> EstadoVacio(
                    Icons.Filled.Info, "No encontramos esta cita. Puede que ya se haya eliminado.", "Volver a mis citas", onVolver
                )
                estado.cargando -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> CuerpoFoto(estado, foto, permisoBloqueado, onTomarFoto, onAbrirAjustes)
            }
        }
    }
}

@Composable
private fun CuerpoFoto(
    estado: FotoOrdenUiState,
    foto: FotoCargada,
    permisoBloqueado: Boolean,
    onTomarFoto: () -> Unit,
    onAbrirAjustes: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        // Lo que se ve y se lee (aviso de luz, permiso, foto) se desplaza; la acción principal queda fija abajo.
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AvisoLuz(estado.luz)
            if (estado.permisoDenegado) AvisoPermisoCamara(permisoBloqueado, onReintentar = onTomarFoto, onAbrirAjustes = onAbrirAjustes)
            FotoOrdenVista(foto, estado.codigoCita)
        }
        HorizontalDivider()
        Button(
            onClick = onTomarFoto,
            enabled = !estado.guardando, // doble toque: el ViewModel tampoco prepara dos archivos
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            if (estado.guardando) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                Spacer(Modifier.width(12.dp))
                Text("Guardando la foto…")
            } else {
                Icon(IconoCamara, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(if (estado.foto != null) "Volver a tomar" else "Tomar foto")
            }
        }
    }
}

// --- Vistas previas (sin ViewModel, sin cámara) ---

private fun fotoDeEjemplo(): FotoCargada.Lista {
    val imagen = ImageBitmap(300, 400)
    Canvas(imagen).drawRect(0f, 0f, 300f, 400f, Paint().apply { color = Color(0xFFEFE9DD) })
    return FotoCargada.Lista(imagen)
}

@Composable
private fun PrevisualizacionContenido(
    estado: FotoOrdenUiState,
    foto: FotoCargada = FotoCargada.SinFoto,
    permisoBloqueado: Boolean = false
) {
    VitaLabTheme {
        FotoOrdenContenido(estado, foto, permisoBloqueado, remember { SnackbarHostState() }, {}, {}, {})
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun SinFotoPocaLuzPreview() = PrevisualizacionContenido(
    FotoOrdenUiState(cargando = false, codigoCita = "VL-4821", luz = LecturaLuz.Lux(42f))
)

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun ConFotoBuenaLuzPreview() = PrevisualizacionContenido(
    FotoOrdenUiState(cargando = false, codigoCita = "VL-4821", luz = LecturaLuz.Lux(450f), foto = File("ordenes/1_VL-4821_1.jpg")),
    fotoDeEjemplo()
)

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun PermisoBloqueadoSinSensorPreview() = PrevisualizacionContenido(
    FotoOrdenUiState(cargando = false, codigoCita = "VL-4821", luz = LecturaLuz.NoDisponible, permisoDenegado = true),
    permisoBloqueado = true
)
