package com.maxrave.simpmusic.expect

// Musica Pr: un solo ícono (el de PremiumMusic). null oculta la opción en Ajustes.
actual fun currentAppIcon(): AppIconStyle? = null

actual fun setAppIcon(style: AppIconStyle) = Unit
