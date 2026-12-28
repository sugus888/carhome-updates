package app.carhome

import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Colours, light and backdrop; every tap shows at once and is kept. */
@Composable
fun LookSheet(settings: () -> Unit, close: () -> Unit) = Column(
    Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}.padding(20.dp), Arrangement.spacedBy(14.dp),
) {
    val config by Car.config.collectAsState()
    Row(Modifier.fillMaxWidth().height(68.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        T("ปรับแต่งหน้าจอ", 28, Modifier.weight(1f), weight = 600)
        Box(Modifier.size(68.dp).tile(colors.card, onClick = settings), Alignment.Center) { Icon(R.drawable.ic_settings, 34, colors.ink, "ตั้งค่า") }
        Box(Modifier.size(68.dp).tile(colors.card, onClick = close), Alignment.Center) { Icon(R.drawable.ic_x, 34, colors.ink, "ปิด") }
    }
    Swatches("สีปุ่มและวงแหวน", Paint.accents, config.accent) { v -> Car.edit { it.copy(accent = v) } }
    Swatches("สีไฟใต้ท้องรถ", Paint.entries, config.glow) { v -> Car.edit { it.copy(glow = v) } }
    T("ฉากหลัง", 21, color = colors.sub)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Backdrop.entries.forEach { b ->
            val shape = RoundedCornerShape(18.dp)
            Box(
                Modifier.weight(1f).widthIn(max = 360.dp).height(150.dp).clip(shape)
                    .border(if (b == config.backdrop) 4.dp else 1.dp, if (b == config.backdrop) colors.accent else colors.track, shape)
                    .clickable { Car.edit { it.copy(backdrop = b) } },
            ) {
                Image(painterResource(if (dark) b.night else b.day), null, Modifier.fillMaxSize(), BiasAlignment(0f, -0.45f), ContentScale.Crop)
                T(b.label, 21, Modifier.align(Alignment.BottomStart).padding(16.dp, 10.dp), weight = 600)
            }
        }
    }
    T("แสงหน้าจอ", 21, color = colors.sub)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ThemeMode.entries.forEach { m ->
            val on = m == config.theme
            Box(Modifier.weight(1f).height(64.dp).tile(if (on) colors.accent else colors.card) { Car.edit { it.copy(theme = m) } }, Alignment.Center) {
                T(m.label, 21, color = if (on) colors.onAccent else colors.ink, weight = 500)
            }
        }
    }
}

@Composable
private fun Swatches(title: String, paints: List<Paint>, now: Paint, pick: (Paint) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    T(title, 21, color = colors.sub)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        paints.forEach { p ->
            Box(
                Modifier.size(72.dp).clip(CircleShape).clickable { pick(p) }.border(4.dp, if (p == now) colors.ink else Color.Transparent, CircleShape).padding(9.dp)
                    .background(p.of(dark), CircleShape).border(1.dp, colors.track, CircleShape),
            )
        }
    }
}

/** Says that the phone is awaited; gone once it is there. A tap tries again. */
@Composable
fun LinkChip(modifier: Modifier) {
    val receiver = Launch.receiver ?: return
    val c = LocalContext.current
    val text = when (receiver.state.collectAsState().value) {
        LinkState.CONNECTED -> return
        LinkState.CONNECTING -> "กำลังเชื่อมต่อมือถือ"
        LinkState.WAITING -> "รอมือถือเชื่อมต่อ"
        LinkState.OFF -> "แตะเพื่อเชื่อมต่อมือถือ"
    }
    Row(
        modifier.height(56.dp).tile(colors.card.copy(alpha = 0.85f), 28.dp) { receiver.listen(c, again = true) }.padding(horizontal = 22.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Icon(R.drawable.ic_device_mobile, 26)
        T(text, 20, weight = 500)
    }
}

/** A dark screen with only the time and, on the move, the speed. */
@Composable
fun RestPage(wake: () -> Unit) {
    val window = (LocalContext.current as? Activity)?.window
    DisposableEffect(window) {
        fun light(v: Float) = window?.run { attributes = attributes.apply { screenBrightness = v } }
        light(0.02f)
        onDispose { light(-1f) }
    }
    val drive by Car.drive.collectAsState()
    CompositionLocalProvider(LocalPalette provides colors.copy(ink = Color(0xFF8A929C), sub = Color(0xFF5A626C))) {
        Column(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = wake), Arrangement.Center, Alignment.CenterHorizontally) {
            Big(clock().hhmm(), 150, 200)
            T(if (drive.gps && drive.speedKmh > 0) "${drive.speedKmh.toInt()} กม./ชม." else "แตะเพื่อเปิดจอ", 24, Modifier.padding(top = 20.dp), colors.sub)
        }
    }
}
