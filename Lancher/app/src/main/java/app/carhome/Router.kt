package app.carhome

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Reads graph.bin; tools/build_graph.py describes the format. */
class GraphFile(buffer: ByteBuffer) {
    private val b = buffer.order(ByteOrder.LITTLE_ENDIAN)
    private val cells = b.getInt(0)

    /** Null where there is no road. */
    fun cell(key: Int): GraphCell? {
        var low = 0
        var high = cells - 1
        while (low <= high) {
            val mid = (low + high) / 2
            val k = b.getInt(4 + mid * 8)
            if (k < key) low = mid + 1 else if (k > key) high = mid - 1 else {
                val at = b.getInt(8 + mid * 8)
                // After the last cell comes the end of the file, where a next key would be
                val end = b.getInt(if (mid == cells - 1) 4 + cells * 8 else 16 + mid * 8)
                val packed = ByteArray(end - at)
                b.duplicate().run { position(at); get(packed) }
                return GraphCell(key, unpack(packed))
            }
        }
        return null
    }

    private fun unpack(packed: ByteArray): ByteArray {
        val z = Inflater()
        z.setInput(packed)
        var out = ByteArray(packed.size * 4)
        var n = 0
        while (!z.finished()) {
            if (n == out.size) out = out.copyOf(n * 2)
            val got = z.inflate(out, n, out.size - n)
            check(got > 0 || z.finished()) { "graph.bin is cut short" }
            n += got
        }
        z.end()
        return out.copyOf(n)
    }

    companion object {
        @Volatile private var opened: GraphFile? = null

        /** Mapped, not read, like the map. Null when the file is missing. */
        fun open(c: Context): GraphFile? = opened ?: runCatching {
            c.applicationContext.assets.openFd("graph.bin").use { f ->
                f.createInputStream().use { GraphFile(it.channel.map(FileChannel.MapMode.READ_ONLY, f.startOffset, f.length)) }
            }
        }.getOrNull()?.also { opened = it }
    }
}

private const val M = 1.11195 // metres in 1e-5 degrees of latitude
private const val CELL_UNITS = 2000
private const val X0 = 9_700_000
private const val Y0 = 500_000
private const val MAIN_KINDS = 5
private const val LINKS = 8

private fun signed(turn: Float) = (turn + 540).mod(360f) - 180

/** The crossings and roads of one cell, places in 1e-5 degrees. Edge numbers are those of the file. */
class GraphCell(val key: Int, raw: ByteArray) {
    private val x: IntArray
    private val y: IntArray
    val names: Array<String>
    val from: IntArray
    val to: IntArray

    /** The cell of the other end, where [twin] is the number of the same road. */
    val cellTo: IntArray
    val twin: IntArray
    private val look: IntArray
    val name: IntArray
    private val first: IntArray
    private val points: IntArray
    val metres: FloatArray

    /** The way the road leaves its first and its last crossing. */
    val outFirst: FloatArray
    val outLast: FloatArray
    private val meets: IntArray
    private val meetsAt: IntArray
    private val banned: Set<Long>
    private val squeeze: Double

    init {
        var at = 0
        fun v(): Int {
            var n = 0
            var shift = 0
            while (true) {
                val b = raw[at++].toInt()
                n = n or ((b and 127) shl shift)
                if (b >= 0) return n
                shift += 7
            }
        }
        fun z() = v().let { (it ushr 1) xor -(it and 1) }
        val cy = key / 4096
        val cx = key % 4096
        var px = X0 + cx * CELL_UNITS + CELL_UNITS / 2
        var py = Y0 + cy * CELL_UNITS + CELL_UNITS / 2
        squeeze = cos(Math.toRadians(py / 1e5))
        val n = v()
        x = IntArray(n)
        y = IntArray(n)
        for (i in 0 until n) {
            px += z(); py += z()
            x[i] = px; y[i] = py
        }
        names = Array(v()) { val size = v(); String(raw, at, size).also { at += size } }
        val e = v()
        from = IntArray(e); to = IntArray(e); cellTo = IntArray(e); twin = IntArray(e); look = IntArray(e); name = IntArray(e); first = IntArray(e + 1)
        var line = IntArray(e * 6 + 16)
        var used = 0
        var a = 0
        for (i in 0 until e) {
            a += v()
            from[i] = a
            val other = v()
            to[i] = other ushr 1
            if (other and 1 == 1) {
                val up = z()
                cellTo[i] = key + up * 4096 + z()
                twin[i] = v()
            } else {
                cellTo[i] = key
                twin[i] = i
            }
            look[i] = (raw[at].toInt() and 255) or ((raw[at + 1].toInt() and 255) shl 8)
            at += 2
            name[i] = v()
            first[i] = used
            var qx = x[a]
            var qy = y[a]
            repeat(v()) {
                if (used + 2 > line.size) line = line.copyOf(used * 2)
                qx += z(); qy += z()
                line[used++] = qx; line[used++] = qy
            }
        }
        first[e] = used
        points = line
        metres = FloatArray(e)
        outFirst = FloatArray(e)
        outLast = FloatArray(e)
        for (i in 0 until e) {
            val p = shape(i)
            var long = 0.0
            for (k in 2 until p.size step 2) long += far(p, k - 2, k)
            metres[i] = long.toFloat()
            outFirst[i] = leaving(p, 0, 2)
            outLast[i] = leaving(p, p.size - 2, -2)
        }
        banned = HashSet<Long>().apply { repeat(v()) { val f = v(); add(f.toLong() shl 32 or v().toLong()) } }
        // Which roads meet at each crossing; one that leads to another cell is only at its first end here
        meetsAt = IntArray(n + 1)
        for (i in 0 until e) { meetsAt[from[i] + 1]++; if (cellTo[i] == key) meetsAt[to[i] + 1]++ }
        for (i in 0 until n) meetsAt[i + 1] += meetsAt[i]
        meets = IntArray(meetsAt[n])
        val next = meetsAt.copyOf()
        for (i in 0 until e) { meets[next[from[i]]++] = i * 2; if (cellTo[i] == key) meets[next[to[i]]++] = i * 2 + 1 }
    }

    val size get() = from.size
    fun kind(e: Int) = look[e] and 15
    /** 0 both ways, 1 only from first to last, 2 only back. */
    fun oneWay(e: Int) = look[e] shr 4 and 3
    fun round(e: Int) = look[e] and 64 != 0
    fun toll(e: Int) = look[e] and 128 != 0
    fun kmh(e: Int) = (look[e] shr 8 and 31) * 5
    fun lights(e: Int) = look[e] shr 13 and 3
    fun locked(e: Int) = look[e] and 0x8000 != 0
    fun nameOf(e: Int) = if (name[e] == 0) "" else names[name[e] - 1]
    fun seconds(e: Int) = metres[e] * 3.6f / kmh(e)
    fun lat(node: Int) = y[node] / 1e5
    fun lon(node: Int) = x[node] / 1e5

    /** The roads at a crossing: twice the number of the edge, and 1 more where it is the edge's last end. */
    inline fun each(node: Int, take: (Int) -> Unit) { for (i in start(node) until start(node + 1)) take(meet(i)) }
    fun start(node: Int) = meetsAt[node]
    fun meet(i: Int) = meets[i]
    fun degree(node: Int) = meetsAt[node + 1] - meetsAt[node]
    fun forbidden(after: Int, e: Int) = banned.isNotEmpty() && (after.toLong() shl 32 or e.toLong()) in banned

    /** All points from the first crossing to the last, x and y in turns. */
    fun shape(e: Int): IntArray {
        val inner = first[e + 1] - first[e]
        val own = cellTo[e] == key
        val p = IntArray(inner + if (own) 4 else 2)
        p[0] = x[from[e]]; p[1] = y[from[e]]
        points.copyInto(p, 2, first[e], first[e + 1])
        if (own) { p[inner + 2] = x[to[e]]; p[inner + 3] = y[to[e]] }
        return p
    }

    private fun far(p: IntArray, i: Int, k: Int) = hypot((p[k] - p[i]) * squeeze, (p[k + 1] - p[i + 1]).toDouble()) * M

    /** Not the very first metres: maps draw small hooks at crossings. */
    private fun leaving(p: IntArray, start: Int, step: Int): Float {
        var k = start + step
        while (far(p, start, k) < 20 && k + step in p.indices) k += step
        return Math.toDegrees(atan2((p[k] - p[start]) * squeeze, (p[k + 1] - p[start + 1]).toDouble())).toFloat()
    }
}

/** A thing to do on the way, [at] metres from its start. [bend] as in [Turn]. */
data class RouteTurn(val at: Double, val road: String, val action: String, val bend: Int?)

/** The way to a place: its points in 1e-5 degrees, with the metres and seconds from the start to each. */
class Route(val x: IntArray, val y: IntArray, val metres: DoubleArray, val seconds: DoubleArray, val turns: List<RouteTurn>, val toll: Boolean) {
    val long get() = metres.last()
    val lasts get() = seconds.last()

    /** How long it takes from the start to [at] metres. */
    fun secondsAt(at: Double): Double {
        val i = metres.binarySearch(at).let { if (it >= 0) it else -it - 1 }.coerceIn(1, metres.size - 1)
        val part = metres[i] - metres[i - 1]
        return seconds[i - 1] + (seconds[i] - seconds[i - 1]) * if (part <= 0) 1.0 else ((at - metres[i - 1]) / part).coerceIn(0.0, 1.0)
    }
}

/**
 * Finds the quickest way. What it goes through are roads in one direction, not crossings, so that a turn can take its time
 * or be forbidden. One finder is for one thread.
 */
class Router(private val file: GraphFile) {
    /** The cells of late; a long way goes through thousands. */
    private val cells = object : LinkedHashMap<Int, GraphCell?>(1024, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, GraphCell?>) = size > 3_000
    }

    private fun cell(key: Int): GraphCell? = if (cells.containsKey(key)) cells[key] else file.cell(key).also { cells[key] = it }

    fun forget() = cells.clear()

    /** A road in one direction. One between two cells is always that of the cell it starts in. */
    private fun state(c: GraphCell, e: Int, back: Boolean): Long =
        if (c.cellTo[e] == c.key) c.key.toLong() shl 24 or (e.toLong() shl 1) or (if (back) 1 else 0)
        else if (!back) c.key.toLong() shl 24 or (e.toLong() shl 1)
        else c.cellTo[e].toLong() shl 24 or (c.twin[e].toLong() shl 1)

    private fun keyOf(s: Long) = (s shr 24).toInt()
    private fun edgeOf(s: Long) = (s shr 1 and 0x7FFFFF).toInt()
    private fun isBack(s: Long) = s and 1L == 1L

    /** A spot on a road: what of the road lies before it, and how far beside the road the place is. */
    private class Spot(val state: Long, val share: Float, val off: Double)

    /** The roads at a place, in each direction a car may take; with [heading] only those that go that way. */
    private fun around(lat: Double, lon: Double, heading: Double?, slack: Double): List<Spot> {
        val px = lon * 1e5
        val py = lat * 1e5
        val squeeze = cos(Math.toRadians(lat))
        val cy = Math.floorDiv(py.toInt() - Y0, CELL_UNITS)
        val cx = Math.floorDiv(px.toInt() - X0, CELL_UNITS)
        val found = ArrayList<Spot>()
        for (ring in 0..4) {
            for (dy in -ring..ring) for (dx in -ring..ring) {
                if (maxOf(abs(dx), abs(dy)) != ring) continue
                val c = cell((cy + dy) * 4096 + cx + dx) ?: continue
                for (e in 0 until c.size) {
                    val p = c.shape(e)
                    var best = Double.MAX_VALUE
                    var at = 0.0
                    var gone = 0.0
                    var way = 0.0
                    for (k in 2 until p.size step 2) {
                        val ax = (p[k - 2] - px) * squeeze * M
                        val ay = (p[k - 1] - py) * M
                        val vx = (p[k] - p[k - 2]) * squeeze * M
                        val vy = (p[k + 1] - p[k - 1]) * M
                        val l2 = vx * vx + vy * vy
                        val t = if (l2 == 0.0) 0.0 else (-(ax * vx + ay * vy) / l2).coerceIn(0.0, 1.0)
                        val d = hypot(ax + t * vx, ay + t * vy)
                        val l = kotlin.math.sqrt(l2)
                        if (d < best) { best = d; at = gone + t * l; way = Math.toDegrees(atan2(vx, vy)) }
                        gone += l
                    }
                    if (best > 5000) continue
                    val share = if (gone > 0) (at / gone).toFloat() else 0f
                    fun fits(w: Double) = heading == null || abs(signed((w - heading).toFloat())) < 60
                    if (c.oneWay(e) != 2 && fits(way)) found += Spot(state(c, e, false), share, best)
                    if (c.oneWay(e) != 1 && fits(way + 180)) found += Spot(state(c, e, true), 1 - share, best)
                }
            }
            // Roads are filed by their ends, so the next ring may still have a closer one
            val closest = found.minOfOrNull { it.off } ?: continue
            if (ring >= 2 || closest < 60 && ring >= 1) break
        }
        val closest = found.minOfOrNull { it.off } ?: return emptyList()
        return found.filter { it.off <= closest + slack }.sortedBy { it.off }.distinctBy { it.state }.take(12)
    }

    /** How many cells are kept, and what the last search looked at, for the tests. */
    val kept get() = cells.size
    var looked = 0
        private set

    /** Null when no road leads there. Small roads are looked at within [near] metres of both ends. [heading] only while moving: a car that stands may leave either way. */
    fun find(lat: Double, lon: Double, heading: Double?, toLat: Double, toLon: Double, noToll: Boolean = false, near: Double = 8_000.0, stop: () -> Boolean = { false }): Route? {
        val starts = (heading?.let { around(lat, lon, it, 15.0).filter { s -> s.off < 60 } } ?: emptyList()).ifEmpty { around(lat, lon, null, 15.0) }
        val goals = around(toLat, toLon, null, 30.0)
        if (starts.isEmpty() || goals.isEmpty()) return null
        // Small roads only near both ends; where that finds nothing, wider and wider
        for (reach in listOf(near, 40_000.0, 1e9)) {
            search(starts, goals, lat, lon, toLat, toLon, noToll, reach, stop)?.let { return it }
            if (stop()) return null
        }
        return null
    }

    private fun search(
        starts: List<Spot>, goals: List<Spot>, lat: Double, lon: Double, toLat: Double, toLon: Double, noToll: Boolean, reach: Double, stop: () -> Boolean,
    ): Route? {
        var states = LongArray(1 shl 14)
        var cost = FloatArray(1 shl 14)
        var parent = IntArray(1 shl 14)
        var done = BooleanArray(1 shl 14)
        var count = 0
        val index = LongIndex()
        val queue = Heap()
        val ends = goals.associateBy { it.state }
        val squeeze = cos(Math.toRadians(toLat))
        fun left(la: Double, lo: Double) = (hypot((lo - toLon) * squeeze, la - toLat) * M * 1e5 / FASTEST).toFloat()
        fun offer(s: Long, g: Float, from: Int, ahead: Float) {
            var i = index.get(s)
            if (i < 0) {
                if (count == states.size) {
                    states = states.copyOf(count * 2); cost = cost.copyOf(count * 2); parent = parent.copyOf(count * 2); done = done.copyOf(count * 2)
                }
                i = count++
                index.put(s, i)
                states[i] = s
            } else if (done[i] || cost[i] <= g) return
            cost[i] = g
            parent[i] = from
            queue.add(g + ahead, i)
        }
        fun price(c: GraphCell, e: Int) =
            c.seconds(e) * (if (c.locked(e)) 5f else 1f) * (if (noToll && c.toll(e)) 6f else 1f) + c.lights(e) * LIGHT_S
        fun arrive(s: Long, g: Float, from: Int, c: GraphCell, e: Int, start: Float) {
            val end = ends[s] ?: return
            if (end.share >= start) offer(END or s, g + price(c, e) * (end.share - start) + (end.off * SIDE_S).toFloat(), from, 0f)
        }
        for (s in starts) {
            val c = cell(keyOf(s.state))!!
            val e = edgeOf(s.state)
            val g = (s.off * SIDE_S).toFloat()
            offer(s.state, g + price(c, e) * (1 - s.share), -1, 0f)
            arrive(s.state, g, -1, c, e, s.share)
        }
        var steps = 0
        while (true) {
            val i = queue.take()
            if (i < 0) break
            if (done[i]) continue
            done[i] = true
            if (++steps and 4095 == 0 && stop()) return null
            val s = states[i]
            if (s and END != 0L) {
                looked = count
                val way = ArrayList<Long>()
                var at = i
                while (at >= 0) { way += states[at] and END.inv(); at = parent[at] }
                way.reverse()
                // A road that is both the first and the last is there once, or twice when the way comes round to it
                return build(way, starts.first { it.state == way.first() }.share, ends.getValue(way.last()).share)
            }
            val c = cell(keyOf(s)) ?: continue
            val e = edgeOf(s)
            val own = c.cellTo[e] == c.key
            val h = if (own) c else cell(c.cellTo[e]) ?: continue
            val came = c.twin[e].let { if (own) e else it }
            val node = if (isBack(s)) c.from[e] else c.to[e]
            val nLat = h.lat(node)
            val nLon = h.lon(node)
            val ahead = left(nLat, nLon)
            val small = ahead * FASTEST < reach || hypot((nLon - lon) * squeeze, nLat - lat) * M * 1e5 < reach
            // Seen from the crossing, the way one came points backwards
            val cameAt = if (own && !isBack(s)) h.outLast[e] else h.outFirst[came]
            h.each(node) { m ->
                val f = m shr 1
                val back = m and 1 == 1
                if (h.oneWay(f) == (if (back) 1 else 2)) return@each
                val kind = h.kind(f)
                if (!small && kind in MAIN_KINDS until LINKS) return@each
                var wait: Float
                if (f == came && !(own && c.from[e] == c.to[e])) {
                    // Turning on the spot: at a dead end, or on a small road
                    if (h.degree(node) > 1 && kind !in MAIN_KINDS until LINKS) return@each
                    wait = 40f
                } else {
                    if (h.forbidden(came, f)) return@each
                    val bend = signed((if (back) h.outLast[f] else h.outFirst[f]) - cameAt - 180)
                    // Left-hand traffic: to the right means across the others
                    wait = if (abs(bend) < 40) 0f else if (abs(bend) > 150) 25f else if (bend > 0) 12f else 5f
                }
                val to = state(h, f, back)
                val g = cost[i] + wait
                arrive(to, g, i, h, f, 0f)
                offer(to, g + price(h, f), i, left(h, f, back, ::left))
            }
        }
        looked = count
        return null
    }

    private inline fun left(c: GraphCell, e: Int, back: Boolean, left: (Double, Double) -> Float): Float =
        if (c.cellTo[e] == c.key) { val n = if (back) c.from[e] else c.to[e]; left(c.lat(n), c.lon(n)) }
        else cell(c.cellTo[e])?.let { left(it.lat(c.to[e]), it.lon(c.to[e])) } ?: 0f

    /** One road of the way as it is driven. */
    private inner class Piece(s: Long) {
        val back = isBack(s)
        val c = cell(keyOf(s))!!
        val e = edgeOf(s)
        val kind = c.kind(e)
        val round = c.round(e)
        val name = c.nameOf(e)
        private val own = c.cellTo[e] == c.key
        /** The crossing at its end, and this road's number there. */
        val there = if (own) c else cell(c.cellTo[e])!!
        val node = if (back) c.from[e] else c.to[e]
        val number = if (own) e else c.twin[e]
        /** Pointing the way it is driven. */
        val out = if (back) c.outLast[e] else c.outFirst[e]
        val into = (if (own && !back) c.outLast[e] else there.outFirst[number]) + 180
    }

    private fun build(way: List<Long>, from: Float, to: Float): Route {
        val pieces = way.map { Piece(it) }
        val xs = ArrayList<Int>()
        val ys = ArrayList<Int>()
        val ms = ArrayList<Double>()
        val ss = ArrayList<Double>()
        val begins = DoubleArray(pieces.size + 1)
        var metres = 0.0
        var seconds = 0.0
        fun add(x: Double, y: Double, kmh: Int) {
            if (xs.isNotEmpty()) {
                val d = hypot((x - xs.last()) * cos(Math.toRadians(y / 1e5)), y - ys.last()) * M
                metres += d
                seconds += d * 3.6 / kmh
            }
            xs += x.roundToInt(); ys += y.roundToInt(); ms += metres; ss += seconds
        }
        pieces.forEachIndexed { n, p ->
            begins[n] = metres
            var line = p.c.shape(p.e)
            if (p.back) line = IntArray(line.size) { line[line.size - 2 - it / 2 * 2 + it % 2] }
            val whole = p.c.metres[p.e].toDouble()
            val start = if (n == 0) from * whole else 0.0
            val end = if (n == pieces.size - 1) to * whole else whole
            val kmh = p.c.kmh(p.e)
            var gone = 0.0
            if (start <= 0.0 && xs.isEmpty()) add(line[0].toDouble(), line[1].toDouble(), kmh)
            for (k in 2 until line.size step 2) {
                val d = hypot((line[k] - line[k - 2]) * cos(Math.toRadians(line[k + 1] / 1e5)), (line[k + 1] - line[k - 1]).toDouble()) * M
                fun spot(at: Double) = ((at - gone) / d).coerceIn(0.0, 1.0).let { t -> add(line[k - 2] + (line[k] - line[k - 2]) * t, line[k - 1] + (line[k + 1] - line[k - 1]) * t, kmh) }
                if (d > 0) {
                    if (xs.isEmpty() && start < gone + d) spot(start)
                    if (xs.isNotEmpty() && end < gone + d) { spot(end); gone += d; break }
                    if (xs.isNotEmpty()) spot(gone + d)
                }
                gone += d
            }
            if (xs.isEmpty()) add(line[line.size - 2].toDouble(), line[line.size - 1].toDouble(), kmh)
            seconds += p.c.lights(p.e) * LIGHT_S
            if (ss.isNotEmpty()) ss[ss.size - 1] = seconds
        }
        begins[pieces.size] = metres
        if (xs.size == 1) { xs += xs[0]; ys += ys[0]; ms += metres; ss += seconds }
        return Route(xs.toIntArray(), ys.toIntArray(), ms.toDoubleArray(), ss.toDoubleArray(), turns(pieces, begins), pieces.any { it.c.toll(it.e) })
    }

    /** What to tell the driver: only where one could go wrong, and not every bend of the road. */
    private fun turns(pieces: List<Piece>, begins: DoubleArray): List<RouteTurn> {
        fun nameFrom(n: Int): String {
            var k = n
            while (k < pieces.size && begins[k] - begins[n] < 300) { if (pieces[k].name.isNotEmpty()) return pieces[k].name; k++ }
            return ""
        }
        val out = ArrayList<RouteTurn>()
        var exits = 0
        var entered = -1
        for (n in 1 until pieces.size) {
            val a = pieces[n - 1]
            val b = pieces[n]
            val h = a.there
            val others = ArrayList<Pair<Int, Float>>()
            h.each(a.node) { m ->
                val f = m shr 1
                val back = m and 1 == 1
                if (f == a.number || h.oneWay(f) == (if (back) 1 else 2)) return@each
                if (f == b.e && back == b.back) return@each
                others += f to signed((if (back) h.outLast[f] else h.outFirst[f]) - a.into)
            }
            if (b.round) {
                if (!a.round) { entered = n; exits = 0 }
                else if (others.any { !h.round(it.first) }) exits++
                continue
            }
            if (a.round) {
                if (entered >= 0) out += RouteTurn(begins[entered], nameFrom(n), "เข้าวงเวียน ออกทางที่ ${exits + 1}", null)
                entered = -1
                continue
            }
            val bend = signed(b.out - a.into)
            val size = abs(bend)
            if (a.number == b.e || size > 150) {
                out += RouteTurn(begins[n], nameFrom(n), "กลับรถ", 180)
                continue
            }
            if (h.degree(a.node) < 3) continue
            val side = if (bend < 0) "ซ้าย" else "ขวา"
            if (size >= 35) {
                // The road itself bends, and only lesser ones go off it
                val itself = a.name.isNotEmpty() && a.name == b.name && size < 60 && others.all { h.kind(it.first) > b.kind }
                if (!itself) out += RouteTurn(begins[n], nameFrom(n), (if (size < 60) "เบี่ยง" else "เลี้ยว") + side, (bend / 5).roundToInt() * 5)
                continue
            }
            // A fork: both go on ahead, and the driver has to know which
            val fork = others.filter { abs(it.second) < 35 && abs(it.second - bend) < 50 }.minByOrNull { rank(h.kind(it.first)) } ?: continue
            val link = b.kind >= LINKS
            val otherLink = h.kind(fork.first) >= LINKS
            if (if (link) a.kind < LINKS || otherLink else !otherLink && rank(h.kind(fork.first)) <= rank(b.kind)) {
                val left = bend < fork.second
                out += RouteTurn(begins[n], nameFrom(n), if (left) "ชิดซ้าย" else "ชิดขวา", if (left) -30 else 30)
            }
        }
        // Two turns to the same side right after each other are how a wide road is drawn where one turns round
        val joined = ArrayList<RouteTurn>()
        for (t in out) {
            val last = joined.lastOrNull()
            if (last?.bend != null && t.bend != null && t.at - last.at < 45 && last.bend * t.bend > 0 && abs(last.bend) in 50..149 && abs(last.bend + t.bend) >= 150)
                joined[joined.size - 1] = RouteTurn(last.at, t.road, "กลับรถ", if (t.bend < 0) -180 else 180)
            else joined += t
        }
        return joined
    }

    private fun rank(kind: Int) = if (kind >= LINKS) kind - LINKS + 1 else kind

    private companion object {
        const val FASTEST = 95 / 3.6
        const val LIGHT_S = 15f
        /** Seconds for each metre that a road lies beside the place: the nearest road is worth a detour. */
        const val SIDE_S = 4.0
        const val END = 1L shl 62
    }
}

/** From long numbers to small ones, without an object for each. */
private class LongIndex {
    private var keys = LongArray(1 shl 15) { -1 }
    private var values = IntArray(1 shl 15)
    private var size = 0

    private fun slot(k: Long, keys: LongArray): Int {
        var i = ((k * -7046029254386353131L) ushr 32).toInt() and (keys.size - 1)
        while (keys[i] != -1L && keys[i] != k) i = (i + 1) and (keys.size - 1)
        return i
    }

    fun get(k: Long): Int = slot(k, keys).let { if (keys[it] == k) values[it] else -1 }

    fun put(k: Long, v: Int) {
        if (size * 2 >= keys.size) {
            val more = LongArray(keys.size * 2) { -1 }
            val moved = IntArray(more.size)
            for (i in keys.indices) if (keys[i] != -1L) slot(keys[i], more).let { more[it] = keys[i]; moved[it] = values[i] }
            keys = more
            values = moved
        }
        val i = slot(k, keys)
        if (keys[i] == -1L) size++
        keys[i] = k
        values[i] = v
    }
}

/** The least first. */
private class Heap {
    private var by = FloatArray(1 shl 14)
    private var what = IntArray(1 shl 14)
    private var size = 0

    fun add(key: Float, value: Int) {
        if (size == by.size) { by = by.copyOf(size * 2); what = what.copyOf(size * 2) }
        var i = size++
        while (i > 0) {
            val up = (i - 1) / 2
            if (by[up] <= key) break
            by[i] = by[up]; what[i] = what[up]
            i = up
        }
        by[i] = key; what[i] = value
    }

    /** -1 when empty. */
    fun take(): Int {
        if (size == 0) return -1
        val top = what[0]
        val key = by[--size]
        val value = what[size]
        var i = 0
        while (true) {
            var k = i * 2 + 1
            if (k >= size) break
            if (k + 1 < size && by[k + 1] < by[k]) k++
            if (by[k] >= key) break
            by[i] = by[k]; what[i] = what[k]
            i = k
        }
        by[i] = key; what[i] = value
        return top
    }
}
