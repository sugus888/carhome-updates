package app.carhome

import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** The width the strip is drawn for. Narrower, it shrinks as a whole; wider, it gets more room. */
const val PANEL_WIDTH = 560
private const val PANEL_LEAST = 380
/** The map keeps at least this part of the screen. */
private const val MAP_LEAST = 0.38f
private const val SNAP = 18

/** The strip's width for a screen [total] units wide, held to what both sides need and drawn to the usual and the equal split. */
fun panelWidth(wanted: Int, total: Int, snap: Boolean = false): Int {
    val most = maxOf(PANEL_LEAST, (total * (1 - MAP_LEAST)).toInt())
    val at = wanted.coerceIn(PANEL_LEAST, most)
    return if (!snap) at else listOf(total / 2, PANEL_WIDTH).filter { it <= most }.minByOrNull { abs(it - at) }?.takeIf { abs(it - at) <= SNAP } ?: at
}

/**
 * The bar between strip and map: drag it to share the screen out, tap it twice for two equal halves.
 * [now] and the widths given to [move] and [done] are units of a screen 720 high, of which [px] pixels make one.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Divider(now: Int, total: Int, px: Float, modifier: Modifier, move: (Int) -> Unit, done: (Int) -> Unit) {
    val at by rememberUpdatedState(now)
    val grab = remember { floatArrayOf(0f, 0f) }
    val tapped = remember { longArrayOf(0) }
    var held by remember { mutableStateOf(false) }
    // The bar moves under the finger, so only the place on the screen tells how far it went
    Box(modifier.pointerInteropFilter { e ->
        fun wanted() = panelWidth((grab[1] + (e.rawX - grab[0]) / px).roundToInt(), total, snap = true)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                grab[0] = e.rawX
                grab[1] = at.toFloat()
                held = true
            }
            MotionEvent.ACTION_MOVE -> if (abs(e.rawX - grab[0]) > 6 * px) move(wanted())
            MotionEvent.ACTION_UP -> {
                held = false
                if (abs(e.rawX - grab[0]) > 6 * px) done(wanted())
                else if (e.eventTime - tapped[0] < 400) done(panelWidth(total / 2, total))
                else tapped[0] = e.eventTime
            }
            MotionEvent.ACTION_CANCEL -> {
                held = false
                done(at)
            }
        }
        true
    }, Alignment.Center) {
        Box(Modifier.size(if (held) 10.dp else 7.dp, 110.dp).clip(RoundedCornerShape(5.dp)).background(if (held) colors.accent else if (dark) Color(0xB3FFFFFF) else Color(0x99203040)))
    }
}
