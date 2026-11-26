package com.vitalab.app

import android.content.Context
import com.vitalab.app.data.local.AppDatabase
import com.vitalab.app.data.remote.MEDLINEPLUS_URL
import com.vitalab.app.data.remote.crearCitasApi
import com.vitalab.app.data.remote.crearClienteHttp
import com.vitalab.app.data.remote.crearMedlinePlusApi
import com.vitalab.app.data.remote.urlConfigurada
import com.vitalab.app.data.repository.LabRepository
import com.vitalab.app.data.repository.RoomLabRepository
import com.vitalab.app.foto.FotoStorage
import com.vitalab.app.sensor.LuzAmbiente
import com.vitalab.app.sensor.LuzAmbienteSensor
import com.vitalab.app.sesion.SesionManager
import com.vitalab.app.viewmodel.LabViewModelFactory

/**
 * Inyección de dependencias manual: crea una sola vez la base de datos, la sesión, los clientes de red, el repositorio
 * y la fábrica de ViewModels. `apiBaseUrl` es la URL de la API de citas (por defecto `BuildConfig.API_BASE_URL`).
 */
class AppContainer(context: Context, apiBaseUrl: String = BuildConfig.API_BASE_URL) {
    val database = AppDatabase.crear(context)
    val sesion = SesionManager(context.getSharedPreferences("sesion", Context.MODE_PRIVATE), database.usuarioDao())
    val fotos = FotoStorage(context)
    val luzAmbiente: LuzAmbiente = LuzAmbienteSensor(context)

    private val clienteHttp = crearClienteHttp()
    val repositorio: LabRepository = RoomLabRepository(
        db = database,
        sesion = sesion,
        // URL sin configurar -> null -> el repositorio responde «API no configurada» sin salir a la red.
        citasApi = if (urlConfigurada(apiBaseUrl)) crearCitasApi(apiBaseUrl, clienteHttp) else null,
        medlinePlusApi = crearMedlinePlusApi(MEDLINEPLUS_URL, clienteHttp),
        fotos = fotos
    )
    val viewModelFactory = LabViewModelFactory(this)
}
