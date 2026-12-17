package org.aetherlinux.ui.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Bildschirm-Symbol für die Navigation (material-icons-core enthält keines). */
val DesktopIcon: ImageVector = ImageVector.Builder("Desktop", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        // Monitor mit Rahmen (gerade Füllregel: innen ausgespart), Fuß
        moveTo(3f, 4f); lineTo(21f, 4f); lineTo(21f, 16f); lineTo(3f, 16f); close()
        moveTo(5f, 6f); lineTo(5f, 14f); lineTo(19f, 14f); lineTo(19f, 6f); close()
        moveTo(10f, 16f); lineTo(14f, 16f); lineTo(14f, 19f); lineTo(10f, 19f); close()
        moveTo(7f, 19f); lineTo(17f, 19f); lineTo(17f, 21f); lineTo(7f, 21f); close()
    }
}.build()
