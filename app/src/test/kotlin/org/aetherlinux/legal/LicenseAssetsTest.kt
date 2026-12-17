package org.aetherlinux.legal

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Die der APK beiliegenden Lizenztexte (assets/licenses) müssen mit den
 * Originalen im Repository übereinstimmen, damit sie nicht veralten.
 */
class LicenseAssetsTest {
    private val project = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
    private val assets = File(project, "app/src/main/assets/licenses")

    @Test
    fun bundledLicenseTextsMatchRepositoryOriginals() {
        val pairs = mapOf(
            "GPL-3.0.txt" to "LICENSE",
            "GPL-2.0-PRoot.txt" to "third_party/proot/COPYING",
            "LGPL-3.0-talloc.txt" to "third_party/talloc/COPYING.LGPL-3",
            "OFL-1.1-JetBrainsMono.txt" to "third_party/fonts/jetbrains-mono-nerd-font/OFL.txt",
            "Termux-terminal.md" to "third_party/termux-terminal/LICENSE-termux-app.md",
        )
        for ((asset, original) in pairs) {
            assertArrayEquals(asset, File(project, original).readBytes(), File(assets, asset).readBytes())
        }
    }

    @Test
    fun permissiveLicenseTextsArePresent() {
        assertTrue(File(assets, "Apache-2.0.txt").readText().contains("Apache License"))
        assertTrue(File(assets, "NOTICE-Apache-Commons.txt").readText().contains("Apache Software Foundation"))
        assertTrue(File(assets, "BouncyCastle.txt").readText().contains("Bouncy Castle"))
    }
}
