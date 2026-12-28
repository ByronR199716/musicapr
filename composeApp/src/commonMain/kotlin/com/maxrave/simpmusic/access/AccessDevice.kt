package com.maxrave.simpmusic.access

/** Identificador estable del dispositivo. Cadena vacía si la plataforma no lo da. */
expect fun accessDeviceId(): String

/** Nombre legible del dispositivo, para mostrarlo en el panel admin. */
expect fun accessDeviceName(): String

/**
 * El código que el cliente ya usaba en la SpotMusic de PC anterior, para que al actualizarse no tenga que
 * escribirlo otra vez. Vacío si no hay.
 */
expect fun previousAppAccessCode(): String
