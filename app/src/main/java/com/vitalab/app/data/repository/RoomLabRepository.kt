package com.vitalab.app.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.vitalab.app.data.Examen
import com.vitalab.app.data.calcularResumen
import com.vitalab.app.data.calcularResumenDePrecios
import com.vitalab.app.data.coincideBusqueda
import com.vitalab.app.data.generarCodigoCita
import com.vitalab.app.data.local.AppDatabase
import com.vitalab.app.data.local.Cita
import com.vitalab.app.data.local.CitaCompleta
import com.vitalab.app.data.local.EstadoCita
import com.vitalab.app.data.local.LineaCita
import com.vitalab.app.data.local.OrdenAjuste
import com.vitalab.app.data.local.Paciente
import com.vitalab.app.data.local.PacienteConConteo
import com.vitalab.app.data.local.Usuario
import com.vitalab.app.data.remote.CitaDto
import com.vitalab.app.data.remote.CitasApi
import com.vitalab.app.data.remote.MENSAJE_API_NO_CONFIGURADA
import com.vitalab.app.data.remote.MENSAJE_RESPUESTA_INESPERADA
import com.vitalab.app.data.remote.MedlinePlusApi
import com.vitalab.app.data.remote.aErrorRemoto
import com.vitalab.app.data.remote.aLocal
import com.vitalab.app.data.remote.buscarPorLoinc
import com.vitalab.app.data.remote.citaADto
import com.vitalab.app.data.remote.htmlATextoPlano
import com.vitalab.app.foto.FotoStorage
import com.vitalab.app.sesion.SesionManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Room es la caché de lectura de todo; las citas además viven en el servidor (`citasApi`). `citasApi == null` significa
 * «URL base sin configurar»: las operaciones remotas devuelven «API no configurada» sin tocar nada.
 */
class RoomLabRepository(
    private val db: AppDatabase,
    private val sesion: SesionManager,
    private val citasApi: CitasApi?,
    private val medlinePlusApi: MedlinePlusApi,
    private val fotos: FotoStorage
) : LabRepository {
    private val usuarioDao = db.usuarioDao()
    private val examenDao = db.examenDao()
    private val pacienteDao = db.pacienteDao()
    private val citaDao = db.citaDao()
    private val ordenDao = db.ordenDao()
    private val estadisticasDao = db.estadisticasDao()

    /**
     * Un solo envío al servidor a la vez: crear, reprogramar, cambiar estado, eliminar y sincronizar se turnan.
     * Evita el doble envío de «Confirmar» (el segundo ya encuentra la orden vacía) y que una sincronización se cruce
     * con una escritura a medias (p. ej. volver a traer una cita justo antes de borrarla).
     */
    private val mutexRemoto = Mutex()

    /** Id del usuario de la sesión en este momento (para escrituras); null = sesión cerrada. */
    private val usuarioId: Long? get() = sesion.usuarioActivo.value

    /** Lecturas: se re-ejecutan solas cuando cambia el usuario activo. Sin sesión emiten `vacio`. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> porUsuario(vacio: T, consulta: (Long) -> Flow<T>): Flow<T> =
        sesion.usuarioActivo.flatMapLatest { id -> if (id == null) flowOf(vacio) else consulta(id) }

    /**
     * Turno exclusivo + `NonCancellable`: una operación remota que ya empezó termina (y deja Room consistente) aunque la
     * pantalla que la lanzó se cierre. Si no, un POST ya enviado podría quedar sin su fila local.
     */
    private suspend fun <T> serializado(bloque: suspend () -> T): T =
        mutexRemoto.withLock { withContext(NonCancellable) { bloque() } }

    // --- Sesión ---

    override fun usuarioActual(): Flow<Usuario?> = porUsuario<Usuario?>(null) { usuarioDao.observar(it) }
    override suspend fun iniciarSesion(usuario: String, clave: String): Resultado<Usuario> = sesion.iniciarSesion(usuario, clave)
    override fun cerrarSesion() = sesion.cerrarSesion()

    // --- Catálogo ---

    override fun examenesActivos(): Flow<List<Examen>> = examenDao.observarActivos()
    override fun todosLosExamenes(): Flow<List<Examen>> = examenDao.observarTodos()
    override suspend fun obtenerExamen(id: Int): Examen? = examenDao.obtener(id)

    override suspend fun guardarExamen(examen: Examen): Int =
        if (examen.id == 0) {
            examenDao.insertar(examen).toInt()
        } else {
            examenDao.actualizar(examen)
            examen.id
        }

    override suspend fun cambiarActivoExamen(id: Int, activo: Boolean) {
        db.withTransaction {
            examenDao.cambiarActivo(id, activo)
            if (!activo) ordenDao.quitarDeTodas(id)
        }
    }

    override suspend fun infoExternaExamen(examenId: Int): InfoExterna {
        val examen = examenDao.obtener(examenId) ?: return InfoExterna.SinDatos("Este examen ya no existe en el catálogo.")
        val loinc = examen.loinc?.trim()?.takeIf { it.isNotEmpty() }
            ?: return InfoExterna.SinDatos("Este examen no tiene un código LOINC asociado, así que no hay información externa.")
        return try {
            val entradas = medlinePlusApi.buscarPorLoinc(loinc).feed?.entry.orEmpty().mapNotNull { e ->
                val resumen = htmlATextoPlano(e.summary?.valor)
                val titulo = htmlATextoPlano(e.title?.valor).ifBlank { examen.nombre }
                if (resumen.isBlank()) null else EntradaInfo(titulo, resumen, e.link?.firstOrNull()?.href?.takeIf { it.isNotBlank() })
            }
            if (entradas.isEmpty()) InfoExterna.SinDatos("MedlinePlus no tiene información para este examen.")
            else InfoExterna.ConDatos(entradas)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = e.aErrorRemoto()
            InfoExterna.Error(error.mensaje, error.reintentable)
        }
    }

    // --- Orden ---

    override fun orden(): Flow<List<Examen>> = porUsuario(emptyList()) { ordenDao.observarExamenes(it) }
    override fun adultoMayor(): Flow<Boolean> = porUsuario(false) { u -> ordenDao.observarAdultoMayor(u).map { it ?: false } }

    override suspend fun alternarEnOrden(examenId: Int) {
        val u = usuarioId ?: return
        ordenDao.alternar(u, examenId)
    }

    override suspend fun quitarDeOrden(examenId: Int) {
        val u = usuarioId ?: return
        ordenDao.quitar(u, examenId)
    }

    override suspend fun setAdultoMayor(valor: Boolean) {
        val u = usuarioId ?: return
        ordenDao.guardarAjuste(OrdenAjuste(u, valor))
    }

    // --- Pacientes ---

    // El texto se filtra en Kotlin y no con LIKE: el lower() de SQLite solo entiende ASCII y
    // "ángel" no encontraría "Ángel". Son pocos registros, así que no hay costo real.
    override fun pacientes(consulta: String): Flow<List<PacienteConConteo>> =
        porUsuario(emptyList()) { u ->
            pacienteDao.observarConConteo(u).map { lista ->
                if (consulta.isBlank()) lista else lista.filter { coincidePaciente(it.paciente, consulta) }
            }
        }

    override suspend fun obtenerPaciente(id: Long): Paciente? = usuarioId?.let { pacienteDao.obtener(id, it) }

    override suspend fun guardarPaciente(paciente: Paciente): Resultado<Long> {
        val u = usuarioId ?: return sinSesion()
        return protegido {
            val otro = pacienteDao.porDocumento(paciente.documento, u)
            if (otro != null && otro.id != paciente.id) return@protegido Resultado.Error(mensajeDocumentoRepetido(paciente.documento))
            if (paciente.id == 0L) {
                Resultado.Exito(pacienteDao.insertar(paciente.copy(usuarioId = u)))
            } else {
                // Un id que no es de este usuario se trata como inexistente: nunca se edita el paciente de otro.
                if (pacienteDao.obtener(paciente.id, u) == null) return@protegido Resultado.Error("El paciente ya no existe.")
                pacienteDao.actualizar(paciente.copy(usuarioId = u))
                Resultado.Exito(paciente.id)
            }
        }
    }

    override suspend fun eliminarPaciente(id: Long): Resultado<Unit> {
        val u = usuarioId ?: return sinSesion()
        return serializado {
            // Sus citas se borran con él (CASCADE): las que están en el servidor se borran allá primero, si no volverían
            // en la próxima sincronización (y recrearían al paciente desde su copia).
            val citas = citaDao.delPaciente(id, u)
            val remotas = citas.mapNotNull { it.remoteId }
            if (remotas.isNotEmpty()) {
                val api = citasApi ?: return@serializado Resultado.Error(MENSAJE_API_NO_CONFIGURADA)
                remotas.forEach { eliminarRemota(api, it)?.let { error -> return@serializado error } }
            }
            pacienteDao.eliminar(id, u)
            citas.forEach { fotos.borrar(it.fotoOrden) }
            Resultado.Exito(Unit)
        }
    }

    // --- Citas ---

    override fun citas(estado: EstadoCita?, consulta: String): Flow<List<CitaCompleta>> =
        porUsuario(emptyList()) { u ->
            citaDao.observarCompletas(u, estado).map { lista ->
                if (consulta.isBlank()) lista
                else lista.filter { coincidePaciente(it.paciente, consulta) || it.cita.codigo.contains(consulta.trim(), ignoreCase = true) }
            }
        }

    override fun cita(id: Long): Flow<CitaCompleta?> = porUsuario<CitaCompleta?>(null) { citaDao.observarCompleta(id, it) }

    override fun citasProgramadasDesde(epochDay: Long): Flow<List<CitaCompleta>> =
        porUsuario(emptyList()) { citaDao.observarProgramadasDesde(it, epochDay) }

    override suspend fun crearCitaDesdeOrden(solicitud: SolicitudCita): Resultado<CitaCompleta> {
        val u = usuarioId ?: return sinSesion()
        val api = citasApi ?: return Resultado.Error(MENSAJE_API_NO_CONFIGURADA)
        return serializado {
            // 1) Se valida contra Room y se arma la cita SIN escribir nada local.
            val examenes = ordenDao.examenes(u)
            if (examenes.isEmpty()) return@serializado Resultado.Error("Tu orden está vacía.")

            val destino = solicitud.paciente
            val paciente: Paciente = when (destino) {
                is PacienteDestino.Existente ->
                    pacienteDao.obtener(destino.id, u) ?: return@serializado Resultado.Error("El paciente seleccionado ya no existe.")
                is PacienteDestino.Nuevo -> {
                    if (pacienteDao.porDocumento(destino.paciente.documento, u) != null) {
                        return@serializado Resultado.Error(mensajeDocumentoRepetido(destino.paciente.documento))
                    }
                    destino.paciente.copy(usuarioId = u)
                }
            }
            val codigo = codigoUnico(u)
                ?: return@serializado Resultado.Error("No se pudo generar el código de la cita. Intenta de nuevo.")
            val adultoMayor = ordenDao.adultoMayor(u) ?: false
            val resumen = calcularResumen(examenes, adultoMayor, solicitud.domicilio)
            val cita = Cita(
                codigo = codigo,
                pacienteId = paciente.id, // 0 si el paciente es nuevo: se completa al guardarlo
                fecha = solicitud.fecha,
                hora = solicitud.hora,
                domicilio = solicitud.domicilio,
                direccion = if (solicitud.domicilio) solicitud.direccion.trim() else "",
                adultoMayor = adultoMayor,
                subtotal = resumen.subtotal,
                descuentoPaquete = resumen.descuentoPaquete,
                descuentoAdultoMayor = resumen.descuentoAdultoMayor,
                recargoDomicilio = resumen.recargoDomicilio,
                usuarioId = u
            )

            // 2) El servidor primero: si falla, no se ha tocado nada local (ni la orden ni el paciente).
            val respuesta = try {
                api.crear(citaADto(cita, paciente, examenes.map { LineaCita(it, it.precio) }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@serializado e.aError()
            }
            val remoteId = respuesta.id?.takeIf { it.isNotBlank() }
                ?: return@serializado Resultado.Error(MENSAJE_RESPUESTA_INESPERADA)

            // 3) Room: cita + líneas + paciente nuevo + orden vacía, juntos o ninguno.
            val local = protegido {
                // Si mientras se enviaba la orden cambió, lo enviado ya no coincide con lo que se guardaría.
                if (ordenDao.examenes(u).map { it.id } != examenes.map { it.id }) {
                    return@protegido Resultado.Error("Tu orden cambió mientras se enviaba la cita. Revísala e inténtalo de nuevo.")
                }
                val pacienteId = when (destino) {
                    is PacienteDestino.Existente ->
                        pacienteDao.obtener(destino.id, u)?.id ?: return@protegido Resultado.Error("El paciente seleccionado ya no existe.")
                    is PacienteDestino.Nuevo -> {
                        if (pacienteDao.porDocumento(paciente.documento, u) != null) {
                            return@protegido Resultado.Error(mensajeDocumentoRepetido(paciente.documento))
                        }
                        pacienteDao.insertar(paciente)
                    }
                }
                val id = citaDao.crearConLineas(
                    cita.copy(pacienteId = pacienteId, remoteId = remoteId),
                    examenes.associate { it.id to it.precio }
                )
                ordenDao.vaciar(u)
                ordenDao.guardarAjuste(OrdenAjuste(u, adultoMayor = false))
                Resultado.Exito(checkNotNull(citaDao.obtenerCompleta(id, u)))
            }
            // Si lo local falló después de que el servidor aceptó, se deshace allá para no dejar una cita fantasma
            // (si este DELETE también falla, la cita queda en el servidor y volvería en una sincronización: caso extremo).
            if (local is Resultado.Error) eliminarRemota(api, remoteId)
            local
        }
    }

    override suspend fun reprogramarCita(
        id: Long, fecha: Long, hora: String, domicilio: Boolean, direccion: String
    ): Resultado<Unit> {
        val u = usuarioId ?: return sinSesion()
        val api = citasApi ?: return Resultado.Error(MENSAJE_API_NO_CONFIGURADA)
        return serializado {
            val actual = citaDao.obtenerCompleta(id, u) ?: return@serializado Resultado.Error("La cita ya no existe.")
            if (actual.cita.estado != EstadoCita.PROGRAMADA) {
                return@serializado Resultado.Error("Solo se pueden reprogramar citas programadas.")
            }
            // Cambiar de sede a domicilio (o al revés) cambia el recargo; los precios son los congelados al agendar.
            val recargo = calcularResumenDePrecios(actual.lineas.map { it.precio }, actual.cita.adultoMayor, domicilio).recargoDomicilio
            val dir = if (domicilio) direccion.trim() else ""
            val nueva = actual.cita.copy(fecha = fecha, hora = hora, domicilio = domicilio, direccion = dir, recargoDomicilio = recargo)
            val remoteId = when (val r = enviarCompleta(api, nueva, actual)) {
                is Resultado.Exito -> r.valor
                is Resultado.Error -> return@serializado r
            }
            db.withTransaction {
                val filas = citaDao.reprogramarSiProgramada(id, u, fecha, hora, domicilio, dir, recargo)
                if (remoteId != actual.cita.remoteId) citaDao.fijarRemoteId(id, u, remoteId)
                if (filas == 1) Resultado.Exito(Unit) else Resultado.Error("La cita cambió mientras se guardaba. Actualiza la lista.")
            }
        }
    }

    override suspend fun cambiarEstadoCita(id: Long, estado: EstadoCita): Resultado<Unit> {
        if (estado == EstadoCita.PROGRAMADA) return Resultado.Error("Una cita no puede volver a estar programada.")
        val u = usuarioId ?: return sinSesion()
        val api = citasApi ?: return Resultado.Error(MENSAJE_API_NO_CONFIGURADA)
        return serializado {
            val actual = citaDao.obtenerCompleta(id, u)
            if (actual == null || actual.cita.estado != EstadoCita.PROGRAMADA) {
                return@serializado Resultado.Error("Solo se puede cambiar el estado de citas programadas.")
            }
            val remoteId = when (val r = enviarCompleta(api, actual.cita.copy(estado = estado), actual)) {
                is Resultado.Exito -> r.valor
                is Resultado.Error -> return@serializado r
            }
            db.withTransaction {
                val filas = citaDao.cambiarEstadoSiProgramada(id, u, estado)
                if (remoteId != actual.cita.remoteId) citaDao.fijarRemoteId(id, u, remoteId)
                if (filas == 1) Resultado.Exito(Unit) else Resultado.Error("La cita cambió mientras se guardaba. Actualiza la lista.")
            }
        }
    }

    override suspend fun eliminarCita(id: Long): Resultado<Unit> {
        val u = usuarioId ?: return sinSesion()
        return serializado {
            val cita = citaDao.obtener(id, u) ?: return@serializado Resultado.Exito(Unit) // ya no está: nada que borrar
            // Una cita que nunca llegó al servidor (la del 2.º corte) solo existe aquí.
            cita.remoteId?.let { remoteId ->
                val api = citasApi ?: return@serializado Resultado.Error(MENSAJE_API_NO_CONFIGURADA)
                eliminarRemota(api, remoteId)?.let { return@serializado it }
            }
            citaDao.eliminar(id, u)
            fotos.borrar(cita.fotoOrden)
            Resultado.Exito(Unit)
        }
    }

    override suspend fun sincronizarCitas(): Resultado<Unit> {
        val u = usuarioId ?: return sinSesion()
        val api = citasApi ?: return Resultado.Error(MENSAJE_API_NO_CONFIGURADA)
        return serializado {
            val remotas: List<CitaDto> = try {
                api.listar(u)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                // MockAPI responde 404 "Not found" cuando el recurso tiene citas pero ninguna de este usuario: es lista vacía, no error.
                if (e.code() == 404) emptyList() else return@serializado e.aError()
            } catch (e: Exception) {
                return@serializado e.aError()
            }

            // El servidor filtra por usuarioId, pero se vuelve a filtrar aquí por si algún día lo ignora.
            val propias = remotas.filter { it.usuarioId == u }
            val idsEnServidor = propias.mapNotNull { it.id }.toSet()
            val validas = propias.mapNotNull { it.aLocal(u) }
            val idsCatalogo = examenDao.ids().toSet()

            val fotosSobrantes = db.withTransaction {
                for (r in validas) {
                    val precios = r.precios.filterKeys { it in idsCatalogo }
                    val existente = citaDao.porRemoteId(u, r.remoteId)
                    // El código es único por usuario: si otra cita local ya lo usa (p. ej. una del 2.º corte), se omite esta.
                    if (citaDao.porCodigo(u, r.cita.codigo)?.let { it.id != existente?.id } == true) continue
                    if (existente != null) {
                        citaDao.actualizar(r.cita.copy(id = existente.id, pacienteId = existente.pacienteId, fotoOrden = existente.fotoOrden))
                        if (precios.isNotEmpty()) citaDao.reemplazarLineas(existente.id, precios)
                    } else {
                        if (precios.isEmpty()) continue // una cita sin exámenes conocidos no tiene qué mostrar
                        val pacienteId = pacienteDao.porDocumento(r.paciente.documento, u)?.id ?: pacienteDao.insertar(r.paciente)
                        citaDao.crearConLineas(r.cita.copy(pacienteId = pacienteId), precios)
                    }
                }
                // Las que tienen remoteId pero ya no están en el servidor (borradas desde otro lado) se quitan de Room.
                // Las que no tienen remoteId (solo locales) se conservan.
                val sobrantes = citaDao.conRemoteId(u).filter { it.remoteId !in idsEnServidor }
                sobrantes.forEach { citaDao.eliminar(it.id, u) }
                sobrantes.mapNotNull { it.fotoOrden }
            }
            fotosSobrantes.forEach { fotos.borrar(it) }
            Resultado.Exito(Unit)
        }
    }

    // --- Foto de la orden ---

    override suspend fun iniciarCapturaFoto(citaId: Long): Resultado<CapturaFoto> {
        val u = usuarioId ?: return sinSesion()
        val cita = citaDao.obtener(citaId, u) ?: return Resultado.Error("La cita ya no existe.")
        return try {
            Resultado.Exito(fotos.nuevaCaptura(u, cita.codigo))
        } catch (e: IOException) {
            Resultado.Error("No se pudo preparar la foto. Revisa el espacio libre del teléfono.", reintentable = true)
        }
    }

    override suspend fun confirmarCapturaFoto(citaId: Long, ruta: String): Resultado<Unit> {
        val u = usuarioId ?: return sinSesion()
        val cita = citaDao.obtener(citaId, u)
        if (cita == null) {
            fotos.borrar(ruta)
            return Resultado.Error("La cita ya no existe.")
        }
        // La ruta tiene que ser un archivo de ESTA cita y la cámara tiene que haber escrito algo en él.
        if (!fotos.esFotoValida(ruta, u, cita.codigo)) {
            if (fotos.esDeCita(ruta, u, cita.codigo)) fotos.borrar(ruta) // archivo vacío: la cámara no escribió nada
            return Resultado.Error("No se guardó la foto. Intenta de nuevo.", reintentable = true)
        }
        citaDao.fijarFoto(citaId, u, ruta)
        if (cita.fotoOrden != null && cita.fotoOrden != ruta) fotos.borrar(cita.fotoOrden)
        return Resultado.Exito(Unit)
    }

    override suspend fun descartarCapturaFoto(ruta: String) {
        val u = usuarioId ?: return
        // Nunca se borra la foto que una cita ya tiene guardada: solo la que la cámara no llegó a confirmar.
        if (citaDao.contarConFoto(u, ruta) == 0) fotos.borrar(ruta)
    }

    override fun archivoFoto(ruta: String?): File? = fotos.archivo(ruta)

    // --- Estadísticas ---

    override fun estadisticas(): Flow<Estadisticas> = porUsuario(Estadisticas()) { u ->
        combine(
            estadisticasDao.citasPorEstado(u),
            estadisticasDao.ingresosCompletadas(u),
            estadisticasDao.ahorroPorDescuentos(u),
            estadisticasDao.examenesMasSolicitados(u, TOP_EXAMENES),
            estadisticasDao.citasPorPaciente(u)
        ) { porEstado, ingresos, ahorro, top, porPaciente ->
            Estadisticas(
                citasPorEstado = EstadoCita.entries.associateWith { e -> porEstado.firstOrNull { it.estado == e }?.cantidad ?: 0 },
                ingresos = ingresos,
                ahorro = ahorro,
                topExamenes = top,
                citasPorPaciente = porPaciente
            )
        }
    }

    // --- Utilidades ---

    private fun sinSesion() = Resultado.Error("Inicia sesión para continuar.")

    /**
     * Corre `bloque` en una transacción. Las reglas se revisan antes de escribir (para dar un mensaje claro);
     * si aun así una restricción de la base (UNIQUE/FK) salta, se devuelve un Error en vez de reventar la UI.
     */
    private suspend fun <T> protegido(bloque: suspend () -> Resultado<T>): Resultado<T> =
        try {
            db.withTransaction(bloque)
        } catch (e: SQLiteConstraintException) {
            Resultado.Error("No se pudo guardar: el dato ya existe o depende de otro que fue eliminado.")
        }

    private fun Throwable.aError(): Resultado.Error = aErrorRemoto().let { Resultado.Error(it.mensaje, it.reintentable) }

    /**
     * Manda al servidor la cita ya modificada (PUT con el objeto completo). Si la cita nunca estuvo en el servidor
     * (la del 2.º corte) se crea allá con POST en este momento. Devuelve el id remoto.
     */
    private suspend fun enviarCompleta(api: CitasApi, nueva: Cita, actual: CitaCompleta): Resultado<String> {
        val dto = citaADto(nueva, actual.paciente, actual.detalle)
        return try {
            val remoteId = actual.cita.remoteId
            if (remoteId == null) {
                val creada = api.crear(dto).id?.takeIf { it.isNotBlank() }
                if (creada == null) Resultado.Error(MENSAJE_RESPUESTA_INESPERADA) else Resultado.Exito(creada)
            } else {
                api.actualizar(remoteId, dto)
                Resultado.Exito(remoteId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code() == 404) Resultado.Error("La cita ya no existe en el servidor. Actualiza la lista.") else e.aError()
        } catch (e: Exception) {
            e.aError()
        }
    }

    /** DELETE remoto. Un 404 significa que ya no estaba en el servidor: cuenta como éxito. Devuelve el Error, o null si salió bien. */
    private suspend fun eliminarRemota(api: CitasApi, remoteId: String): Resultado.Error? =
        try {
            api.eliminar(remoteId)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code() == 404) null else e.aError()
        } catch (e: Exception) {
            e.aError()
        }

    private suspend fun codigoUnico(usuarioId: Long): String? {
        repeat(INTENTOS_CODIGO) {
            val codigo = generarCodigoCita()
            if (citaDao.contarPorCodigo(codigo, usuarioId) == 0) return codigo
        }
        return null
    }

    private fun coincidePaciente(p: Paciente, consulta: String) =
        coincideBusqueda(p.nombre, consulta) || p.documento.contains(consulta.trim())

    private fun mensajeDocumentoRepetido(documento: String) = "Ya existe un paciente con el documento $documento."

    private companion object {
        const val TOP_EXAMENES = 5
        const val INTENTOS_CODIGO = 20
    }
}
