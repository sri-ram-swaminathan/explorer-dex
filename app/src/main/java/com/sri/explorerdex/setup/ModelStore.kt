package com.sri.explorerdex.setup

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File

/** Gets the 2.6 GB Gemma 4 E2B model onto the phone: download once, or import a file,
 *  or `adb push` it to Android/data/com.sri.explorerdex/files/. */
class ModelStore(private val context: Context) {
    companion object {
        const val FILE = "gemma-4-E2B-it.litertlm"
        const val URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/$FILE"
    }

    private val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    val file: File get() = File(context.getExternalFilesDir(null), FILE)
    val ready get() = file.exists() && file.length() > 500_000_000L
    private var downloadId = -1L

    fun startDownload(hfToken: String) {
        file.delete()
        val req = DownloadManager.Request(Uri.parse(URL))
            .setTitle("Explorer-Dex brain (Gemma 4)")
            .setDescription("One-time download, about 2.6 GB")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, null, FILE)
        if (hfToken.isNotBlank()) req.addRequestHeader("Authorization", "Bearer ${hfToken.trim()}")
        downloadId = dm.enqueue(req)
    }

    /** (fraction 0..1, failed, done) */
    fun progress(): Triple<Float, Boolean, Boolean> {
        if (downloadId < 0) return Triple(if (ready) 1f else 0f, false, ready)
        dm.query(DownloadManager.Query().setFilterById(downloadId)).use { c ->
            if (!c.moveToFirst()) return Triple(0f, true, false)
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            val frac = if (total > 0) got.toFloat() / total else 0f
            return Triple(frac, status == DownloadManager.STATUS_FAILED, status == DownloadManager.STATUS_SUCCESSFUL)
        }
    }

    fun importFrom(uri: Uri, onProgress: (Long) -> Unit) {
        val tmp = File(file.path + ".part")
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
        tmp.renameTo(file)
    }
}
