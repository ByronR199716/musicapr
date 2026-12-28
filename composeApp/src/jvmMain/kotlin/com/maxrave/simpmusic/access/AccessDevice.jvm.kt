package com.maxrave.simpmusic.access

import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences

// El identificador que Windows da a cada instalación (MachineGuid), mezclado para no enviar el original.
// Es el mismo aunque se reinstale la app o se borren sus datos, así la PC no ocupa otro lugar del código.
private val windowsDeviceId: String by lazy {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return@lazy ""
    runCatching {
        // /reg:64: MachineGuid solo existe en el registro de 64 bits.
        val process =
            ProcessBuilder("reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid", "/reg:64")
                .redirectErrorStream(true)
                .start()
        val guid =
            process.inputStream
                .bufferedReader()
                .use { it.readText() }
                .substringAfter("REG_SZ", "")
                .trim()
        process.waitFor(5, TimeUnit.SECONDS)
        if (guid.isBlank()) {
            ""
        } else {
            "pc-" +
                MessageDigest
                    .getInstance("SHA-256")
                    .digest("spotmusic:$guid".toByteArray())
                    .joinToString("") { "%02x".format(it) }
                    // 32 letras, igual que la SpotMusic de PC anterior: al actualizarse sigue siendo el mismo equipo.
                    .take(32)
        }
    }.getOrDefault("")
}

// Vacío fuera de Windows (o si no se pudo leer): AccessController genera uno y lo guarda.
actual fun accessDeviceId(): String = windowsDeviceId

actual fun accessDeviceName(): String {
    val os = System.getProperty("os.name") ?: "Escritorio"
    val tail = windowsDeviceId.takeLast(4).uppercase()
    return if (tail.isEmpty()) "PC · $os" else "PC · $os ($tail)"
}

// La SpotMusic anterior guardaba su acceso en las preferencias de Java (registro del usuario).
actual fun previousAppAccessCode(): String =
    runCatching {
        val root = Preferences.userRoot()
        if (root.nodeExists("ec/spotmusic/access")) root.node("ec/spotmusic/access").get("code", "") else ""
    }.getOrDefault("")
