package com.vitalab.app.ui.foto

import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat

/**
 * `ActivityResultRegistry` de prueba: no abre ninguna Activity, solo anota qué se lanzó (cámara, permiso) y deja al
 * test responder con `dispatchResult(codigo, resultado)`, como lo haría el sistema al volver de la cámara o del diálogo.
 */
class RegistroResultadosFalso : ActivityResultRegistry() {
    class Lanzamiento(val codigo: Int, val contrato: ActivityResultContract<*, *>, val entrada: Any?)

    val lanzamientos = mutableListOf<Lanzamiento>()

    /** Si no es null, lanzar la cámara lo lanza (p. ej. `ActivityNotFoundException`: el teléfono no tiene app de cámara). */
    var falloAlLanzarCamara: RuntimeException? = null

    override fun <I : Any?, O : Any?> onLaunch(
        requestCode: Int,
        contract: ActivityResultContract<I, O>,
        input: I,
        options: ActivityOptionsCompat?
    ) {
        if (contract is ActivityResultContracts.TakePicture) falloAlLanzarCamara?.let { throw it }
        lanzamientos += Lanzamiento(requestCode, contract, input)
    }

    fun camaras() = lanzamientos.filter { it.contrato is ActivityResultContracts.TakePicture }

    fun permisos() = lanzamientos.filter { it.contrato is ActivityResultContracts.RequestPermission }
}
