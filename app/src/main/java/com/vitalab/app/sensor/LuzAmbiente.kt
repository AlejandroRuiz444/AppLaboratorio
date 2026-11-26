package com.vitalab.app.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * Por debajo de este nivel (lux) se avisa «poca luz» antes de fotografiar la orden. Referencia general: una habitación
 * con la luz prendida marca unos 100-300 lux; junto a una ventana de día, más de 1 000. Es un valor de partida,
 * [DATO FALTANTE: calibrar con el sensor del teléfono real; cada fabricante lo mide distinto].
 */
const val LUX_MINIMO_RECOMENDADO = 100f

/** Lo que se sabe de la luz ambiente en un momento dado. */
sealed interface LecturaLuz {
    /** El teléfono no tiene sensor de luz: la pantalla debe seguir funcionando y decirlo. */
    data object NoDisponible : LecturaLuz

    /** El sensor existe pero todavía no ha entregado ninguna medida. */
    data object Esperando : LecturaLuz

    data class Lux(val valor: Float) : LecturaLuz {
        val pocaLuz: Boolean get() = valor < LUX_MINIMO_RECOMENDADO
    }
}

/**
 * Fuente de luz ambiente. Es una interfaz mínima para poder sustituirla en pruebas de ViewModel.
 * `lectura` es un flujo FRÍO: el listener del sensor se registra al empezar a colectarlo y se anula al dejar de hacerlo,
 * así que colectado con `collectAsStateWithLifecycle` / `WhileSubscribed` solo consume batería mientras la pantalla se ve.
 */
interface LuzAmbiente {
    val lectura: Flow<LecturaLuz>
}

/** Implementación con `Sensor.TYPE_LIGHT`. */
class LuzAmbienteSensor(contexto: Context) : LuzAmbiente {
    private val sensorManager = contexto.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    override val lectura: Flow<LecturaLuz> = callbackFlow {
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (sensorManager == null || sensor == null) {
            trySend(LecturaLuz.NoDisponible)
            awaitClose { }
            return@callbackFlow
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(evento: SensorEvent) {
                trySend(LecturaLuz.Lux(evento.values[0]))
            }

            override fun onAccuracyChanged(sensor: Sensor?, precision: Int) = Unit
        }
        trySend(LecturaLuz.Esperando)
        // registerListener devuelve false si el sistema no pudo activar el sensor: se trata igual que "no disponible".
        if (!sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
            trySend(LecturaLuz.NoDisponible)
        }
        awaitClose { sensorManager.unregisterListener(listener) }
    }.conflate() // al colector solo le importa la medida más reciente
}
