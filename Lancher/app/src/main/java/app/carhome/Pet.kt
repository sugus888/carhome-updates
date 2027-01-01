package app.carhome

import android.app.Activity
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

enum class PetKind(val label: String, @DrawableRes val picture: Int) { CAT("แมว", R.drawable.pet_cat), DOG("หมา", R.drawable.pet_dog) }

/**
 * Who waits in the car, and what the user says the air conditioning is set to: this app can neither read nor set it.
 * [told] once the user has been through [PetSetup], which says so.
 */
data class Pet(val name: String = "จ้าวแต้ว", val kind: PetKind = PetKind.CAT, val airC: Int = 25, val told: Boolean = false,
    /** Minutes to stand still until the sign comes up by itself; 0 for never. */
    val afterMin: Int = 2,
)

val PetAfter = listOf(0, 1, 2, 3, 5, 10, 15)

fun petAfterText(minutes: Int) = if (minutes == 0) "ไม่ขึ้นเอง" else "จอดเกิน $minutes นาที"

/** Only for who has set the sign up once: to everybody else it would say that there is a pet where there is none. */
fun petSignDue(pet: Pet, stillMs: Long, untouchedMs: Long) = pet.told && pet.afterMin > 0 && minOf(stillMs, untouchedMs) >= pet.afterMin * 60_000L

val AirRange = 18..30

/** How long the owner has been away, for people who look in. */
fun awayText(minutes: Long): String = when {
    minutes < 1 -> "เจ้าของเพิ่งออกไปไม่ถึง 1 นาที"
    minutes < 60 -> "เจ้าของออกไปแล้ว $minutes นาที"
    else -> "เจ้าของออกไปแล้ว ${minutes / 60} ชม. ${minutes % 60} นาที"
}

private val Paper = Color(0xFFEEEEEE)
private val PaperInk = Color(0xFF17191E)
private val PaperSub = Color(0xFF6E7278)

/** A bright sign for people who look into the parked car, while a pet waits in it. */
@Composable
fun PetPage(close: () -> Unit) {
    val c = LocalContext.current
    val pet = Car.config.collectAsState().value.pet
    var setup by remember { mutableStateOf(!pet.told) }
    val window = (c as? Activity)?.window
    DisposableEffect(window) {
        fun light(v: Float) = window?.run { attributes = attributes.apply { screenBrightness = v } }
        light(1f)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // A phone that comes in and out of reach from the shop must not cover the sign for good
        Launch.signUp = true
        onDispose {
            light(-1f)
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            Launch.signUp = false
        }
    }
    val drive by Car.drive.collectAsState()
    val moving = drive.gps && drive.speedKmh > 10
    LaunchedEffect(moving) {
        // For longer than the position of a parked car may jump
        if (moving) {
            delay(5000)
            close()
        }
    }
    if (setup) return PetSetup(pet) { if (!Car.config.value.pet.told) close() else setup = false }

    val opened = remember { SystemClock.elapsedRealtime() }
    val since = remember { Launch.petSince.also { Launch.petSince = null } ?: opened }
    var minutes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            minutes = (SystemClock.elapsedRealtime() - since) / 60_000
            delay(5000)
        }
    }
    CompositionLocalProvider(LocalPalette provides colors.copy(ink = PaperInk, sub = PaperSub, card = Color(0xFFDFE0E2))) {
        Box(
            Modifier.fillMaxSize().background(Paper).clickable(remember { MutableInteractionSource() }, null) {
                // The finger that called the sign may still be on its way
                if (SystemClock.elapsedRealtime() - opened > 800) close()
            },
        ) {
            Row(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, bottom = 70.dp), Arrangement.spacedBy(30.dp), Alignment.CenterVertically) {
                Image(painterResource(pet.kind.picture), pet.kind.label, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1.1f)) {
                    T("ไม่ต้องห่วงนะ!", 72, weight = 600)
                    T(pet.name, 72, weight = 600)
                    T("นอนชิลล์อยู่", 72, weight = 600)
                    T("เปิดแอร์ไว้ให้แล้วที่", 32, Modifier.padding(top = 22.dp), colors.sub, 500)
                    Big("${pet.airC}°C", 140, 300)
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp, 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                T(awayText(minutes), 36, Modifier.weight(1f).padding(start = 16.dp), weight = 600)
                T("แตะจอเมื่อกลับมา", 22, Modifier.padding(end = 8.dp), colors.sub, 500)
                Box(Modifier.size(68.dp).tile(colors.card) { setup = true }, Alignment.Center) { Icon(R.drawable.ic_settings, 32, colors.ink, "ตั้งค่า") }
            }
        }
    }
}

@Composable
private fun PetSetup(old: Pet, done: () -> Unit) {
    var name by remember { mutableStateOf(old.name) }
    var kind by remember { mutableStateOf(old.kind) }
    var air by remember { mutableIntStateOf(old.airC) }
    var after by remember { mutableIntStateOf(old.afterMin) }
    BackHandler(onBack = done)
    Column(
        Modifier.fillMaxSize().background(colors.bg).imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        SheetTitle("ฝากน้องไว้ในรถ", done)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp), Alignment.Bottom) {
            Field("น้องชื่ออะไร", name, Modifier.weight(1f)) { name = it.take(14) }
            for (k in PetKind.entries) Box(Modifier.size(130.dp, 76.dp).tile(if (k == kind) colors.accent else colors.card) { kind = k }, Alignment.Center) {
                T(k.label, 26, color = if (k == kind) colors.onAccent else colors.ink, weight = 600)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
            T("ตั้งแอร์ในรถไว้กี่องศา", 26, Modifier.weight(1f), weight = 500)
            Box(Modifier.size(90.dp, 76.dp).tile(colors.card) { air = (air - 1).coerceIn(AirRange) }, Alignment.Center) { Icon(R.drawable.ic_minus, 34, colors.ink, "ลด") }
            Box(Modifier.width(130.dp), Alignment.Center) { T("$air°C", 40, weight = 600) }
            Box(Modifier.size(90.dp, 76.dp).tile(colors.card) { air = (air + 1).coerceIn(AirRange) }, Alignment.Center) { Icon(R.drawable.ic_plus, 34, colors.ink, "เพิ่ม") }
        }
        Row(Modifier.fillMaxWidth().height(76.dp).tile(colors.card) { after = PetAfter[(PetAfter.indexOf(after) + 1) % PetAfter.size] }.padding(horizontal = 24.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            T("ขึ้นจอเองเมื่อไม่มีใครแตะจอ", 26, weight = 500)
            T(petAfterText(after), 26, color = colors.accent, weight = 600)
        }
        T(
            "ต้องติดเครื่องและเปิดแอร์ไว้เองก่อนลงจากรถ แอปนี้สั่งแอร์ไม่ได้ วัดอุณหภูมิในรถไม่ได้ และเตือนไม่ได้ถ้าเครื่องหรือแอร์ดับ ตัวเลขที่ขึ้นคือค่าที่ใส่ไว้ตรงนี้ อย่าฝากนาน",
            22, color = colors.near, weight = 500, maxLines = 4,
        )
        val ready = name.isNotBlank()
        Box(Modifier.fillMaxWidth().height(84.dp).tile(if (ready) colors.accent else colors.card) {
            if (ready) {
                Car.edit { it.copy(pet = Pet(name.trim(), kind, air, told = true, afterMin = after)) }
                done()
            }
        }, Alignment.Center) { T(if (ready) "ขึ้นจอเลย" else "ใส่ชื่อน้องก่อน", 28, color = if (ready) colors.onAccent else colors.sub, weight = 600) }
    }
}
