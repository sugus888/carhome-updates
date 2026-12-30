package app.carhome

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** The width the strip is drawn for; it is shown smaller as a whole, [STRIP_WIDE] wide. */
const val PANEL_WIDTH = 560

/** The strip's place, always at the far left, on a screen 720 units high. */
const val STRIP_WIDE = 380

/** How far the strip's picture runs on over its neighbour, fading out, so that no line shows between the two. */
const val STRIP_FADE = 24

/** [STRIP_FADE] in the strip's own units. */
const val PANEL_FADE = STRIP_FADE * PANEL_WIDTH / STRIP_WIDE

/** Lets the right edge, [PANEL_FADE] wide, melt into whatever lies beneath. */
fun Modifier.fadeEdge() = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    val from = size.width - PANEL_FADE.dp.toPx()
    drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), from, size.width), blendMode = BlendMode.DstIn)
}
