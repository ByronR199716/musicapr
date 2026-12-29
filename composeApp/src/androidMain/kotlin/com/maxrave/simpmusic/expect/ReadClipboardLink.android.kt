package com.maxrave.simpmusic.expect

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassifier
import org.koin.mp.KoinPlatform.getKoin

actual fun readClipboardLink(onlyIfLooksLikeLink: Boolean): String? =
    runCatching {
        val context: Context = getKoin().get()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        if (onlyIfLooksLikeLink) {
            // Leer la descripción no muestra ningún aviso.
            val description = clipboard.primaryClipDescription ?: return null
            if (!description.hasMimeType("text/*")) return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                description.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE &&
                description.getConfidenceScore(TextClassifier.TYPE_URL) <= 0f
            ) {
                return null
            }
        }
        clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.let { it.text ?: it.uri?.toString() }
            ?.toString()
    }.getOrNull()
