package com.vitalab.app.ui.screens.login

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vitalab.app.R
import com.vitalab.app.ui.components.CabeceraMarca
import com.vitalab.app.ui.components.CampoValidado
import com.vitalab.app.ui.theme.VitaLabTheme
import com.vitalab.app.viewmodel.LoginUiState
import com.vitalab.app.viewmodel.LoginViewModel

/**
 * Inicio de sesión. No recibe callbacks: al ingresar la sesión queda guardada y `LabRoot` cambia solo a la app
 * (observa `SesionManager.usuarioActivo`). El estado (lo escrito, errores, «ingresando») vive en el ViewModel de la Activity,
 * así que sobrevive a la rotación. Usuarios de prueba: ana / 1234 y carlos / 1234.
 */
@Composable
fun LoginScreen(viewModel: LoginViewModel) {
    val estado by viewModel.uiState.collectAsStateWithLifecycle()
    LoginContenido(
        estado,
        onUsuarioChange = viewModel::onUsuarioChange,
        onClaveChange = viewModel::onClaveChange,
        onIngresar = viewModel::onIngresar
    )
}

@Composable
internal fun LoginContenido(
    estado: LoginUiState,
    onUsuarioChange: (String) -> Unit,
    onClaveChange: (String) -> Unit,
    onIngresar: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val foco = LocalFocusManager.current
    // Solo es de la vista: sobrevive a la rotación pero no sale de aquí.
    var verClave by rememberSaveable { mutableStateOf(false) }
    val ingresar = { foco.clearFocus(); onIngresar() }

    // `Surface` fija el color del texto: la pantalla vive fuera del Scaffold de la app y sin él el texto saldría negro en modo oscuro.
    Surface(Modifier.fillMaxSize(), color = c.background, contentColor = c.onBackground) {
        Column(
            Modifier
                .fillMaxSize()
                // Barra de estado y bordes seguros arriba; el teclado reduce la zona visible y el contenido se desplaza (no se tapa el botón).
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .imePadding()
                .verticalScroll(rememberScrollState())
        ) {
            CabeceraMarca {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ic_logo), contentDescription = "Logo de VitaLab", modifier = Modifier.size(64.dp))
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text("VitaLab", style = MaterialTheme.typography.headlineMedium, color = c.onPrimary)
                        Text("Resultados confiables, atención humana", style = MaterialTheme.typography.bodySmall, color = c.onPrimary)
                    }
                }
            }

            Column(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Iniciar sesión",
                        style = MaterialTheme.typography.headlineSmall,
                        color = c.primary,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        "Entra con tu usuario para ver tus pacientes, tus citas y tu orden.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant
                    )
                }

                CampoValidado(
                    valor = estado.usuario,
                    onCambio = onUsuarioChange,
                    etiqueta = "Usuario",
                    error = estado.errorUsuario,
                    mostrarError = true,
                    icono = Icons.Filled.Person,
                    imeAction = ImeAction.Next,
                    soloLectura = estado.ingresando
                )
                CampoValidado(
                    valor = estado.clave,
                    onCambio = onClaveChange,
                    etiqueta = "Contraseña",
                    error = estado.errorClave,
                    mostrarError = true,
                    icono = Icons.Filled.Lock,
                    teclado = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    acciones = KeyboardActions(onDone = { ingresar() }),
                    transformacion = if (verClave) VisualTransformation.None else PasswordVisualTransformation(),
                    soloLectura = estado.ingresando,
                    accesorio = {
                        TextButton(
                            onClick = { verClave = !verClave },
                            modifier = Modifier.semantics { contentDescription = if (verClave) "Ocultar contraseña" else "Mostrar contraseña" }
                        ) { Text(if (verClave) "Ocultar" else "Mostrar") }
                    }
                )

                estado.errorGeneral?.let { ErrorGeneral(it) }

                Button(
                    onClick = ingresar,
                    enabled = !estado.ingresando,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                ) {
                    if (estado.ingresando) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Ingresando…")
                    } else {
                        Text("Ingresar")
                    }
                }

                // Para quien evalúa la app: no hay registro, solo estos dos usuarios.
                Text(
                    "Usuarios de prueba: ana / 1234 · carlos / 1234",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/** Error del inicio de sesión que no es de un campo (credenciales incorrectas). Se anuncia al aparecer. */
@Composable
private fun ErrorGeneral(mensaje: String) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = c.error, modifier = Modifier.size(20.dp))
        Text(mensaje, style = MaterialTheme.typography.bodyMedium, color = c.error)
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun LoginVacioPreview() {
    VitaLabTheme { LoginContenido(LoginUiState(), {}, {}, {}) }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun LoginConErroresPreview() {
    VitaLabTheme {
        LoginContenido(
            LoginUiState(usuario = "ana", clave = "12", errorGeneral = "Usuario o contraseña incorrectos.", intentado = true),
            {}, {}, {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun LoginIngresandoPreview() {
    VitaLabTheme { LoginContenido(LoginUiState(usuario = "carlos", clave = "1234", ingresando = true), {}, {}, {}) }
}
