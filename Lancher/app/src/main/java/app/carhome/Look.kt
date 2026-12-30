package app.carhome

import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Colours, light and backdrop; every tap shows at once and is kept. */
@Composable
fun LookSheet(settings: () -> Unit, close: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(colors.bg).clickable(enabled = false) {}) {
    LookChoices(maxWidth < 800.dp, settings, close)
}

@Composable
private fun LookChoices(narrow: Boolean, settings: () -> Unit, close: () -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp),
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
        val pictures by ProvinceArt.ready.collectAsState()
        Backdrop.entries.filter { it != Backdrop.PROVINCE || pictures }.forEach { b ->
            val shape = RoundedCornerShape(18.dp)
            Box(
                Modifier.weight(1f).widthIn(max = 360.dp).height(150.dp).clip(shape)
                    .border(if (b == config.backdrop) 4.dp else 1.dp, if (b == config.backdrop) colors.accent else colors.track, shape)
                    .clickable { Car.edit { it.copy(backdrop = b) } },
            ) {
                val province = if (b == Backdrop.PROVINCE) provincePicture() else null
                if (province != null) Image(province.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Image(painterResource(if (dark) b.night else b.day), null, Modifier.fillMaxSize(), BiasAlignment(0f, -0.45f), ContentScale.Crop)
                T(b.label, 21, Modifier.align(Alignment.BottomStart).padding(16.dp, 10.dp), weight = 600)
            }
        }
    }
    T("ท้องฟ้าและฝน", 21, color = colors.sub)
    SkyPick.entries.chunked(if (narrow) 4 else SkyPick.entries.size).forEach { row -> Picks(row, config.sky, { it.label }) { v -> Car.edit { it.copy(sky = v) } } }
    T("แสงหน้าจอ", 21, color = colors.sub)
    Picks(ThemeMode.entries, config.theme, { it.label }) { v -> Car.edit { it.copy(theme = v) } }
}

@Composable
private fun <V> Picks(all: List<V>, now: V, label: (V) -> String, pick: (V) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    all.forEach { v ->
        Box(Modifier.weight(1f).height(64.dp).tile(if (v == now) colors.accent else colors.card) { pick(v) }, Alignment.Center) {
            T(label(v), 21, color = if (v == now) colors.onAccent else colors.ink, weight = 500)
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

/** Says how far the phone is with connecting. A tap shows the steps. */
@Composable
fun LinkChip(modifier: Modifier, onClick: () -> Unit) {
    val receiver = Launch.receiver ?: return
    val text = when (receiver.state.collectAsState().value) {
        LinkState.CONNECTED -> "ต่อมือถือแล้ว"
        LinkState.CONNECTING, LinkState.WAITING -> receiver.step.collectAsState().value
        LinkState.OFF -> "แตะเพื่อเชื่อมต่อมือถือ"
    }
    Chip(R.drawable.ic_device_mobile, text, modifier, onClick = onClick)
}

@Composable
fun Chip(icon: Int, text: String, modifier: Modifier = Modifier, on: Boolean = false, onClick: () -> Unit) = Row(
    modifier.height(56.dp).tile(Color.Transparent, 28.dp, onClick).padding(horizontal = 16.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Icon(icon, 28, colors.accent)
    T(text, 20, color = if (on) colors.accent else colors.ink, weight = if (on) 700 else 500)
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
