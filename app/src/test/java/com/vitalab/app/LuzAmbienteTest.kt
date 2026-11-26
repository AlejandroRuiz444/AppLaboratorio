package com.vitalab.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.test.core.app.ApplicationProvider
import com.vitalab.app.sensor.LUX_MINIMO_RECOMENDADO
import com.vitalab.app.sensor.LecturaLuz
import com.vitalab.app.sensor.LuzAmbienteSensor
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSensorManager

/** Sensor de luz simulado con `ShadowSensorManager`: disponibilidad, lectura en lux y ciclo de vida del listener. */
@RunWith(RobolectricTestRunner::class)
class LuzAmbienteTest {
    private val contexto: Context get() = ApplicationProvider.getApplicationContext()
    private val sombra: ShadowSensorManager get() = shadowOf(contexto.getSystemService(Context.SENSOR_SERVICE) as SensorManager)

    private fun conSensorDeLuz() = sombra.addSensor(ShadowSensor.newInstance(Sensor.TYPE_LIGHT))

    private fun enviarLux(valor: Float) {
        val evento = ShadowSensorManager.createSensorEvent(1, Sensor.TYPE_LIGHT)
        evento.values[0] = valor
        sombra.sendSensorEventToListeners(evento)
    }

    private suspend fun esperar(condicion: () -> Boolean) = withTimeout(5_000) { while (!condicion()) delay(10) }

    @Test
    fun sinSensorDeLuzDiceNoDisponibleYNoRegistraNingunListener() = runBlocking {
        assertEquals(LecturaLuz.NoDisponible, LuzAmbienteSensor(contexto).lectura.first())
        assertTrue(sombra.listeners.isEmpty())
    }

    @Test
    fun conSensorEmpiezaEsperandoYLuegoEntregaLosLux() = runBlocking {
        conSensorDeLuz()
        val luz = LuzAmbienteSensor(contexto)
        assertEquals(LecturaLuz.Esperando, luz.lectura.first()) // hay sensor, aún sin medida

        val lectura = async { luz.lectura.first { it is LecturaLuz.Lux } }
        esperar { sombra.listeners.isNotEmpty() }
        enviarLux(250f)

        assertEquals(LecturaLuz.Lux(250f), withTimeout(5_000) { lectura.await() })
    }

    @Test
    fun avisaPocaLuzSoloPorDebajoDelUmbral() {
        assertTrue(LecturaLuz.Lux(LUX_MINIMO_RECOMENDADO - 1).pocaLuz)
        assertTrue(LecturaLuz.Lux(0f).pocaLuz)
        assertFalse(LecturaLuz.Lux(LUX_MINIMO_RECOMENDADO).pocaLuz)
        assertFalse(LecturaLuz.Lux(800f).pocaLuz)
    }

    @Test
    fun elListenerSeRegistraAlColectarYSeAnulaAlDejarDeColectar() = runBlocking {
        conSensorDeLuz()
        val luz = LuzAmbienteSensor(contexto)
        assertTrue("sin colectores no hay listener (no gasta batería)", sombra.listeners.isEmpty())

        val lectura = async { luz.lectura.first { it is LecturaLuz.Lux } }
        esperar { sombra.listeners.size == 1 }
        enviarLux(40f)
        withTimeout(5_000) { lectura.await() } // la colección termina: la pantalla "deja de verse"

        esperar { sombra.listeners.isEmpty() } // el listener se anuló al cancelarse la colección
    }

    @Test
    fun siElSistemaNoPuedeActivarElSensorSeTrataComoNoDisponible() = runBlocking {
        conSensorDeLuz()
        sombra.setForceListenersToFail(true)

        assertEquals(LecturaLuz.NoDisponible, LuzAmbienteSensor(contexto).lectura.first { it !is LecturaLuz.Esperando })
    }
}
