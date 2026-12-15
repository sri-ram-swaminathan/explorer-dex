package com.sri.explorerdex.maps

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.cos

data class Place(val name: String, val cat: String, val lat: Double, val lon: Double,
                 val dist: Double = 0.0, val bearing: Double = 0.0) {
    val kind get() = cat.substringAfter('=').replace('_', ' ')
    fun spoken() = "$name ($kind), ${Geo.fmt(dist)} to the ${Geo.compass(bearing)}"
}

data class Step(val text: String, val lat: Double, val lon: Double, val dist: Double)

class Route(val dest: Place, val pts: List<Pair<Double, Double>>, val steps: List<Step>,
            val length: Double, val straightLine: Boolean = false, val offTrail: Double = 0.0) {
    var stepIdx = 0
    val announced = mutableSetOf<Int>()

    fun summary(): String {
        if (straightLine) return "I have no path to ${dest.name} on the map. It is ${Geo.fmt(length)} " +
            "to the ${Geo.compass(dest.bearing)} in a straight line."
        val mins = (length / 1.25 / 60).toInt()
        val tail = if (offTrail > 150) " The mapped path ends ${Geo.fmt(offTrail)} short of it; the last part is off-trail." else ""
        return "${dest.name} is ${Geo.fmt(length)} away, about $mins minutes on foot. ${steps.first().text}.$tail"
    }
}

private val SYNONYMS = mapOf(
    "water" to "drinking_water spring water_point", "toilet" to "toilets", "bathroom" to "toilets",
    "food" to "restaurant cafe fast_food", "eat" to "restaurant cafe fast_food",
    "hotel" to "hotel guest_house hostel motel", "sleep" to "hotel guest_house hostel alpine_hut shelter",
    "bus" to "bus_station bus_stop", "train" to "station halt", "doctor" to "doctors clinic hospital",
    "medicine" to "pharmacy", "petrol" to "fuel", "gas" to "fuel", "money" to "atm bank bureau_de_change",
    "cash" to "atm bank", "town" to "town city village", "village" to "village hamlet",
    "shop" to "supermarket convenience", "temple" to "place_of_worship", "church" to "place_of_worship",
    "mosque" to "place_of_worship", "airport" to "aerodrome", "camp" to "camp_site", "police" to "police",
)
private val STOP = setOf("the", "a", "an", "nearest", "closest", "near", "me", "to", "of", "in", "find", "where", "is", "any")

/** One offline region: POI search, drawable roads, walking graph (memory-mapped). */
class MapPack(val dir: File) : Closeable {
    val name: String
    private val bbox: DoubleArray
    val db: SQLiteDatabase
    private val names: List<String>
    private val n: Int
    private val lat: FloatBuffer
    private val lon: FloatBuffer
    private val comp: IntBuffer
    private val indptr: IntBuffer
    private val indices: IntBuffer
    private val w: FloatBuffer
    private val ename: IntBuffer

    init {
        val meta = JSONObject(File(dir, "meta.json").readText())
        name = meta.getString("name")
        val b = meta.getJSONArray("bbox")
        bbox = DoubleArray(4) { b.getDouble(it) }
        db = SQLiteDatabase.openDatabase(File(dir, "places.sqlite").path, null, SQLiteDatabase.OPEN_READONLY)
        val arr = JSONArray(File(dir, "names.json").readText())
        names = List(arr.length()) { arr.getString(it) }

        RandomAccessFile(File(dir, "graph.bin"), "r").use { raf ->
            val buf = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()).order(ByteOrder.LITTLE_ENDIAN)
            require(buf.get(0) == 'D'.code.toByte() && buf.get(3) == 'G'.code.toByte()) { "Not a map pack" }
            n = buf.getInt(8)
            val m = buf.getInt(12)
            var off = 16
            fun part(bytes: Int): ByteBuffer {
                buf.position(off)
                val s = buf.slice().order(ByteOrder.LITTLE_ENDIAN)
                s.limit(bytes)
                off += bytes
                return s
            }
            lat = part(4 * n).asFloatBuffer(); lon = part(4 * n).asFloatBuffer()
            comp = part(4 * n).asIntBuffer(); indptr = part(4 * (n + 1)).asIntBuffer()
            indices = part(4 * m).asIntBuffer(); w = part(4 * m).asFloatBuffer(); ename = part(4 * m).asIntBuffer()
        }
    }

    fun contains(la: Double, lo: Double, pad: Double = 0.05) =
        la in bbox[0] - pad..bbox[1] + pad && lo in bbox[2] - pad..bbox[3] + pad

    // ------------------------------------------------------------------ search
    fun search(query: String, la: Double, lo: Double, k: Int = 5): List<Place> {
        val words = Regex("\\p{L}[\\p{L}\\p{N}]*").findAll(query.lowercase()).map { it.value }
            .filter { it.length > 1 && it !in STOP }.toList()
        if (words.isEmpty()) return emptyList()
        val terms = words.toMutableSet()
        words.forEach { wd -> (SYNONYMS[wd] ?: SYNONYMS[wd.trimEnd('s')])?.split(' ')?.forEach { terms += it } }
        val c = cos(Math.toRadians(la))
        val order = "ORDER BY (p.lat-($la))*(p.lat-($la)) + (p.lon-($lo))*(p.lon-($lo))*${c * c} LIMIT $k"
        val rows = mutableListOf<Place>()
        val match = terms.flatMap { it.split('_') }.toSet().joinToString(" OR ") { "$it*" }
        val sql = "SELECT p.name, p.cat, p.lat, p.lon FROM poi_fts f JOIN poi p ON p.rowid = f.rowid " +
            "WHERE poi_fts MATCH ? $order"
        val cursor = try {
            db.rawQuery(sql, arrayOf(match))
        } catch (e: SQLiteException) { // no FTS on this phone: plain LIKE scan
            val like = terms.joinToString(" OR ") { "p.name LIKE ? OR p.cat LIKE ?" }
            db.rawQuery("SELECT p.name, p.cat, p.lat, p.lon FROM poi p WHERE $like $order",
                terms.flatMap { listOf("%$it%", "%$it%") }.toTypedArray())
        }
        cursor.use {
            while (it.moveToNext()) {
                val pl = it.getDouble(2); val po = it.getDouble(3)
                rows += Place(it.getString(0), it.getString(1), pl, po, Geo.dist(la, lo, pl, po), Geo.bearing(la, lo, pl, po))
            }
        }
        return rows
    }

    fun where(la: Double, lo: Double): String {
        val c = cos(Math.toRadians(la))
        db.rawQuery("SELECT name, lat, lon FROM poi WHERE cat IN ('place=city','place=town','place=village'," +
            "'place=hamlet','place=suburb','place=neighbourhood') ORDER BY (lat-($la))*(lat-($la)) + " +
            "(lon-($lo))*(lon-($lo))*${c * c} LIMIT 1", null).use {
            if (!it.moveToFirst()) return "in $name"
            val d = Geo.dist(la, lo, it.getDouble(1), it.getDouble(2))
            val rel = if (d < 800) "in" else "${Geo.fmt(d)} ${Geo.compass(Geo.bearing(it.getDouble(1), it.getDouble(2), la, lo))} of"
            return "$rel ${it.getString(0)}, $name"
        }
    }

    // ------------------------------------------------------------------ roads to draw
    fun roads(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double, maxCls: Int): List<Pair<Int, FloatArray>> {
        val out = mutableListOf<Pair<Int, FloatArray>>()
        db.rawQuery("SELECT cls, pts FROM road WHERE maxlat >= $minLat AND minlat <= $maxLat AND " +
            "maxlon >= $minLon AND minlon <= $maxLon AND cls <= $maxCls ORDER BY cls DESC LIMIT 25000", null).use {
            while (it.moveToNext()) {
                val bytes = it.getBlob(1)
                val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                val arr = FloatArray(fb.remaining()); fb.get(arr)
                out += it.getInt(0) to arr
            }
        }
        return out
    }

    // ------------------------------------------------------------------ routing
    private fun snap(la: Double, lo: Double, wantComp: Int = -1): Int {
        val c = cos(Math.toRadians(la)).toFloat()
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in 0 until n) {
            if (wantComp >= 0 && comp[i] != wantComp) continue
            val dy = lat[i] - la.toFloat()
            val dx = (lon[i] - lo.toFloat()) * c
            val d = dx * dx + dy * dy
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    private fun edgeName(u: Int, v: Int): String {
        for (k in indptr[u] until indptr[u + 1]) if (indices[k] == v) return names[ename[k]]
        return ""
    }

    fun route(la: Double, lo: Double, dest: Place, maxM: Float = 60000f): Route {
        val straight = Route(dest, listOf(la to lo, dest.lat to dest.lon), emptyList(), dest.dist, straightLine = true)
        if (n == 0) return straight
        val src = snap(la, lo)
        val dst = snap(dest.lat, dest.lon, comp[src])
        if (src < 0 || dst < 0) return straight
        val offTrail = Geo.dist(lat[dst].toDouble(), lon[dst].toDouble(), dest.lat, dest.lon)
        if (offTrail > 0.5 * dest.dist && offTrail > 300) return straight

        val dist = FloatArray(n) { Float.MAX_VALUE }
        val pred = IntArray(n) { -1 }
        val heap = MinHeap()
        dist[src] = 0f; heap.push(0f, src)
        while (heap.size > 0) {
            val d = heap.peekKey(); val u = heap.pop()
            if (u == dst) break
            if (d > dist[u] || d > maxM) continue
            for (k in indptr[u] until indptr[u + 1]) {
                val v = indices[k]; val nd = d + w[k]
                if (nd < dist[v]) { dist[v] = nd; pred[v] = u; heap.push(nd, v) }
            }
        }
        if (dist[dst] == Float.MAX_VALUE) return straight
        val path = ArrayList<Int>()
        var x = dst
        while (x != -1) { path += x; if (x == src) break; x = pred[x] }
        path.reverse()
        val pts = path.map { lat[it].toDouble() to lon[it].toDouble() }
        return Route(dest, pts, steps(path, dest), dist[dst].toDouble(), offTrail = offTrail)
    }

    private fun steps(path: List<Int>, dest: Place): List<Step> {
        fun la(i: Int) = lat[i].toDouble()
        fun lo(i: Int) = lon[i].toDouble()
        if (path.size < 2) return listOf(Step("You are at ${dest.name}", la(path[0]), lo(path[0]), 0.0))
        data class G(val name: String, val start: Int, val next: Int, var end: Int, var endPrev: Int, var dist: Double)
        val groups = mutableListOf<G>()
        for (i in 0 until path.size - 1) {
            val u = path[i]; val v = path[i + 1]
            val nm = edgeName(u, v)
            val d = Geo.dist(la(u), lo(u), la(v), lo(v))
            val cur = groups.lastOrNull()
            if (cur != null && cur.name == nm) { cur.dist += d; cur.end = v; cur.endPrev = u }
            else groups += G(nm, u, v, v, u, d)
        }
        val out = mutableListOf<Step>()
        var prevIn = 0.0
        groups.forEachIndexed { i, g ->
            val outB = Geo.bearing(la(g.start), lo(g.start), la(g.next), lo(g.next))
            val road = g.name.ifEmpty { "the path" }
            val text = if (i == 0) "Head ${Geo.compass(outB)} on $road" else {
                val d = (outB - prevIn + 540) % 360 - 180
                val side = if (d > 0) "right" else "left"
                val a = abs(d)
                when {
                    a < 25 -> "Continue onto $road"
                    a < 60 -> "Bear $side onto $road"
                    a < 140 -> "Turn $side onto $road"
                    else -> "Turn sharply $side onto $road"
                }
            }
            out += Step("$text for ${Geo.fmt(g.dist)}", la(g.start), lo(g.start), g.dist)
            prevIn = Geo.bearing(la(g.endPrev), lo(g.endPrev), la(g.end), lo(g.end))
        }
        out += Step("You have arrived at ${dest.name}", la(path.last()), lo(path.last()), 0.0)
        return out
    }

    override fun close() = db.close()
}

/** Binary min-heap of (float key, int value). */
private class MinHeap {
    private var keys = FloatArray(1024)
    private var vals = IntArray(1024)
    var size = 0
        private set

    fun push(k: Float, v: Int) {
        if (size == keys.size) { keys = keys.copyOf(size * 2); vals = vals.copyOf(size * 2) }
        var i = size++
        keys[i] = k; vals[i] = v
        while (i > 0) {
            val p = (i - 1) / 2
            if (keys[p] <= keys[i]) break
            swap(i, p); i = p
        }
    }

    fun peekKey() = keys[0]

    fun pop(): Int {
        val top = vals[0]
        size--
        keys[0] = keys[size]; vals[0] = vals[size]
        var i = 0
        while (true) {
            val l = 2 * i + 1; val r = l + 1
            var s = i
            if (l < size && keys[l] < keys[s]) s = l
            if (r < size && keys[r] < keys[s]) s = r
            if (s == i) break
            swap(i, s); i = s
        }
        return top
    }

    private fun swap(a: Int, b: Int) {
        val tk = keys[a]; keys[a] = keys[b]; keys[b] = tk
        val tv = vals[a]; vals[a] = vals[b]; vals[b] = tv
    }
}
