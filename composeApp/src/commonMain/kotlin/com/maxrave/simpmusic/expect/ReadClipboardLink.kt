package com.maxrave.simpmusic.expect

/**
 * Musica Pr: el texto copiado, o null si no hay. Con [onlyIfLooksLikeLink], Android dice antes si lo
 * copiado parece un enlace y, si no, no se lee: así el aviso "SpotMusic pegó desde…" no sale por nada.
 */
expect fun readClipboardLink(onlyIfLooksLikeLink: Boolean): String?
