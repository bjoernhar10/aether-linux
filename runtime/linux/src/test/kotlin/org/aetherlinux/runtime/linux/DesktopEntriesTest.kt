package org.aetherlinux.runtime.linux

import java.io.File
import java.nio.file.Files
import org.aetherlinux.rootfs.GuestFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopEntriesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun parsesLocalizedAndFilters() {
        val e = DesktopEntries.parse(
            "org.kde.kate.desktop", "/usr/share/applications/org.kde.kate.desktop",
            "# x\n[Desktop Entry]\nType=Application\nName=Kate\nName[de]=Kate-Editor\nComment[de]=Texteditor\nExec=kate -b %U\nCategories=Qt;KDE;Utility;\n\n[Desktop Action new]\nName=Neu\nExec=kate -n\n",
        )!!
        assertEquals("Kate-Editor", e.name)
        assertEquals("Texteditor", e.comment)
        assertEquals(listOf("Qt", "KDE", "Utility"), e.categories)
        assertNull(DesktopEntries.parse("a.desktop", "/a", "[Desktop Entry]\nType=Application\nName=A\nExec=a\nNoDisplay=true\n"))
        assertNull(DesktopEntries.parse("a.desktop", "/a", "[Desktop Entry]\nType=Application\nName=A\nExec=a\nOnlyShowIn=GNOME;\n"))
        assertNull(DesktopEntries.parse("a.desktop", "/a", "[Desktop Entry]\nType=Link\nName=A\nURL=x\n"))
    }

    @Test
    fun homeOverridesSystemAndSymlinksAreSkipped() {
        val root = tmp.newFolder("rootfs")
        val sys = File(root, "usr/share/applications").apply { mkdirs() }
        File(sys, "a.desktop").writeText("[Desktop Entry]\nType=Application\nName=A\nExec=a\n")
        File(sys, "b.desktop").writeText("[Desktop Entry]\nType=Application\nName=B\nExec=b\n")
        val secret = tmp.newFile("secret").apply { writeText("[Desktop Entry]\nType=Application\nName=Geheim\nExec=x\n") }
        Files.createSymbolicLink(File(sys, "c.desktop").toPath(), secret.toPath())
        val home = File(root, "home/aether/.local/share/applications").apply { mkdirs() }
        File(home, "b.desktop").writeText("[Desktop Entry]\nType=Application\nName=B\nExec=b\nHidden=true\n")
        val list = DesktopEntries.list(GuestFiles(root), "/home/aether")
        assertEquals(listOf("a.desktop"), list.map { it.id })
    }
}
