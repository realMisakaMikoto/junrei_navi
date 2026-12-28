package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.WorkColors

/** A sign closer to the card than this has an edge drawn around it, or nobody would see where it ends. */
private const val PLAIN_EDGE_CONTRAST = 1.6

/** A legible blue for the sign and timeline when the operator supplies no colour. */
internal val defaultTransitBlue = Color(0xFF1765B5)
private val EDGE = 1.dp
private val ROOM_ABOVE_WORDS = 2.dp

/**
 * The name of a line on a sign in its colours, as it hangs in the stations and as the line is drawn
 * on the map. An uncoloured line uses the transit blue. Names are never cut: they are what to look for.
 */
@Composable
internal fun LineBadge(
    name: String,
    paint: LinePaint?,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val c = LocalAppColors.current
    val ground = paint?.let { Color(it.ground) } ?: defaultTransitBlue
    val needsEdge = paint != null && WorkColors.contrast(ground.toArgb(), c.surface.toArgb()) < PLAIN_EDGE_CONTRAST
    Text(
        name,
        color = paint?.let { Color(it.words) } ?: Color.White,
        style = style,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .background(ground, Shapes.badge)
            .then(if (needsEdge) Modifier.border(BorderStroke(EDGE, c.inkFaint), Shapes.badge) else Modifier)
            .padding(horizontal = Space.xs, vertical = ROOM_ABOVE_WORDS),
    )
}
