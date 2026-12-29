package com.maxrave.simpmusic.expect

import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

actual fun readClipboardLink(onlyIfLooksLikeLink: Boolean): String? =
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
    }.getOrNull()
