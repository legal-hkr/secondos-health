package sh.hnet.watch.health.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import androidx.graphics.shapes.transformed
import kotlin.math.min

/**
 * A round shape with a wavy edge of [waves] waves – one of Material's "cookies" (design SPEC §3.1 and §3.4: twelve
 * waves for the day in bloom, nine for a goal's congratulation). Wear's Material has no such shapes of its own, they belong
 * to Material for phones; it is built on the shapes library, though, and this is cut with that, by Material's own
 * measures for them: a star of as many points, its inner radius eight tenths of the outer, every corner rounded by
 * half – and, as Material's, brought to the size of its box: the rounding takes the points' tips, and the star alone
 * would stand a tenth short of the size it is given (review). A wave points up.
 */
class ScallopShape(waves: Int) : Shape {
    // The star's first point is at three o'clock: turned to twelve, then fitted into the square from 0 to 1
    private val polygon = RoundedPolygon.star(numVerticesPerRadius = waves, innerRadius = INNER, rounding = CornerRounding(ROUNDING))
        .transformed(android.graphics.Matrix().apply { setRotate(-90f) })
        .normalized()

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        // To the box's smaller side, in its middle
        val side = min(size.width, size.height)
        val matrix = Matrix().apply {
            translate((size.width - side) / 2, (size.height - side) / 2)
            scale(side, side)
        }
        return Outline.Generic(polygon.toPath().asComposePath().apply { transform(matrix) })
    }

    private companion object {
        const val INNER = 0.8f
        const val ROUNDING = 0.5f
    }
}
