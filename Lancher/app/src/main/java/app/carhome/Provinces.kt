package app.carhome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** The borders of the provinces, from provinces.bin; see tools/build_provinces.py. */
class Provinces(bytes: ByteArray) {
    /** One closed line: x and y in turn, in 1e-5 degrees. */
    private class Ring(val iso: Int, val points: IntArray) {
        val west = (points.indices step 2).minOf { points[it] }
        val east = (points.indices step 2).maxOf { points[it] }
        val south = (1..points.lastIndex step 2).minOf { points[it] }
        val north = (1..points.lastIndex step 2).maxOf { points[it] }
    }

    private val rings: List<Ring> = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).run {
        List(get().toInt() and 0xFF) {
            val iso = get().toInt() and 0xFF
            List(get().toInt() and 0xFF) { Ring(iso, IntArray((short.toInt() and 0xFFFF) * 2) { int }) }
        }.flatten()
    }

    /** The ISO 3166-2 number of the province at a place, 50 for Chiang Mai (TH-50); null at sea and abroad. */
    fun at(lat: Double, lon: Double): Int? {
        val x = lon * 1e5
        val y = lat * 1e5
        return rings.find { r ->
            if (x < r.west || x > r.east || y < r.south || y > r.north) return@find false
            var inside = false
            val p = r.points
            for (i in 0 until p.size - 2 step 2) {
                val y1 = p[i + 1]
                val y2 = p[i + 3]
                if ((y1 > y) != (y2 > y) && x < p[i] + (y - y1) / (y2 - y1) * (p[i + 2] - p[i])) inside = !inside
            }
            inside
        }?.iso
    }
}

/** Names by ISO 3166-2 number. */
val ProvinceNames: Map<Int, String> = """
10 กรุงเทพมหานคร 11 สมุทรปราการ 12 นนทบุรี 13 ปทุมธานี 14 พระนครศรีอยุธยา 15 อ่างทอง 16 ลพบุรี 17 สิงห์บุรี 18 ชัยนาท 19 สระบุรี
20 ชลบุรี 21 ระยอง 22 จันทบุรี 23 ตราด 24 ฉะเชิงเทรา 25 ปราจีนบุรี 26 นครนายก 27 สระแก้ว
30 นครราชสีมา 31 บุรีรัมย์ 32 สุรินทร์ 33 ศรีสะเกษ 34 อุบลราชธานี 35 ยโสธร 36 ชัยภูมิ 37 อำนาจเจริญ 38 บึงกาฬ 39 หนองบัวลำภู
40 ขอนแก่น 41 อุดรธานี 42 เลย 43 หนองคาย 44 มหาสารคาม 45 ร้อยเอ็ด 46 กาฬสินธุ์ 47 สกลนคร 48 นครพนม 49 มุกดาหาร
50 เชียงใหม่ 51 ลำพูน 52 ลำปาง 53 อุตรดิตถ์ 54 แพร่ 55 น่าน 56 พะเยา 57 เชียงราย 58 แม่ฮ่องสอน
60 นครสวรรค์ 61 อุทัยธานี 62 กำแพงเพชร 63 ตาก 64 สุโขทัย 65 พิษณุโลก 66 พิจิตร 67 เพชรบูรณ์
70 ราชบุรี 71 กาญจนบุรี 72 สุพรรณบุรี 73 นครปฐม 74 สมุทรสาคร 75 สมุทรสงคราม 76 เพชรบุรี 77 ประจวบคีรีขันธ์
80 นครศรีธรรมราช 81 กระบี่ 82 พังงา 83 ภูเก็ต 84 สุราษฎร์ธานี 85 ระนอง 86 ชุมพร
90 สงขลา 91 สตูล 92 ตรัง 93 พัทลุง 94 ปัตตานี 95 ยะลา 96 นราธิวาส
""".trim().split(Regex("\\s+")).chunked(2).associate { (iso, name) -> iso.toInt() to name }

/**
 * Pictures of the provinces. They are not part of the app: a build with -PprivateAssets=<folder> brings its own, named
 * provinces/<ISO number>.webp. They are kept on the box, so that later versions without them still show them.
 */
object ProvinceArt {
    /** Whether this box has pictures. */
    val ready = MutableStateFlow(false)
    private lateinit var folder: File
    private lateinit var app: Context
    private val borders by lazy { app.assets.open("provinces.bin").use { Provinces(it.readBytes()) } }

    fun init(c: Context) {
        app = c.applicationContext
        folder = File(app.filesDir, "provinces")
        ready.value = File(folder, "10.webp").exists()
        if (app.assets.list("provinces").isNullOrEmpty()) return
        CoroutineScope(Dispatchers.IO).launch {
            val first = !ready.value
            folder.mkdirs()
            // Bangkok comes last: with it there, all of them are
            app.assets.list("provinces")!!.sortedBy { it == "10.webp" }.forEach { name ->
                val out = File(folder, name)
                if (out.exists()) return@forEach
                val part = File(folder, "$name.part")
                app.assets.open("provinces/$name").use { i -> part.outputStream().use { i.copyTo(it) } }
                part.renameTo(out)
            }
            ready.value = true
            if (first) Car.edit { it.copy(backdrop = Backdrop.PROVINCE) }
        }
    }

    suspend fun provinceAt(lat: Double, lon: Double): Int? = withContext(Dispatchers.Default) { borders.at(lat, lon) }

    suspend fun load(iso: Int): Bitmap? = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(File(folder, "$iso.webp").path) }
}

/** The ISO number of the province the car is in; null until the first position is known. */
@Composable
fun provinceHere(): Int? {
    val drive by Car.drive.collectAsState()
    val lat = drive.lat
    val lon = drive.lon
    var iso by remember { mutableStateOf<Int?>(null) }
    // About every 500 metres
    LaunchedEffect(lat?.times(200)?.roundToInt(), lon?.times(200)?.roundToInt()) {
        if (lat != null && lon != null) ProvinceArt.provinceAt(lat, lon)?.let { iso = it }
    }
    return iso
}

/** The picture of the province the car is in; null without one. */
@Composable
fun provincePicture(): Bitmap? {
    val iso = provinceHere()
    return produceState<Bitmap?>(null, iso) { iso?.let { value = ProvinceArt.load(it) } }.value
}

/** The mean colour of a row of the picture. */
private fun Bitmap.row(y: Int): Color {
    var r = 0
    var g = 0
    var b = 0
    val row = IntArray(width).also { getPixels(it, 0, width, 0, y, width, 1) }
    row.forEach { r += it shr 16 and 255; g += it shr 8 and 255; b += it and 255 }
    return Color(r / width, g / width, b / width)
}

/** A province across the whole width behind the car, with its sky above and the ground of the page below. */
@Composable
fun ProvinceBackdrop(picture: Bitmap) {
    val night = dark
    val ground = if (night) Color(0xFF0A0D18) else Color(0xFFDEE3EA)
    val dim = if (night) 0.42f else 0.84f
    fun shown(c: Color) = lerp(ground, c, dim)
    val image = remember(picture) { picture.asImageBitmap() }
    val sky = remember(picture) { picture.row(2) }
    val foot = remember(picture) { picture.row(picture.height - 3) }
    Canvas(Modifier.fillMaxSize()) {
        val wide = size.width * 1.04f
        val high = wide * image.height / image.width
        // Its foot lies where the car stands, so that whatever is at its sides shows beside the roof
        val top = (size.height * 0.5f - high).coerceAtLeast(size.height * 0.17f)
        val bottom = top + high
        drawRect(Brush.verticalGradient(listOf(shown(if (night) lerp(sky, Color.Black, 0.25f) else lerp(sky, Color.White, 0.8f)), shown(if (night) sky else lerp(sky, Color.White, 0.55f)), shown(sky)), 0f, top + high * 0.1f))
        drawRect(Brush.verticalGradient(listOf(shown(foot), ground), bottom - 2, bottom + size.height * 0.16f), Offset(0f, bottom - 2), Size(size.width, size.height - bottom + 2))
        drawImage(image, dstOffset = IntOffset(((size.width - wide) / 2).roundToInt(), top.roundToInt()), dstSize = IntSize(wide.roundToInt(), high.roundToInt()), alpha = 1f, colorFilter = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
            dim, 0f, 0f, 0f, ground.red * 255 * (1 - dim),
            0f, dim, 0f, 0f, ground.green * 255 * (1 - dim),
            0f, 0f, dim, 0f, ground.blue * 255 * (1 - dim),
            0f, 0f, 0f, 1f, 0f,
        ))))
        val soft = high * 0.22f
        drawRect(Brush.verticalGradient(listOf(shown(sky), shown(sky).copy(alpha = 0f)), top, top + soft), Offset(0f, top), Size(size.width, soft))
        drawRect(Brush.verticalGradient(listOf(shown(foot).copy(alpha = 0f), shown(foot)), bottom - soft, bottom), Offset(0f, bottom - soft), Size(size.width, soft))
    }
}
