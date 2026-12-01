package app.edroid.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Number of scallops around the badge, matching Material's verified badge. */
private const val LOBES = 12

/** Viewport centre of the badge. */
private const val CENTER = 12f

/** Radius at the tip of each scallop. */
private const val OUTER_RADIUS = 11.5f

/** Radius at the notch between two scallops. */
private const val INNER_RADIUS = 9.6f

/**
 * The solid scalloped silhouette of Material's verified badge, with nothing cut out, so any glyph
 * (a cross for a missing permission, say) can be drawn on top in a contrasting colour.
 */
val ScallopedBadgeIcon: ImageVector = ImageVector.Builder(
    name = "ScallopedBadge",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(fill = SolidColor(Color.Black)) {
        val step = 2 * PI / LOBES

        /** Point at [radius] from the centre, [angle] radians clockwise from the top. */
        fun point(radius: Float, angle: Double) =
            (CENTER + radius * sin(angle)).toFloat() to (CENTER - radius * cos(angle)).toFloat()

        val (startX, startY) = point(INNER_RADIUS, -step / 2)
        moveTo(startX, startY)

        // Each scallop bulges through its tip and lands on the next notch.
        repeat(LOBES) { i ->
            val (tipX, tipY) = point(OUTER_RADIUS * 2 - INNER_RADIUS, i * step)
            val (notchX, notchY) = point(INNER_RADIUS, i * step + step / 2)
            quadTo(tipX, tipY, notchX, notchY)
        }

        close()
    }
}.build()
