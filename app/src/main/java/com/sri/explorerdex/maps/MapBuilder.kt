package com.sri.explorerdex.maps

import android.database.sqlite.SQLiteDatabase
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Builds a map pack on the phone, straight from OpenStreetMap (Nominatim to find the place,
 * Overpass for roads and places). Same pack format as tools/mapbuild/build_pack.py.
 */
class MapBuilder(private val work: File) {
    data class Area(val name: String, val lat: Double, val lon: Double, val s: Double, val n: Double, val w: Double, val e: Double)

    companion object {
        const val MAX_HALF_KM = 12.0 // up to a 24 x 24 km square
        const val MIN_HALF_KM = 5.0
        private const val UA = "ExplorerDex/1.0 (offline travel guide)"
        private val OVERPASS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        )
        private val ROAD_CLASS = mapOf(
            "motorway" to 0, "motorway_link" to 0, "trunk" to 0, "trunk_link" to 0,
            "primary" to 1, "primary_link" to 1, "secondary" to 1, "secondary_link" to 1,
            "tertiary" to 2, "tertiary_link" to 2, "unclassified" to 2, "residential" to 2,
            "living_street" to 2, "road" to 2, "service" to 3, "pedestrian" to 3,
            "track" to 4, "footway" to 4, "path" to 4, "steps" to 4, "cycleway" to 4, "bridleway" to 4,
        )
        private val NO_WALK = setOf("motorway", "motorway_link", "trunk", "trunk_link")
        private const val RIVER = 5
        private val POI_KEYS = listOf("place", "amenity", "tourism", "shop", "healthcare", "emergency", "railway",
            "public_transport", "aeroway", "natural", "historic", "leisure", "mountain_pass", "man_made")
        private val SKIP = setOf("bench", "waste_basket", "parking_space", "vending_machine", "bicycle_parking", "tree",
            "platform", "stop_position", "level_crossing", "crossing", "switch", "buffer_stop")
    }

    // ------------------------------------------------------------------ where
    /** Find a place by name, or name the spot at [here] when [query] is blank. */
    fun locate(query: String, here: Pair<Double, Double>?): Area {
        val q = query.trim()
        val obj: JSONObject = if (q.isEmpty()) {
            val (la, lo) = here ?: throw IOException("No GPS fix yet. Type a place name, or go outside and try again.")
            runCatching { JSONObject(get("https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=12&lat=$la&lon=$lo")) }
                .getOrNull()?.takeIf { it.has("lat") }?.apply { put("lat", la.toString()); put("lon", lo.toString()); remove("boundingbox") }
                ?: JSONObject().put("lat", la.toString()).put("lon", lo.toString()).put("name", "my area")
        } else {
            val arr = JSONArray(get("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=" +
                URLEncoder.encode(q, "UTF-8")))
            if (arr.length() == 0) throw IOException("Couldn't find \"$q\". Try a town or village name.")
            arr.getJSONObject(0)
        }
        val la = obj.getString("lat").toDouble()
        val lo = obj.getString("lon").toDouble()
        var halfKm = MIN_HALF_KM
        obj.optJSONArray("boundingbox")?.let { b -> // [s, n, w, e]
            val hLat = (b.getString(1).toDouble() - b.getString(0).toDouble()) / 2 * 111.0
            val hLon = (b.getString(3).toDouble() - b.getString(2).toDouble()) / 2 * 111.0 * cos(Math.toRadians(la))
            halfKm = max(hLat, hLon).coerceIn(MIN_HALF_KM, MAX_HALF_KM)
        }
        val dLat = halfKm / 111.0
        val dLon = halfKm / (111.0 * max(0.2, cos(Math.toRadians(la))))
        val name = (obj.optString("name").ifBlank { obj.optString("display_name").substringBefore(',') })
            .ifBlank { q.ifBlank { "my area" } }
        return Area(name, la, lo, la - dLat, la + dLat, lo - dLon, lo + dLon)
    }

    // ------------------------------------------------------------------ build
    /** Download and build the pack for [a] into a new folder; returns it. */
    fun build(a: Area, status: (String) -> Unit): File {
        val out = File(work, ".build").apply { deleteRecursively(); mkdirs() }
        val bb = "${a.s},${a.w},${a.n},${a.e}"
        val roadsJson = File(out, "roads.json")
        val poisJson = File(out, "pois.json")
        status("Downloading roads and paths…")
        overpass("[out:json][timeout:180][maxsize:268435456];" +
            "(way[highway]($bb);way[waterway~\"^(river|stream|canal)$\"]($bb););out geom qt;", roadsJson) {
            status("Downloading roads and paths… ${it / 1_000_000} MB")
        }
        status("Downloading places…")
        overpass("[out:json][timeout:120];nwr[name][~\"^(${POI_KEYS.joinToString("|")})$\"~\".\"]($bb);out tags center qt;", poisJson) {
            status("Downloading places… ${it / 1_000_000} MB")
        }

        status("Building the map…")
        val db = SQLiteDatabase.openOrCreateDatabase(File(out, "places.sqlite"), null)
        db.execSQL("CREATE TABLE poi(id INTEGER PRIMARY KEY, name TEXT, name_en TEXT, cat TEXT, lat REAL, lon REAL)")
        db.execSQL("CREATE TABLE road(id INTEGER PRIMARY KEY, cls INTEGER, name TEXT, minlat REAL, maxlat REAL, minlon REAL, maxlon REAL, pts BLOB)")
        val g = Graph()
        db.beginTransaction()
        try {
            val insRoad = db.compileStatement("INSERT INTO road(cls,name,minlat,maxlat,minlon,maxlon,pts) VALUES(?,?,?,?,?,?,?)")
            val insPoi = db.compileStatement("INSERT INTO poi(name,name_en,cat,lat,lon) VALUES(?,?,?,?,?)")
            var count = 0
            elements(roadsJson) { el ->
                val t = el.tags
                val hw = t["highway"]
                val cls = if (hw != null) ROAD_CLASS[hw] else if (t["waterway"] != null) RIVER else null
                if (cls == null || el.geom.size < 4) return@elements
                val pts = el.geom.toList().chunked(2).filter { !it[0].isNaN() }.flatten().toDoubleArray()
                if (pts.size < 4) return@elements
                var la0 = 90.0; var la1 = -90.0; var lo0 = 180.0; var lo1 = -180.0
                val bytes = ByteBuffer.allocate(pts.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in pts.indices step 2) {
                    la0 = min(la0, pts[i]); la1 = max(la1, pts[i]); lo0 = min(lo0, pts[i + 1]); lo1 = max(lo1, pts[i + 1])
                    bytes.putFloat(pts[i].toFloat()); bytes.putFloat(pts[i + 1].toFloat())
                }
                insRoad.bindLong(1, cls.toLong()); insRoad.bindString(2, t["name"] ?: "")
                insRoad.bindDouble(3, la0); insRoad.bindDouble(4, la1); insRoad.bindDouble(5, lo0); insRoad.bindDouble(6, lo1)
                insRoad.bindBlob(7, bytes.array()); insRoad.executeInsert()
                val walk = cls != RIVER && hw !in NO_WALK && t["foot"] !in setOf("no", "private") &&
                    t["access"] !in setOf("no", "private")
                if (walk && el.nodes.size * 2 == el.geom.size) g.addWay(el.nodes, el.geom, t["name"] ?: t["ref"] ?: "")
                if (++count % 5000 == 0) status("Building the map… $count roads")
            }
            elements(poisJson) { el ->
                val nm = el.tags["name"] ?: return@elements
                if (el.tags["highway"] != null) return@elements
                val cat = POI_KEYS.firstNotNullOfOrNull { k -> el.tags[k]?.takeIf { it != "yes" && it !in SKIP }?.let { "$k=$it" } }
                    ?: return@elements
                if (el.lat.isNaN()) return@elements
                insPoi.bindString(1, nm)
                el.tags["name:en"]?.let { insPoi.bindString(2, it) } ?: insPoi.bindNull(2)
                insPoi.bindString(3, cat); insPoi.bindDouble(4, el.lat); insPoi.bindDouble(5, el.lon)
                insPoi.executeInsert()
            }
            db.execSQL("CREATE INDEX road_lat ON road(minlat)")
            db.execSQL("CREATE INDEX road_cls ON road(cls)")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        runCatching { // full-text search; MapPack falls back to LIKE if this phone's SQLite lacks FTS4
            db.execSQL("CREATE VIRTUAL TABLE poi_fts USING fts4(content=\"poi\", name, name_en, cat)")
            db.execSQL("INSERT INTO poi_fts(poi_fts) VALUES('rebuild')")
        }
        db.close()
        roadsJson.delete(); poisJson.delete()
        File(out, "places.sqlite-journal").delete()

        status("Building walking routes…")
        val (n, m) = g.write(File(out, "graph.bin"))
        File(out, "names.json").writeText(JSONArray(g.names).toString())
        File(out, "meta.json").writeText(JSONObject()
            .put("name", a.name).put("bbox", JSONArray(listOf(a.s, a.n, a.w, a.e)))
            .put("source", "OpenStreetMap (Overpass)").put("nodes", n).put("edges", m).put("format", 1).toString(1))
        return out
    }

    // ------------------------------------------------------------------ network
    private fun open(url: String, post: String? = null): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", UA)
        c.connectTimeout = 20_000; c.readTimeout = 660_000
        if (post != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(("data=" + URLEncoder.encode(post, "UTF-8")).toByteArray()) }
        }
        return c
    }

    private fun get(url: String): String {
        val c = open(url)
        if (c.responseCode !in 200..299) throw IOException("Place search failed (HTTP ${c.responseCode}). Check the internet connection.")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun overpass(query: String, dest: File, onBytes: (Long) -> Unit) {
        var last: Exception? = null
        for (attempt in 0 until 2) for (server in OVERPASS) {
            if (attempt > 0) Thread.sleep(15_000) // servers are often briefly busy
            try {
                val c = open(server, query)
                if (c.responseCode !in 200..299) { last = IOException("map server busy (HTTP ${c.responseCode})"); continue }
                var total = 0L
                c.inputStream.use { inp -> dest.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16)
                    while (true) { val r = inp.read(buf); if (r < 0) break; o.write(buf, 0, r); total += r; onBytes(total) }
                } }
                val head = dest.bufferedReader().use { r -> CharArray(1).also { r.read(it) }[0] }
                if (head != '{') { last = IOException("map server sent an error page"); continue }
                if (dest.tail().contains("runtime error")) { // Overpass reports timeouts/too-big inside a 200 reply
                    last = IOException("map server could not finish (busy or area too big)"); continue
                }
                return
            } catch (e: IOException) { last = e }
        }
        throw IOException("Couldn't download the map: ${last?.message}. Try again in a few minutes.")
    }

    private fun File.tail(): String = java.io.RandomAccessFile(this, "r").use { f ->
        val k = min(f.length(), 1500L).toInt(); f.seek(f.length() - k)
        ByteArray(k).also { f.readFully(it) }.toString(Charsets.UTF_8)
    }

    // ------------------------------------------------------------------ JSON (streamed: files can be 100+ MB)
    private class El {
        val tags = HashMap<String, String>()
        var nodes = LongArray(0)
        var geom = DoubleArray(0) // lat0, lon0, lat1, lon1 ...
        var lat = Double.NaN; var lon = Double.NaN
    }

    private fun elements(f: File, each: (El) -> Unit) {
        JsonReader(f.bufferedReader(Charsets.UTF_8, 1 shl 16)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() != "elements") { r.skipValue(); continue }
                r.beginArray()
                while (r.hasNext()) each(readEl(r))
                r.endArray()
            }
            r.endObject()
        }
    }

    private fun readEl(r: JsonReader): El {
        val el = El()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "tags" -> { r.beginObject(); while (r.hasNext()) { val k = r.nextName(); el.tags[k] = r.nextString() }; r.endObject() }
                "lat" -> el.lat = r.nextDouble()
                "lon" -> el.lon = r.nextDouble()
                "center" -> { r.beginObject(); while (r.hasNext()) when (r.nextName()) {
                    "lat" -> el.lat = r.nextDouble(); "lon" -> el.lon = r.nextDouble(); else -> r.skipValue() }; r.endObject() }
                "nodes" -> { val l = ArrayList<Long>(); r.beginArray(); while (r.hasNext()) l += r.nextLong(); r.endArray()
                    el.nodes = l.toLongArray() }
                "geometry" -> {
                    val l = ArrayList<Double>(); r.beginArray()
                    while (r.hasNext()) {
                        if (r.peek() == JsonToken.NULL) { r.nextNull(); l += Double.NaN; l += Double.NaN; continue }
                        var la = Double.NaN; var lo = Double.NaN
                        r.beginObject(); while (r.hasNext()) when (r.nextName()) {
                            "lat" -> la = r.nextDouble(); "lon" -> lo = r.nextDouble(); else -> r.skipValue() }
                        r.endObject(); l += la; l += lo
                    }
                    r.endArray(); el.geom = l.toDoubleArray()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return el
    }

    // ------------------------------------------------------------------ walking graph (CSR, like build_pack.py)
    private class Graph {
        val names = arrayListOf("")
        private val nameIx = hashMapOf("" to 0)
        private val ix = HashMap<Long, Int>()
        private var lat = FloatArray(1 shl 16); private var lon = FloatArray(1 shl 16); private var n = 0
        private var ea = IntArray(1 shl 16); private var eb = IntArray(1 shl 16)
        private var ew = FloatArray(1 shl 16); private var en = IntArray(1 shl 16); private var m = 0

        private fun node(id: Long, la: Double, lo: Double): Int = ix.getOrPut(id) {
            if (n == lat.size) { lat = lat.copyOf(n * 2); lon = lon.copyOf(n * 2) }
            lat[n] = la.toFloat(); lon[n] = lo.toFloat(); n++
        }

        fun addWay(ids: LongArray, g: DoubleArray, name: String) {
            val ni = nameIx.getOrPut(name) { names += name; names.size - 1 }
            var prev = -1; var pla = 0.0; var plo = 0.0
            for (i in ids.indices) {
                val la = g[2 * i]; val lo = g[2 * i + 1]
                if (la.isNaN()) { prev = -1; continue }
                val cur = node(ids[i], la, lo)
                if (prev >= 0 && prev != cur) {
                    if (m == ea.size) { ea = ea.copyOf(m * 2); eb = eb.copyOf(m * 2); ew = ew.copyOf(m * 2); en = en.copyOf(m * 2) }
                    ea[m] = prev; eb[m] = cur; ew[m] = max(0.1, Geo.dist(pla, plo, la, lo)).toFloat(); en[m] = ni; m++
                }
                prev = cur; pla = la; plo = lo
            }
        }

        /** Writes graph.bin; returns (nodes, directed edges). */
        fun write(f: File): Pair<Int, Int> {
            // undirected -> directed, bucketed by source
            val deg = IntArray(n + 1)
            for (k in 0 until m) { deg[ea[k] + 1]++; deg[eb[k] + 1]++ }
            for (i in 0 until n) deg[i + 1] += deg[i]
            val fill = deg.copyOf()
            val dst = IntArray(2 * m); val w = FloatArray(2 * m); val nm = IntArray(2 * m)
            fun put(s: Int, d: Int, k: Int) { val p = fill[s]++; dst[p] = d; w[p] = ew[k]; nm[p] = en[k] }
            for (k in 0 until m) { put(ea[k], eb[k], k); put(eb[k], ea[k], k) }
            // drop duplicate (src, dst) pairs, keep the shortest
            val indptr = IntArray(n + 1)
            var o = 0
            for (s in 0 until n) {
                indptr[s] = o
                val start = o
                for (p in deg[s] until deg[s + 1]) {
                    var dup = -1
                    for (q in start until o) if (dst[q] == dst[p]) { dup = q; break }
                    if (dup < 0) { dst[o] = dst[p]; w[o] = w[p]; nm[o] = nm[p]; o++ }
                    else if (w[p] < w[dup]) { w[dup] = w[p]; nm[dup] = nm[p] }
                }
            }
            indptr[n] = o
            // connected components (BFS)
            val comp = IntArray(n) { -1 }
            val queue = IntArray(n)
            var c = 0
            for (s in 0 until n) {
                if (comp[s] >= 0) continue
                var h = 0; var t = 0
                queue[t++] = s; comp[s] = c
                while (h < t) {
                    val u = queue[h++]
                    for (k in indptr[u] until indptr[u + 1]) { val v = dst[k]; if (comp[v] < 0) { comp[v] = c; queue[t++] = v } }
                }
                c++
            }
            val bytes = 16L + 4L * (3 * n + (n + 1) + 3 * o)
            java.io.RandomAccessFile(f, "rw").use { raf ->
                raf.setLength(bytes)
                val mapped = raf.channel.map(java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, bytes)
                val b = mapped.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                b.put("DEXG".toByteArray()); b.putInt(1); b.putInt(n); b.putInt(o)
                for (i in 0 until n) b.putFloat(lat[i])
                for (i in 0 until n) b.putFloat(lon[i])
                for (i in 0 until n) b.putInt(comp[i])
                for (i in 0..n) b.putInt(indptr[i])
                for (i in 0 until o) b.putInt(dst[i])
                for (i in 0 until o) b.putFloat(w[i])
                for (i in 0 until o) b.putInt(nm[i])
                mapped.force()
                Unit
            }
            return n to o
        }
    }
}
