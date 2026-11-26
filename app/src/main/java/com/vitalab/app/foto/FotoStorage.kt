package com.vitalab.app.foto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.core.content.FileProvider
import com.vitalab.app.data.repository.CapturaFoto
import java.io.File
import java.io.IOException

/**
 * Archivos de las fotos de órdenes médicas: `filesDir/ordenes/<usuarioId>_<codigo>_<milisegundos>.jpg`.
 *
 * - Cada foto nueva tiene un nombre nuevo: reemplazar una foto cambia la ruta guardada en la cita, así la pantalla
 *   se entera del cambio (con un nombre fijo no habría forma de saber que la imagen cambió) y la foto anterior solo
 *   se borra cuando la nueva ya está confirmada (cancelar la cámara no destruye la que había).
 * - El `usuarioId` en el nombre evita choques: el código de cita solo es único dentro de un usuario.
 * - En la base se guarda la ruta RELATIVA a `filesDir` (p. ej. `ordenes/1_VL-1234_1731000000000.jpg`).
 * - La carpeta es privada de la app; la cámara escribe a través del FileProvider (`res/xml/file_paths.xml`).
 */
class FotoStorage(
    private val contexto: Context,
    /**
     * Convierte el archivo en el `content://` que se le da a la cámara. Se puede reemplazar solo en pruebas: FileProvider 1.13
     * compara rutas con "/" y falla con las rutas de Windows (`\`) cuando los tests de JVM corren en Windows; en Android no pasa.
     */
    private val crearUri: (File) -> String = { archivo ->
        FileProvider.getUriForFile(contexto, "${contexto.packageName}.fileprovider", archivo).toString()
    }
) {
    private val carpeta: File get() = File(contexto.filesDir, CARPETA)

    /** Crea el archivo vacío de una foto nueva y el URI (FileProvider) donde la cámara debe escribirla. */
    @Throws(IOException::class)
    fun nuevaCaptura(usuarioId: Long, codigo: String): CapturaFoto {
        if (!carpeta.isDirectory && !carpeta.mkdirs()) throw IOException("No se pudo crear la carpeta de fotos")
        // La marca de tiempo da el nombre único; si dos capturas caen en el mismo milisegundo se avanza al siguiente.
        var marca = System.currentTimeMillis()
        var ruta: String
        var archivo: File
        do {
            ruta = "$CARPETA/${prefijo(usuarioId, codigo)}${marca++}.jpg"
            archivo = File(contexto.filesDir, ruta)
        } while (!archivo.createNewFile())
        return CapturaFoto(ruta = ruta, uri = crearUri(archivo))
    }

    /** Prefijo que deben tener las fotos de una cita; sirve para comprobar que una ruta es de esa cita. */
    fun prefijo(usuarioId: Long, codigo: String) = "${usuarioId}_${codigo}_"

    /** true si la ruta es un archivo de `ordenes/` con el nombre de una foto de esa cita. */
    fun esDeCita(ruta: String, usuarioId: Long, codigo: String): Boolean =
        resolver(ruta)?.name?.startsWith(prefijo(usuarioId, codigo)) == true

    /** true si además el archivo existe y tiene contenido (la cámara sí escribió la foto). */
    fun esFotoValida(ruta: String, usuarioId: Long, codigo: String): Boolean {
        val archivo = resolver(ruta) ?: return false
        return esDeCita(ruta, usuarioId, codigo) && archivo.isFile && archivo.length() > 0
    }

    /** El archivo de la foto, o null si no hay ruta o el archivo ya no existe. */
    fun archivo(ruta: String?): File? = ruta?.let(::resolver)?.takeIf { it.isFile }

    fun borrar(ruta: String?) {
        ruta?.let(::resolver)?.delete()
    }

    /** Solo acepta rutas dentro de `ordenes/`: una ruta con `..` (o inventada) no puede apuntar a otro archivo de la app. */
    private fun resolver(ruta: String): File? {
        val archivo = File(contexto.filesDir, ruta).canonicalFile
        return archivo.takeIf { it.parentFile == carpeta.canonicalFile }
    }

    private companion object {
        const val CARPETA = "ordenes"
    }
}

/**
 * Lee la foto reducida (la cámara entrega ~12 megapíxeles y cargarla completa puede agotar la memoria) y la gira según
 * su orientación EXIF (muchos teléfonos guardan la foto "acostada" y lo indican ahí). Llamar fuera del hilo principal.
 * `maxLado` = lado mayor en píxeles al que se reduce. Devuelve null si el archivo no se puede leer.
 */
fun decodificarFoto(archivo: File, maxLado: Int = 1280): Bitmap? {
    val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(archivo.path, medidas)
    if (medidas.outWidth <= 0 || medidas.outHeight <= 0) return null
    var muestreo = 1
    while (maxOf(medidas.outWidth, medidas.outHeight) / (muestreo * 2) >= maxLado) muestreo *= 2
    val bitmap = BitmapFactory.decodeFile(archivo.path, BitmapFactory.Options().apply { inSampleSize = muestreo }) ?: return null
    val grados = when (runCatching { ExifInterface(archivo.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrNull()) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (grados == 0f) return bitmap
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(grados) }, true)
}
