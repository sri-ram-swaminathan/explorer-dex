package com.sri.explorerdex.maps

import java.io.File

/** Installed map packs live in <files>/maps/<name>/. */
class MapStore(val root: File) {
    var packs: List<MapPack> = emptyList()
        private set

    init { root.mkdirs(); reload() }

    fun reload() {
        packs.forEach { runCatching { it.close() } }
        packs = root.listFiles().orEmpty().filter { File(it, "meta.json").exists() }.sortedBy { it.name }
            .mapNotNull { runCatching { MapPack(it) }.getOrNull() }
    }

    fun packAt(la: Double, lo: Double) = packs.firstOrNull { it.contains(la, lo) }

    /** Move a folder built by [MapBuilder] into place as map [name]. */
    fun install(built: File, name: String): String {
        val safe = name.lowercase().replace(Regex("[^\\p{L}0-9_-]+"), "-").trim('-').ifEmpty { "map" }
        val dest = File(root, safe)
        packs.firstOrNull { it.dir == dest }?.close()
        dest.deleteRecursively()
        if (!built.renameTo(dest)) { built.copyRecursively(dest, true); built.deleteRecursively() }
        reload()
        return "Map of $name saved. It works offline now."
    }

    fun remove(name: String): String {
        val p = packs.firstOrNull { it.name.equals(name, true) || it.dir.name.equals(name, true) }
            ?: return "No installed map called $name."
        p.close(); p.dir.deleteRecursively(); reload()
        return "Map of ${p.name} removed."
    }
}
