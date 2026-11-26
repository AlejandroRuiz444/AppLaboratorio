# VitaLab · Laboratorio Clínico

Aplicación móvil Android desarrollada con **Kotlin**, **Jetpack Compose**, **Room** y **Retrofit** para la asignatura *Aplicativos Móviles*.
Este es el **tercer corte (proyecto final)**: la app del primer y segundo corte evoluciona con una API propia con CRUD remoto, una segunda API de consulta, inicio de sesión con varios usuarios, un sensor físico y una cámara. Se conserva todo lo anterior (catálogo, orden con descuentos, pacientes, agendamiento, estadísticas).

## Negocio y problema

**VitaLab** es un laboratorio clínico que realiza exámenes de sangre y orina y toma muestras en sede o a domicilio.
El paciente suele llegar sin saber qué mide cada examen, cómo prepararse ni cuánto pagará, y las órdenes médicas en papel se pierden o llegan ilegibles. La app permite armar la orden, ver el valor con descuentos, entender cada examen, agendar la toma de muestra y **guardar una foto de la orden médica** junto a la cita.

## Resumen de requisitos del proyecto final

| Requisito | Cómo se cumple | Dónde probarlo |
|---|---|---|
| API propia con CRUD remoto | Recurso `citas` en **MockAPI** con Retrofit: GET, POST, PUT y DELETE | Pestaña **Citas** |
| Segunda API (consulta) | **MedlinePlus Connect** (NIH): qué mide cada examen, en español | Catálogo → **Más información** |
| Room funcional | 7 tablas; es la caché de lectura y guarda pacientes, orden, usuarios y fotos | Todas las pantallas |
| Inicio de sesión y multiusuario | 2 usuarios de prueba; los datos dependen del usuario activo | Pantalla de **login** |
| Sensor físico con propósito | **Sensor de luz**: avisa si hay poca luz antes de fotografiar la orden | Detalle de cita → **foto** |
| Cámara y foto recuperable | Foto de la orden asociada a la cita, guardada en el teléfono | Detalle de cita → **foto** |
| Robustez | Errores de red con Reintentar, anti doble envío, permisos denegados, sensor ausente | Ver más abajo |

## Usuarios de prueba

| Usuario | Clave | Nombre |
|---|---|---|
| `ana` | `1234` | Ana Torres |
| `carlos` | `1234` | Carlos Mejía |

Pacientes, citas, orden y fotos son **de cada usuario**: al cambiar de usuario no se muestra nada del anterior. El catálogo de exámenes es común. La sesión se conserva al cerrar la app y se borra con **Cerrar sesión**. No hay autenticación real ni tokens (el enunciado no lo exige).

## Las dos APIs

### 1. API propia — MockAPI (CRUD remoto completo de `citas`)
Base: `https://6b07ba9658419b87a4388c1d.mockapi.io/app/`

| Operación | Método | Endpoint | Cuándo ocurre en la app |
|---|---|---|---|
| Consultar | `GET` | `/citas?usuarioId=<id>` | Al abrir **Citas**, con **Actualizar** o al deslizar para refrescar |
| Crear | `POST` | `/citas` | Al **confirmar** una cita desde Agendar |
| Actualizar | `PUT` | `/citas/{id}` | Al **reprogramar** y al **completar o cancelar** |
| Eliminar | `DELETE` | `/citas/{id}` | Al **eliminar del historial** |

- Cada cita viaja con su paciente, fecha, hora, modalidad, desglose de costos y la lista de exámenes.
- **El servidor va primero, Room después.** Si no hay red, la operación falla con un mensaje claro y un botón **Reintentar**, y no queda nada a medias en el teléfono.
- Las lecturas siempre salen de Room, así que las listas se ven sin internet.
- Un solo envío a la vez: **Enviando…** deshabilita el botón y evita citas duplicadas.
- MockAPI responde `404 "Not found"` cuando un usuario filtrado no tiene citas; la app lo trata como lista vacía, no como error.
- La URL base está en la propiedad de Gradle `vitalab.apiBaseUrl` (por defecto, la de arriba).

### 2. API externa — MedlinePlus Connect (solo consulta)
`GET https://connect.medlineplus.gov/service` con el código **LOINC** del examen (`informationRecipient.languageCode.c=es`).
**Para qué sirve:** que el paciente entienda qué mide cada examen antes de hacérselo, con información de la Biblioteca Nacional de Medicina de EE. UU. en español. Se abre desde el catálogo con **Más información**.
- **Cargando:** indicador mientras responde.
- **Sin datos:** el examen no tiene código LOINC (por ejemplo, uno creado por el administrador) o MedlinePlus no tiene ficha: mensaje amable, sin error.
- **Error de red:** mensaje claro y **Reintentar**.
- Muestra siempre el crédito «Fuente: MedlinePlus (NIH)» y un enlace a la ficha completa.

## Sensor y cámara

**Sensor de luz (`Sensor.TYPE_LIGHT`).** Antes de fotografiar la orden médica, la pantalla mide la luz ambiente y avisa: «Poca luz (X lux): acércate a una ventana o enciende una luz» o «Buena iluminación». Es un aviso, no bloquea la cámara.
- Comprueba que el teléfono tenga el sensor; si no, lo dice y la pantalla sigue funcionando.
- El sensor solo se escucha mientras la pantalla está visible (ciclo de vida) y se libera al salir.
- El umbral de poca luz es 100 lux (`LUX_MINIMO_RECOMENDADO`).

**Cámara y foto recuperable.** En el detalle de una cita: **Fotografiar la orden** → se pide el permiso de cámara en tiempo de ejecución → se abre la cámara → la foto queda guardada en el almacenamiento interno de la app y su ruta en la cita (Room). Se vuelve a ver al reabrir la app. No se sube a la API.
- Permiso denegado: explicación y **Reintentar**; si queda bloqueado, **Abrir ajustes**.
- Sin app de cámara, o sin espacio: mensaje claro, sin cierres inesperados.
- Al eliminar la cita se borra su foto.

## Cómo probar cada requisito

1. **Login y multiusuario.** Entra como `ana`. Registra un paciente. Cierra sesión y entra como `carlos`: no ves nada de Ana. Crea algo con Carlos, vuelve a `ana` y comprueba que sigue todo lo suyo y nada de Carlos.
2. **CRUD remoto.** Como `ana`: Exámenes → agrega 3 → Mi orden → **Agendar cita** → elige paciente, fecha, hora → **Confirmar cita** (POST). En **Citas**, abre la cita → **Reprogramar** o **Marcar completada** (PUT) → **Eliminar del historial** (DELETE). El servidor se puede ver en `https://6b07ba9658419b87a4388c1d.mockapi.io/app/citas`.
3. **Segunda API.** Catálogo → **Más información** en cualquier examen. Prueba también el examen sin código (los creados con **Administrar → Nuevo examen**) y sin internet.
4. **Sin internet.** Activa el modo avión: las listas siguen visibles; al agendar o editar sale el error con **Reintentar**; al volver la red, **Reintentar** funciona.
5. **Sensor.** Detalle de cita → foto: tapa el sensor o cambia de lugar y mira cómo cambia el aviso de luz.
6. **Cámara.** Toma la foto de una cita, **cierra la app por completo** y ábrela: la foto sigue en el detalle de la cita.
7. **Persistencia.** Cierra la app y reábrela: sesión, pacientes, citas, orden y fotos siguen.

## Funcionalidades del segundo corte (se conservan)
Pacientes (CRUD), catálogo administrable con borrado lógico, orden persistente con descuentos (10 % por paquete, 15 % adulto mayor, recargo a domicilio), agendar con validaciones, historial con filtros, reprogramar, cambio de estado y estadísticas.

## Arquitectura

```
UI (Compose) → ViewModel (StateFlow) → LabRepository → Room (caché y datos locales)
                                                     ├→ CitasApi (Retrofit · MockAPI)
                                                     └→ MedlinePlusApi (Retrofit · NIH)
```

```
app/src/main/java/com/vitalab/app/
├── data/local/        entidades, DAOs, AppDatabase v2 y migración 1→2
├── data/remote/       CitasApi, MedlinePlusApi, DTO y mapeos, manejo de errores
├── data/repository/   LabRepository (interfaz) + RoomLabRepository
├── sesion/            SesionManager (usuario activo)
├── foto/              FotoStorage (archivos y FileProvider)
├── sensor/            LuzAmbiente (sensor de luz con ciclo de vida)
├── viewmodel/         un ViewModel por pantalla, con StateFlow<UiState>
├── navigation/        Rutas, LabRoot (login o app) y NavHost con barra inferior
└── ui/                pantallas y componentes Compose, tema turquesa/azul/coral
```

- La app lee siempre de Room; las escrituras de citas van primero al servidor y después a Room, en una transacción.
- Las citas del segundo corte (sin copia en el servidor) se suben la primera vez que se modifican.
- **Room v2** con migración escrita a mano (`fallbackToDestructiveMigration` no se usa): los datos del segundo corte pasan al usuario `ana`. El esquema está exportado en `app/schemas/`.
- DI manual (`AppContainer`), sin Hilt.

## Capturas

| Inicio de sesión | Inicio | Mis citas | Más información (MedlinePlus) |
|---|---|---|---|
| <img src="docs/capturas-3er-corte/01-login.png" width="200"> | <img src="docs/capturas-3er-corte/02-inicio-ana.png" width="200"> | <img src="docs/capturas-3er-corte/03-citas-lista.png" width="200"> | <img src="docs/capturas-3er-corte/13-info-examen.png" width="200"> |

| Detalle de cita con foto | Poca luz (sensor) | Buena luz y foto guardada | Permiso de cámara bloqueado |
|---|---|---|---|
| <img src="docs/capturas-3er-corte/06-cita-detalle.png" width="200"> | <img src="docs/capturas-3er-corte/09-foto-poca-luz.png" width="200"> | <img src="docs/capturas-3er-corte/11-foto-guardada.png" width="200"> | <img src="docs/capturas-3er-corte/12-permiso-denegado.png" width="200"> |

| Error sin conexión al agendar |
|---|
| <img src="docs/capturas-3er-corte/05-agendar-error-sin-conexion.png" width="200"> |

*La foto de la captura es la escena de la cámara virtual del emulador, no una orden médica real.*

## Cómo ejecutar

**APK listo:** `entrega/VitaLab-tercer-corte.apk` (Android 8.0 o superior). Permite instalar apps de orígenes desconocidos si el teléfono lo pide.
**Presentación del pitch:** `entrega/Pitch-VitaLab.pdf` (y `.pptx`).

**Desde el código:** Android Studio (Ladybug o más reciente), SDK 35, JDK 17.
```bash
git clone https://github.com/AlejandroRuiz444/AppLaboratorio.git
./gradlew assembleDebug        # APK en app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # pruebas
```
Para usar otra URL de MockAPI: `./gradlew assembleDebug -Pvitalab.apiBaseUrl=https://<id>.mockapi.io/<proyecto>/`. Se necesita internet para las dos APIs; sin ella, la app funciona con los datos guardados.

## Pruebas automáticas
238 pruebas unitarias en JVM (`testDebugUnitTest`): API real sobre HTTP local con `MockWebServer` (GET, POST, PUT, DELETE, error de red, HTTP 500 y el 404 de MockAPI), migración de Room 1→2 con datos, aislamiento entre usuarios, anti doble envío, sensor de luz, decodificación de la foto y pantallas Compose.

Además se probó el APK en un **emulador Android 15 (API 35)** contra el **servidor real de MockAPI** y **MedlinePlus real**:
- migración de la base del segundo corte con datos reales (pacientes, citas y orden pasan al usuario `ana`);
- inicio de sesión, sesión que sobrevive al reinicio y cambio entre `ana` y `carlos` sin mezclar datos (comprobado en pantalla, en la base y en el servidor);
- las cuatro operaciones del CRUD remoto vistas en el servidor, y el caso de un usuario sin citas;
- modo sin internet: listas desde Room, errores con **Reintentar**, nada a medias y una sola cita al reintentar;
- cámara con permiso concedido, denegado y bloqueado («Abrir ajustes»), foto recuperable tras cerrar la app y borrada junto con la cita;
- sensor de luz con valores de 0 a 300 lux y escucha solo mientras la pantalla está visible;
- los 11 exámenes contra MedlinePlus, más el examen sin código.

**No se probó en un teléfono físico:** el emulador mide siempre 0 lux y usa una cámara virtual, así que el umbral de poca luz (100 lux) y la foto real de una orden quedan por validar en un dispositivo.

## Limitaciones conocidas
- Las contraseñas de prueba son simples y se guardan con hash; no hay autenticación con servidor.
- MockAPI es un servicio de pruebas: los datos de las citas son compartidos y pueden reiniciarse. **El servidor manda sobre el teléfono:** al actualizar, las citas que ya no existen en el servidor se quitan de Room junto con su foto.
- El texto que devuelve MedlinePlus es largo y a veces incluye referencias en inglés; para algunos códigos LOINC hay varias fichas y se muestra la primera (p. ej. HbA1c muestra «Análisis de hemoglobina»).
- Si el teléfono se queda sin batería o se cierra la app a la fuerza con la cámara abierta, puede quedar un archivo temporal vacío en el almacenamiento interno; no se asocia a ninguna cita.
- El umbral de 100 lux no está calibrado en un teléfono físico concreto.
- Las fotos solo se guardan en el teléfono (no se suben a la API).
