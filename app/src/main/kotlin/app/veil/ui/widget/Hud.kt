package app.veil.ui.widget

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.veil.ui.theme.Veil

private val ButtonShape = CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp)

/** Filled primary action. */
@Composable
fun HudButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        enabled = enabled,
        shape = ButtonShape
    ) { Text(text.uppercase(), letterSpacing = 1.5.sp) }
}

/** Outlined secondary action. */
@Composable
fun HudOutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        enabled = enabled,
        shape = CutCornerShape(0.dp),
        border = BorderStroke(1.dp, if (enabled) Veil.accent else Veil.palette.line)
    ) { Text(text.uppercase(), letterSpacing = 1.5.sp) }
}

/** Text with the offset colour ghosts of a glitching display. Read aloud once. */
@Composable
fun GlitchText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    Box(modifier.semantics(mergeDescendants = true) { contentDescription = text; heading() }) {
        listOf(
            Veil.palette.glitch to 2f,
            Veil.accent to -2f,
            MaterialTheme.colorScheme.onBackground to 0f
        ).forEach { (color, shift) ->
            Text(
                text,
                style = style,
                color = color,
                modifier = Modifier
                    .clearAndSetSemantics { }
                    .graphicsLayer { translationX = shift * density }
            )
        }
    }
}

/** Slanted warning stripes. */
@Composable
fun HazardStripes(modifier: Modifier = Modifier, color: Color = Veil.palette.warning) {
    Box(
        modifier.height(8.dp).drawBehind {
            val step = 12.dp.toPx()
            val bar = 6.dp.toPx()
            clipRect {
                var x = -size.height
                while (x < size.width) {
                    drawPath(Path().apply {
                        moveTo(x, size.height); lineTo(x + size.height, 0f)
                        lineTo(x + size.height + bar, 0f); lineTo(x + bar, size.height); close()
                    }, color)
                    x += step
                }
            }
        }
    )
}

/** Inverted slab that opens a section, with stripes running to the edge. */
@Composable
fun SectionTag(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            letterSpacing = 2.sp,
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .semantics { heading() }
                .background(MaterialTheme.colorScheme.onBackground)
                .padding(horizontal = 10.dp, vertical = 3.dp)
        )
        HazardStripes(Modifier.width(96.dp))
    }
}

/** Small filled sticker, for states such as VERIFIED. */
@Composable
fun StatusTag(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.background,
        modifier = modifier.background(color).padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

/** Bordered block; [color] tints the frame and a faint fill of the same hue. */
@Composable
fun HudPanel(
    modifier: Modifier = Modifier,
    color: Color = Veil.palette.line,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Veil.palette.panel)
            .border(1.dp, color)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

/** Corner brackets, as drawn around a selected target. */
fun Modifier.brackets(color: Color): Modifier = drawBehind {
    val arm = 12.dp.toPx()
    val width = 3.dp.toPx()
    fun line(a: Offset, b: Offset) = drawLine(color, a, b, width)
    line(Offset(0f, 0f), Offset(arm, 0f)); line(Offset(0f, 0f), Offset(0f, arm))
    line(Offset(size.width, size.height), Offset(size.width - arm, size.height))
    line(Offset(size.width, size.height), Offset(size.width, size.height - arm))
}
