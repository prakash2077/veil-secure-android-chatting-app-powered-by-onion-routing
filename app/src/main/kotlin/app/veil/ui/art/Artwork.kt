package app.veil.ui.art

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.veil.ui.theme.Veil
import kotlin.math.max

/** Stands for the theme accent inside the artwork tables. Fully transparent, so never a real fill. */
internal const val ACCENT = 0x00ACCE55L

internal data class Spin(val degrees: Float, val x: Float, val y: Float)
internal data class Dash(val on: Float, val off: Float)

internal sealed interface Op

internal data class Shape(
    val data: String,
    val fill: Long? = null,
    val stroke: Long? = null,
    val width: Float = 1f,
    val alpha: Float = 1f,
    val dash: Dash? = null,
    val spin: Spin? = null
) : Op {
    val path: Path by lazy { PathParser().parsePathString(data).toPath() }
}

internal data class Label(
    val text: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val color: Long,
    val bold: Boolean = false,
    val centered: Boolean = false,
    val spin: Spin? = null
) : Op

internal class Artwork(val width: Float, val height: Float, val ops: List<Op>)

/**
 * Draws [art] scaled to fill the width. [labels] replaces sample wording in the drawing with live
 * values; [crop] fills the whole box instead, trimming whatever overflows (used for backdrops).
 * A null [description] marks the drawing as decoration.
 */
@Composable
internal fun ArtworkView(
    art: Artwork,
    modifier: Modifier = Modifier,
    description: String? = null,
    labels: Map<String, String> = emptyMap(),
    crop: Boolean = false
) {
    val accent = Veil.accent
    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    }
    val sized = if (crop) modifier else modifier.aspectRatio(art.width / art.height)
    Canvas(
        sized
            .clipToBounds()
            .then(
                if (description == null) Modifier.clearAndSetSemantics { }
                else Modifier.semantics { contentDescription = description }
            )
    ) {
        val scale = if (crop) max(size.width / art.width, size.height / art.height) else size.width / art.width
        withTransform({
            // Backdrops stay anchored to the bottom edge, where their skyline is.
            if (crop) translate((size.width - art.width * scale) / 2f, size.height - art.height * scale)
            scale(scale, scale, Offset.Zero)
        }) {
            art.ops.forEach { op ->
                when (op) {
                    is Shape -> spun(op.spin) { drawShape(op, accent) }
                    is Label -> spun(op.spin) {
                        paint.color = resolve(op.color, accent).toArgb()
                        paint.textSize = op.size
                        paint.typeface = android.graphics.Typeface.create(
                            android.graphics.Typeface.MONOSPACE,
                            if (op.bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
                        )
                        paint.textAlign = if (op.centered) android.graphics.Paint.Align.CENTER
                        else android.graphics.Paint.Align.LEFT
                        drawContext.canvas.nativeCanvas.drawText(labels[op.text] ?: op.text, op.x, op.y, paint)
                    }
                }
            }
        }
    }
}

private fun resolve(value: Long, accent: Color): Color = if (value == ACCENT) accent else Color(value)

private inline fun DrawScope.spun(spin: Spin?, crossinline block: DrawScope.() -> Unit) {
    if (spin == null) block() else withTransform({
        rotate(spin.degrees, Offset(spin.x, spin.y))
    }) { block() }
}

private fun DrawScope.drawShape(shape: Shape, accent: Color) {
    shape.fill?.let { drawPath(shape.path, resolve(it, accent), alpha = shape.alpha) }
    shape.stroke?.let {
        drawPath(
            shape.path,
            resolve(it, accent),
            alpha = shape.alpha,
            style = Stroke(
                width = shape.width,
                pathEffect = shape.dash?.let { dash ->
                    PathEffect.dashPathEffect(floatArrayOf(dash.on, dash.off))
                }
            )
        )
    }
}
