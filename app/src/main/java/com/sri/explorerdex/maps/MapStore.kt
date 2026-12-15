package com.sri.explorerdex.maps

import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Installed map packs live in <files>/maps/<name>/. */
class MapStore(private val root: File) {
    var packs: List<MapPack> = emptyList()
        private set

    init { root.mkdirs(); reload() }

    fun reload() {
        packs.forEach { runCatching { it.close() } }
        packs = root.listFiles().orEmpty().filter { File(it, "meta.json").exists() }.sortedBy { it.name }
            .mapNotNull { runCatching { MapPack(it) }.getOrNull() }
    }

    fun packAt(la: Double, lo: Double) = packs.firstOrNull { it.contains(la, lo) }

    fun installZip(name: String, input: InputStream, onProgress: (Long) -> Unit = {}): String {
        val safe = name.lowercase().replace(Regex("[^a-z0-9_-]"), "-").ifEmpty { "map" }
        val tmp = File(root, ".$safe.tmp").apply { deleteRecursively(); mkdirs() }
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val out = File(tmp, File(e.name).name) // flatten, no path traversal
                out.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val r = zip.read(buf); if (r < 0) break
                        o.write(buf, 0, r); total += r; onProgress(total)
                    }
                }
            }
        }
        require(File(tmp, "meta.json").exists() && File(tmp, "graph.bin").exists()) { "That file is not an Explorer-Dex map pack." }
        val dest = File(root, safe)
        packs.firstOrNull { it.dir == dest }?.close()
        dest.deleteRecursively()
        tmp.renameTo(dest)
        reload()
        return "Map of $safe installed."
    }

    fun download(urlTemplate: String, region: String, onProgress: (Long) -> Unit): String {
        val slug = region.trim().lowercase().replace(' ', '-')
        var url = URL(urlTemplate.replace("{region}", slug))
        var conn: HttpURLConnection
        var hops = 0
        while (true) { // follow cross-host redirects (GitHub -> its asset CDN)
            conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20000; conn.readTimeout = 60000
            val code = conn.responseCode
            if (code in 300..399 && hops++ < 5) { url = URL(url, conn.getHeaderField("Location")); continue }
            if (code == 404) return "No map pack called '$slug' was found. Build it first with the 'Build map pack' GitHub action."
            if (code !in 200..299) return "Map download failed (HTTP $code)."
            break
        }
        return conn.inputStream.use { installZip(slug, it, onProgress) }
    }

    fun remove(name: String): String {
        val p = packs.firstOrNull { it.name.equals(name, true) || it.dir.name.equals(name, true) }
            ?: return "No installed map called $name."
        p.close(); p.dir.deleteRecursively(); reload()
        return "Map of ${p.name} removed."
    }
}
