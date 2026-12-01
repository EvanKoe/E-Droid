package app.edroid.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** A filled folder with a downward arrow cut out of it (the Material icon set has none). */
val FolderDownloadIcon: ImageVector = ImageVector.Builder(
    name = "FolderDownload",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        // Folder body with its tab.
        moveTo(10f, 4f)
        horizontalLineTo(4f)
        curveTo(2.9f, 4f, 2f, 4.9f, 2f, 6f)
        verticalLineTo(18f)
        curveTo(2f, 19.1f, 2.9f, 20f, 4f, 20f)
        horizontalLineTo(20f)
        curveTo(21.1f, 20f, 22f, 19.1f, 22f, 18f)
        verticalLineTo(8f)
        curveTo(22f, 6.9f, 21.1f, 6f, 20f, 6f)
        horizontalLineTo(12f)
        close()
        // Arrow, cut out by the even-odd fill.
        moveTo(11f, 9f)
        horizontalLineTo(13f)
        verticalLineTo(13f)
        horizontalLineTo(16f)
        lineTo(12f, 17f)
        lineTo(8f, 13f)
        horizontalLineTo(11f)
        close()
    }
}.build()
