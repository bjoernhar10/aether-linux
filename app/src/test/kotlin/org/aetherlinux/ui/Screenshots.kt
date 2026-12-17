package org.aetherlinux.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import java.io.File

/**
 * Speichert Bildschirmfotos der UI-Tests, wenn `-Paether.screenshots=<dir>`
 * gesetzt ist (Sichtprüfung von Layouts ohne Gerät). Ohne die Eigenschaft
 * wird nichts geschrieben.
 */
object Screenshots {
    private val dir: File? = System.getProperty("aether.screenshots")?.let(::File)

    fun capture(rule: ComposeContentTestRule, name: String) {
        val target = dir ?: return
        rule.waitForIdle()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        target.mkdirs()
        File(target, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
