package com.sri.explorerdex.setup

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File

/** A downloadable brain. All are Gemma 4 with vision + audio, so every button keeps working. */
data class ModelOption(
    val id: String,
    val label: String,
    val repo: String,
    val file: String,
    val gb: Double,
    val note: String,
) {
    val url get() = "https://huggingface.co/litert-community/$repo/resolve/main/$file"
}

/** Gets a Gemma model onto the phone: download once, import a file, or
 *  `adb push` it to Android/data/com.sri.explorerdex/files/. */
class ModelStore(private val context: Context) {
    companion object {
        val OPTIONS = listOf(
            ModelOption("e2b-gpu", "LITE", "gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it-gpu.litertlm", 2.34,
                "Smallest. Needs a phone GPU that LiteRT supports (Pixel 7+, recent Samsung)."),
            ModelOption("e2b", "STANDARD", "gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", 2.59,
                "Recommended. Runs on GPU or CPU, works on any 8 GB phone."),
            ModelOption("e4b-gpu", "SMART", "gemma-4-E4B-it-litert-lm", "gemma-4-E4B-it-gpu.litertlm", 3.31,
                "Better answers and ID, about half the speed. GPU only, 12 GB RAM phones."),
            ModelOption("e4b", "SMART+", "gemma-4-E4B-it-litert-lm", "gemma-4-E4B-it.litertlm", 3.66,
                "Smart model that also runs on CPU. Slowest, 12 GB RAM phones."),
        )
    }

    private val prefs = context.getSharedPreferences("dex", Context.MODE_PRIVATE)
    private val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val dir get() = context.getExternalFilesDir(null)!!
    private var downloadId = -1L

    var selected: ModelOption
        get() = OPTIONS.firstOrNull { it.id == prefs.getString("model", "e2b") } ?: OPTIONS[1]
        set(v) { prefs.edit().putString("model", v.id).apply() }

    fun fileOf(o: ModelOption) = File(dir, o.file)
    val file: File get() = fileOf(selected)
    fun has(o: ModelOption) = fileOf(o).let { it.exists() && it.length() > o.gb * 0.9e9 }
    val ready get() = has(selected)

    /** Frees space by deleting every downloaded model except the one in use. */
    fun deleteOthers() = OPTIONS.filter { it != selected }.forEach { fileOf(it).delete() }

    fun startDownload(o: ModelOption, hfToken: String) {
        fileOf(o).delete()
        val req = DownloadManager.Request(Uri.parse(o.url))
            .setTitle("Explorer-Dex brain: Gemma 4 ${o.label}")
            .setDescription("One-time download, about ${o.gb} GB")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, null, o.file)
        if (hfToken.isNotBlank()) req.addRequestHeader("Authorization", "Bearer ${hfToken.trim()}")
        downloadId = dm.enqueue(req)
    }

    /** (fraction 0..1, failed, done) */
    fun progress(): Triple<Float, Boolean, Boolean> {
        if (downloadId < 0) return Triple(0f, true, false)
        dm.query(DownloadManager.Query().setFilterById(downloadId)).use { c ->
            if (!c.moveToFirst()) return Triple(0f, true, false)
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            val frac = if (total > 0) got.toFloat() / total else 0f
            return Triple(frac, status == DownloadManager.STATUS_FAILED, status == DownloadManager.STATUS_SUCCESSFUL)
        }
    }

    /** Copies a picked .litertlm file in. Its name picks the option; unknown names count as the selected one. */
    fun importFrom(uri: Uri, displayName: String?, onProgress: (Long) -> Unit): ModelOption {
        val o = OPTIONS.firstOrNull { displayName != null && displayName.equals(it.file, true) } ?: selected
        val tmp = File(dir, o.file + ".part")
        context.contentResolver.openInputStream(uri)!!.use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 20)
                var total = 0L
                while (true) {
                    val r = input.read(buf); if (r < 0) break
                    out.write(buf, 0, r); total += r; onProgress(total)
                }
            }
        }
        tmp.renameTo(fileOf(o))
        return o
    }
}
