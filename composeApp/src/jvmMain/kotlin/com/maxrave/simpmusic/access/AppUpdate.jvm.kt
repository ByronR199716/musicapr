package com.maxrave.simpmusic.access

import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatform.getKoin
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.system.exitProcess

/*
 * Aviso de nueva versión en Windows. "Actualizar" baja el instalador, cierra la app, la instala encima
 * (sin administrador ni preguntas) y la vuelve a abrir. El código y los datos se conservan.
 */

/** El programa instalado que está corriendo. Null en la de prueba o si no corre instalada: esas no se actualizan solas. */
private fun installedExe(): String? =
    ProcessHandle
        .current()
        .info()
        .command()
        .orElse(null)
        ?.takeIf { File(it).name.equals("SpotMusic.exe", ignoreCase = true) }

actual fun appUpdatePlatform(): String? =
    if (System.getProperty("os.name").orEmpty().startsWith("Windows") && installedExe() != null) "pc" else null

private fun openFollowingRedirects(url: String): HttpURLConnection {
    var target = URL(url)
    repeat(6) {
        val conn = target.openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = false
        val code = conn.responseCode
        val location = conn.getHeaderField("Location")
        if (code !in 300..399 || location == null) return conn
        conn.disconnect()
        target = URL(target, location)
    }
    throw IOException("Demasiadas redirecciones")
}

actual suspend fun downloadAppUpdate(
    url: String,
    onProgress: (Float) -> Unit,
): String =
    withContext(Dispatchers.IO) {
        val dir = File(System.getProperty("java.io.tmpdir"), "SpotMusic-update").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "SpotMusic-Update.msi")
        try {
            val conn = openFollowingRedirects(url)
            try {
                if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var done = 0L
                        var lastStep = -1
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            if (total > 0) {
                                val step = (done * 100 / total).toInt()
                                if (step != lastStep) {
                                    lastStep = step
                                    onProgress(step / 100f)
                                }
                            }
                        }
                    }
                }
                if (total > 0 && file.length() != total) throw IOException("Descarga incompleta")
            } finally {
                conn.disconnect()
            }
        } catch (e: IOException) {
            file.delete()
            throw Exception("No se pudo descargar. Revisa tu internet e inténtalo de nuevo.", e)
        }
        // Un MSI empieza con D0 CF 11 E0.
        val header = file.inputStream().use { it.readNBytes(4) }
        if (!header.contentEquals(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()))) {
            file.delete()
            throw Exception("El archivo descargado no es un instalador válido.")
        }
        file.absolutePath
    }

actual fun canInstallAppUpdates(): Boolean = true

actual fun openInstallPermissionSettings() {}

/** Deja corriendo un script que espera a que la app se cierre, instala encima (solo barra de progreso) y la abre. */
actual fun installAppUpdate(path: String) {
    val exe = installedExe() ?: return
    val dir = File(path).parentFile
    val script = File(dir, "actualizar.cmd")
    // chcp 65001: sin eso, una carpeta de usuario con tilde o eñe no se encuentra.
    script.writeText(
        listOf(
            "@echo off",
            "chcp 65001 >nul",
            "timeout /t 3 /nobreak >nul",
            "msiexec /i \"$path\" /passive /norestart /l*v \"${File(dir, "install.log").absolutePath}\"",
            "start \"\" \"$exe\"",
            "exit",
        ).joinToString("\r\n"),
    )
    ProcessBuilder("cmd.exe", "/c", "start", "\"\"", "/min", script.absolutePath).directory(dir).start()
    // Guarda la cola y suelta el reproductor antes de cerrar.
    runCatching { getKoin().get<MediaPlayerHandler>().release() }
    Thread.sleep(500)
    exitProcess(0)
}
