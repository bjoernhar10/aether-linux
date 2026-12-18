package org.aetherlinux.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Monochrome Linien-Symbole (24-dp-Raster, 1,8 dp Strich, runde Enden),
 * passend zu `Icons.Outlined.*` aus material-icons-core. Eigene Symbole statt
 * material-icons-extended: Das Paket ist sehr groß und enthält mehr als nötig.
 */
object AetherIcons {
    val Dashboard = icon("Dashboard") {
        roundRect(3.5f, 3.5f, 7f, 9f, 1.5f)
        roundRect(13.5f, 3.5f, 7f, 5f, 1.5f)
        roundRect(13.5f, 11.5f, 7f, 9f, 1.5f)
        roundRect(3.5f, 15.5f, 7f, 5f, 1.5f)
    }

    val Terminal = icon("Terminal") {
        roundRect(2.5f, 4f, 19f, 16f, 2.5f)
        moveTo(7f, 9f); lineTo(10f, 12f); lineTo(7f, 15f)
        moveTo(12.5f, 15f); lineTo(17f, 15f)
    }

    /** Terminal teilen: zwei Bereiche nebeneinander. */
    val SplitColumns = icon("SplitColumns") {
        roundRect(3f, 4f, 18f, 16f, 2f)
        moveTo(12f, 4f); lineTo(12f, 20f)
    }

    /** Terminal teilen: zwei Bereiche untereinander. */
    val SplitRows = icon("SplitRows") {
        roundRect(3f, 4f, 18f, 16f, 2f)
        moveTo(3f, 12f); lineTo(21f, 12f)
    }

    val Desktop = icon("Desktop") {
        roundRect(2.5f, 3.5f, 19f, 13f, 2f)
        moveTo(12f, 16.5f); lineTo(12f, 20.5f)
        moveTo(8f, 20.5f); lineTo(16f, 20.5f)
    }

    /** Linux-Instanzen: gestapelte Server-Einschübe. */
    val Instances = icon("Instances") {
        roundRect(3.5f, 3.5f, 17f, 7f, 1.5f)
        roundRect(3.5f, 13.5f, 17f, 7f, 1.5f)
        moveTo(7f, 7f); lineTo(7.01f, 7f)
        moveTo(7f, 17f); lineTo(7.01f, 17f)
        moveTo(11f, 7f); lineTo(17f, 7f)
        moveTo(11f, 17f); lineTo(17f, 17f)
    }

    val Folder = icon("Folder") {
        moveTo(3f, 7f)
        arcTo(2f, 2f, 0f, false, true, 5f, 5f)
        lineTo(9.5f, 5f); lineTo(11.5f, 7f); lineTo(19f, 7f)
        arcTo(2f, 2f, 0f, false, true, 21f, 9f)
        lineTo(21f, 17f)
        arcTo(2f, 2f, 0f, false, true, 19f, 19f)
        lineTo(5f, 19f)
        arcTo(2f, 2f, 0f, false, true, 3f, 17f)
        close()
    }

    val Files = Folder

    val File = icon("File") {
        moveTo(14f, 3f); lineTo(7f, 3f)
        arcTo(2f, 2f, 0f, false, false, 5f, 5f)
        lineTo(5f, 19f)
        arcTo(2f, 2f, 0f, false, false, 7f, 21f)
        lineTo(17f, 21f)
        arcTo(2f, 2f, 0f, false, false, 19f, 19f)
        lineTo(19f, 8f); close()
        moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
    }

    val FileText = icon("FileText") {
        moveTo(14f, 3f); lineTo(7f, 3f)
        arcTo(2f, 2f, 0f, false, false, 5f, 5f)
        lineTo(5f, 19f)
        arcTo(2f, 2f, 0f, false, false, 7f, 21f)
        lineTo(17f, 21f)
        arcTo(2f, 2f, 0f, false, false, 19f, 19f)
        lineTo(19f, 8f); close()
        moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
        moveTo(8.5f, 13f); lineTo(15.5f, 13f)
        moveTo(8.5f, 16.5f); lineTo(13f, 16.5f)
    }

    /** Symbolische Verknüpfung. */
    val Link = icon("Link") {
        moveTo(10f, 14f)
        arcTo(4f, 4f, 0f, false, false, 15.66f, 14f)
        lineTo(18.5f, 11.17f)
        arcTo(4f, 4f, 0f, false, false, 12.83f, 5.5f)
        lineTo(11.5f, 6.83f)
        moveTo(14f, 10f)
        arcTo(4f, 4f, 0f, false, false, 8.34f, 10f)
        lineTo(5.5f, 12.83f)
        arcTo(4f, 4f, 0f, false, false, 11.17f, 18.5f)
        lineTo(12.5f, 17.17f)
    }

    /** Sonstiger Dateityp (Socket, FIFO, Gerät). */
    val Special = icon("Special") {
        moveTo(12f, 3.5f); lineTo(20.5f, 12f); lineTo(12f, 20.5f); lineTo(3.5f, 12f); close()
    }

    /** Arbeitsspeicher: Chip mit Anschlüssen. */
    val Memory = icon("Memory") {
        roundRect(5.5f, 5.5f, 13f, 13f, 1.5f)
        roundRect(9f, 9f, 6f, 6f, 0.5f)
        moveTo(9f, 2.5f); lineTo(9f, 5.5f); moveTo(15f, 2.5f); lineTo(15f, 5.5f)
        moveTo(9f, 18.5f); lineTo(9f, 21.5f); moveTo(15f, 18.5f); lineTo(15f, 21.5f)
        moveTo(2.5f, 9f); lineTo(5.5f, 9f); moveTo(2.5f, 15f); lineTo(5.5f, 15f)
        moveTo(18.5f, 9f); lineTo(21.5f, 9f); moveTo(18.5f, 15f); lineTo(21.5f, 15f)
    }

    /** Datenträger. */
    val Storage = icon("Storage") {
        roundRect(3f, 13.5f, 18f, 7f, 2f)
        moveTo(3f, 15.5f); lineTo(6.5f, 4.8f)
        arcTo(2f, 2f, 0f, false, true, 8.4f, 3.5f)
        lineTo(15.6f, 3.5f)
        arcTo(2f, 2f, 0f, false, true, 17.5f, 4.8f)
        lineTo(21f, 15.5f)
        moveTo(7f, 17f); lineTo(7.01f, 17f)
    }

    /** Runtime (PRoot): Prozessor-Aktivität als Pulslinie. */
    val Runtime = icon("Runtime") {
        moveTo(2.5f, 12f); lineTo(6.5f, 12f); lineTo(9f, 5f); lineTo(14f, 19f); lineTo(16.5f, 12f); lineTo(21.5f, 12f)
    }

    val Stop = icon("Stop") { roundRect(6f, 6f, 12f, 12f, 2f) }

    val Apps = icon("Apps") {
        roundRect(4f, 4f, 7f, 7f, 1.5f); roundRect(13f, 4f, 7f, 7f, 1.5f)
        roundRect(4f, 13f, 7f, 7f, 1.5f); roundRect(13f, 13f, 7f, 7f, 1.5f)
    }

    val Play = icon("Play") {
        moveTo(7.5f, 4.8f); lineTo(19f, 12f); lineTo(7.5f, 19.2f); close()
    }

    val Restart = icon("Restart") {
        moveTo(20f, 12f)
        arcTo(8f, 8f, 0f, true, true, 17.3f, 6f)
        moveTo(20f, 3.5f); lineTo(20f, 7.5f); lineTo(16f, 7.5f)
    }

    /** Sicherung: Archivbox. */
    val Backup = icon("Backup") {
        roundRect(3f, 4f, 18f, 4.5f, 1f)
        moveTo(4.5f, 8.5f); lineTo(4.5f, 18.5f)
        arcTo(1.5f, 1.5f, 0f, false, false, 6f, 20f)
        lineTo(18f, 20f)
        arcTo(1.5f, 1.5f, 0f, false, false, 19.5f, 18.5f)
        lineTo(19.5f, 8.5f)
        moveTo(10f, 12.5f); lineTo(14f, 12.5f)
    }

    val Upload = icon("Upload") {
        moveTo(12f, 15f); lineTo(12f, 3.5f)
        moveTo(7.5f, 8f); lineTo(12f, 3.5f); lineTo(16.5f, 8f)
        moveTo(4f, 15f); lineTo(4f, 18.5f)
        arcTo(2f, 2f, 0f, false, false, 6f, 20.5f)
        lineTo(18f, 20.5f)
        arcTo(2f, 2f, 0f, false, false, 20f, 18.5f)
        lineTo(20f, 15f)
    }

    val Download = icon("Download") {
        moveTo(12f, 3.5f); lineTo(12f, 15f)
        moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
        moveTo(4f, 15f); lineTo(4f, 18.5f)
        arcTo(2f, 2f, 0f, false, false, 6f, 20.5f)
        lineTo(18f, 20.5f)
        arcTo(2f, 2f, 0f, false, false, 20f, 18.5f)
        lineTo(20f, 15f)
    }

    val FolderAdd = icon("FolderAdd") {
        moveTo(3f, 7f)
        arcTo(2f, 2f, 0f, false, true, 5f, 5f)
        lineTo(9.5f, 5f); lineTo(11.5f, 7f); lineTo(19f, 7f)
        arcTo(2f, 2f, 0f, false, true, 21f, 9f)
        lineTo(21f, 17f)
        arcTo(2f, 2f, 0f, false, true, 19f, 19f)
        lineTo(5f, 19f)
        arcTo(2f, 2f, 0f, false, true, 3f, 17f)
        close()
        moveTo(12f, 10f); lineTo(12f, 16f)
        moveTo(9f, 13f); lineTo(15f, 13f)
    }

    val ArrowUp = icon("ArrowUp") {
        moveTo(12f, 19.5f); lineTo(12f, 4.5f)
        moveTo(6f, 10.5f); lineTo(12f, 4.5f); lineTo(18f, 10.5f)
    }

    val ChevronRight = icon("ChevronRight") { moveTo(9.5f, 6f); lineTo(15.5f, 12f); lineTo(9.5f, 18f) }

    /** Verborgene Dateien anzeigen. */
    val Eye = icon("Eye") {
        moveTo(2.5f, 12f)
        curveTo(4.5f, 7.5f, 8f, 5f, 12f, 5f)
        curveTo(16f, 5f, 19.5f, 7.5f, 21.5f, 12f)
        curveTo(19.5f, 16.5f, 16f, 19f, 12f, 19f)
        curveTo(8f, 19f, 4.5f, 16.5f, 2.5f, 12f)
        close()
        moveTo(15f, 12f)
        arcTo(3f, 3f, 0f, true, true, 9f, 12f)
        arcTo(3f, 3f, 0f, true, true, 15f, 12f)
    }

    val Copy = icon("Copy") {
        roundRect(8.5f, 8.5f, 12f, 12f, 2f)
        moveTo(15.5f, 8.5f); lineTo(15.5f, 5.5f)
        arcTo(2f, 2f, 0f, false, false, 13.5f, 3.5f)
        lineTo(5.5f, 3.5f)
        arcTo(2f, 2f, 0f, false, false, 3.5f, 5.5f)
        lineTo(3.5f, 13.5f)
        arcTo(2f, 2f, 0f, false, false, 5.5f, 15.5f)
        lineTo(8.5f, 15.5f)
    }

    val Keyboard = icon("Keyboard") {
        roundRect(2.5f, 6f, 19f, 12f, 2f)
        moveTo(6f, 9.5f); lineTo(6.01f, 9.5f); moveTo(9.33f, 9.5f); lineTo(9.34f, 9.5f)
        moveTo(12.66f, 9.5f); lineTo(12.67f, 9.5f); moveTo(16f, 9.5f); lineTo(16.01f, 9.5f)
        moveTo(8f, 14.5f); lineTo(16f, 14.5f)
    }

    /** Information: eingekreistes i. */
    val Info = icon("Info") {
        moveTo(21f, 12f)
        arcTo(9f, 9f, 0f, true, true, 3f, 12f)
        arcTo(9f, 9f, 0f, true, true, 21f, 12f)
        moveTo(12f, 11f); lineTo(12f, 16.5f)
        moveTo(12f, 7.5f); lineTo(12.01f, 7.5f)
    }

    /** Diagnose / Kompatibilität: Häkchen im Schild. */
    val Shield = icon("Shield") {
        moveTo(12f, 3f); lineTo(19.5f, 6f); lineTo(19.5f, 11.5f)
        curveTo(19.5f, 16f, 16.3f, 19.6f, 12f, 21f)
        curveTo(7.7f, 19.6f, 4.5f, 16f, 4.5f, 11.5f)
        lineTo(4.5f, 6f); close()
        moveTo(8.8f, 12f); lineTo(11f, 14.2f); lineTo(15.3f, 9.8f)
    }

    val Warning = icon("Warning") {
        moveTo(10.3f, 4.2f)
        lineTo(2.6f, 17.5f)
        arcTo(2f, 2f, 0f, false, false, 4.3f, 20.5f)
        lineTo(19.7f, 20.5f)
        arcTo(2f, 2f, 0f, false, false, 21.4f, 17.5f)
        lineTo(13.7f, 4.2f)
        arcTo(2f, 2f, 0f, false, false, 10.3f, 4.2f)
        close()
        moveTo(12f, 9.5f); lineTo(12f, 13.5f)
        moveTo(12f, 17f); lineTo(12.01f, 17f)
    }

    /** Vollbild: vier Ecken nach außen. */
    val Fullscreen = icon("Fullscreen") {
        moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
        moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
        moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
    }

    /** Vollbild beenden: vier Ecken nach innen. */
    val FullscreenExit = icon("FullscreenExit") {
        moveTo(9f, 4f); lineTo(9f, 9f); lineTo(4f, 9f)
        moveTo(15f, 4f); lineTo(15f, 9f); lineTo(20f, 9f)
        moveTo(15f, 20f); lineTo(15f, 15f); lineTo(20f, 15f)
        moveTo(9f, 20f); lineTo(9f, 15f); lineTo(4f, 15f)
    }

    /** Eingabemodus: Maus. */
    val Mouse = icon("Mouse") {
        roundRect(6.5f, 3f, 11f, 18f, 5.5f)
        moveTo(12f, 7f); lineTo(12f, 10f)
    }

    /** Auflösung: Rahmen mit Größenpfeil. */
    val Resolution = icon("Resolution") {
        roundRect(3f, 5f, 18f, 14f, 2f)
        moveTo(8f, 15f); lineTo(16f, 9f)
        moveTo(12.5f, 9f); lineTo(16f, 9f); lineTo(16f, 12.5f)
    }

    /** Zoom: Lupe mit Plus. */
    val Zoom = icon("Zoom") {
        moveTo(17f, 10.5f)
        arcTo(6.5f, 6.5f, 0f, true, true, 4f, 10.5f)
        arcTo(6.5f, 6.5f, 0f, true, true, 17f, 10.5f)
        moveTo(15.2f, 15.2f); lineTo(20.5f, 20.5f)
        moveTo(10.5f, 8f); lineTo(10.5f, 13f); moveTo(8f, 10.5f); lineTo(13f, 10.5f)
    }

    /** Grafikmodus: Chip. */
    val Gpu = icon("Gpu") {
        roundRect(6f, 6f, 12f, 12f, 1.5f)
        roundRect(9.5f, 9.5f, 5f, 5f, 0.8f)
        moveTo(9f, 3f); lineTo(9f, 6f); moveTo(15f, 3f); lineTo(15f, 6f)
        moveTo(9f, 18f); lineTo(9f, 21f); moveTo(15f, 18f); lineTo(15f, 21f)
        moveTo(3f, 9f); lineTo(6f, 9f); moveTo(3f, 15f); lineTo(6f, 15f)
        moveTo(18f, 9f); lineTo(21f, 9f); moveTo(18f, 15f); lineTo(21f, 15f)
    }

    /** Audio: Lautsprecher mit Schallwellen. */
    val Speaker = icon("Speaker") {
        moveTo(4f, 9.5f); lineTo(7.5f, 9.5f); lineTo(12f, 5.5f); lineTo(12f, 18.5f); lineTo(7.5f, 14.5f); lineTo(4f, 14.5f); close()
        moveTo(15.5f, 9f); curveTo(16.8f, 10.5f, 16.8f, 13.5f, 15.5f, 15f)
        moveTo(18f, 6.5f); curveTo(20.8f, 9.5f, 20.8f, 14.5f, 18f, 17.5f)
    }

    /** Audio stumm: Lautsprecher mit Kreuz. */
    val SpeakerOff = icon("SpeakerOff") {
        moveTo(4f, 9.5f); lineTo(7.5f, 9.5f); lineTo(12f, 5.5f); lineTo(12f, 18.5f); lineTo(7.5f, 14.5f); lineTo(4f, 14.5f); close()
        moveTo(15.5f, 9.5f); lineTo(20.5f, 14.5f); moveTo(20.5f, 9.5f); lineTo(15.5f, 14.5f)
    }

    /** Leiste ausblenden / einblenden. */
    val ChevronUp = icon("ChevronUp") { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) }
    val ChevronDown = icon("ChevronDown") { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) }

    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    private fun PathBuilder.roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
        moveTo(x + r, y)
        lineTo(x + w - r, y)
        arcTo(r, r, 0f, false, true, x + w, y + r)
        lineTo(x + w, y + h - r)
        arcTo(r, r, 0f, false, true, x + w - r, y + h)
        lineTo(x + r, y + h)
        arcTo(r, r, 0f, false, true, x, y + h - r)
        lineTo(x, y + r)
        arcTo(r, r, 0f, false, true, x + r, y)
        close()
    }
}
