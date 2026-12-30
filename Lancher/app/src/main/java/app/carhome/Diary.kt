package app.carhome

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * A short diary of how the box was doing, kept on the box itself: what went wrong hours into a drive is long gone from
 * Android's own log by the time anybody looks. The receiver's own log goes in here too, so the reason for every lost
 * connection is known. It leaves the box only when the driver shares it or has switched on [Report]. Written on a thread of its own, so any may add.
 */
object Diary {
    private const val MOST_BYTES = 6_000_000L
    private const val EVERY_MS = 60_000L
    private val Stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    private var file: File? = null
    private var marks: SharedPreferences? = null
    private val writer by lazy { Handler(HandlerThread("diary").apply { start() }.looper) }

    fun init(c: Context) {
        marks = c.getSharedPreferences("report", Context.MODE_PRIVATE)
        file = File(c.filesDir, "diary.txt")
        add("started, version ${Updates.version(c)}")
    }

    @JvmStatic
    fun add(line: String) {
        val to = file ?: return
        val at = LocalDateTime.now()
        writer.post {
            runCatching {
                if (to.length() > MOST_BYTES) synchronized(this) {
                    to.renameTo(old(to).also { it.delete() })
                    marks?.run { edit().putLong("old", getLong("new", 0)).putLong("new", 0).apply() }
                }
                to.appendText("${at.format(Stamp)} $line\n")
            }.onFailure { Log.w("CarHome", "diary", it) }
        }
    }

    private fun old(f: File) = File(f.path + ".old")

    /** What [Report] has not sent yet, the oldest first. */
    fun unsent(most: Int): DiaryPart? = synchronized(this) {
        val f = file ?: return null
        val m = marks ?: return null
        readLines(old(f), m.getLong("old", 0), most)?.let { DiaryPart(it.first, true, it.second) }
            ?: readLines(f, m.getLong("new", 0), most)?.let { DiaryPart(it.first, false, it.second) }
    }

    fun sent(part: DiaryPart) = synchronized(this) {
        val f = file ?: return
        // The diary may have begun a new file meanwhile; then the part lies in the old one
        val old = part.old || f.length() < part.end
        marks?.edit()?.putLong(if (old) "old" else "new", part.end)?.apply() ?: Unit
    }

    private val lately = HashMap<String, Long>()

    /** From the receiver's log. Reports it repeats every few seconds go in once a minute, or they would push out the hours before. */
    @JvmStatic
    fun report(line: String) {
        if (file == null) return
        val kind = line.substringAfter("| ").filterNot { it.isDigit() }.take(32)
        val now = System.nanoTime() / 1_000_000
        synchronized(lately) {
            if (now - (lately[kind] ?: -EVERY_MS) < EVERY_MS) return
            if (lately.size > 500) lately.clear()
            lately[kind] = now
        }
        add(line)
    }

    /** Once a minute: heat and memory, the two things that build up over hours. */
    fun health(c: Context, link: LinkState?) {
        val heat = if (android.os.Build.VERSION.SDK_INT >= 29) c.getSystemService(PowerManager::class.java).currentThermalStatus else -1
        writer.post { add("health heat=$heat memory=${Debug.getPss() / 1024}MB threads=${Thread.activeCount()} link=$link") }
    }

    /** As a file: hours of it are far more than the text that one app may hand another. */
    fun share(c: Context) {
        val from = file ?: return
        writer.post {
            val out = File(c.cacheDir, "carhome-diary.txt")
            val uri = runCatching {
                out.outputStream().use { o -> listOf(old(from), from).filter { it.exists() }.forEach { f -> f.inputStream().use { it.copyTo(o) } } }
                FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", out)
            }.onFailure { Log.w("CarHome", "diary", it) }.getOrNull() ?: return@post
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Handler(c.mainLooper).post { Launch.start(c, Intent.createChooser(send, "ส่งบันทึกอาการ"), "ไม่มีแอปสำหรับส่ง") }
        }
    }
}
