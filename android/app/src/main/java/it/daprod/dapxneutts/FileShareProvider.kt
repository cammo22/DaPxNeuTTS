package it.daprod.dapxneutts

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/** Condivide WAV e APK di aggiornamento senza dipendenze AndroidX. Solo files/ e cache/ dell'app. */
class FileShareProvider : ContentProvider() {
    private fun resolve(uri: Uri): File {
        val ctx = context!!
        val path = uri.pathSegments.joinToString("/")
        val base = if (path.startsWith("cache/")) ctx.cacheDir else ctx.filesDir
        val rel = path.removePrefix("cache/").removePrefix("files/")
        val f = File(base, rel).canonicalFile
        require(f.path.startsWith(base.canonicalFile.path)) { "percorso non consentito" }
        return f
    }
    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        val f = resolve(uri)
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf(f.name, f.length()))
        }
    }
    override fun getType(uri: Uri): String = when (resolve(uri).extension.lowercase()) {
        "apk" -> "application/vnd.android.package-archive"
        "wav" -> "audio/wav"
        else -> "application/octet-stream"
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        fun uriFor(ctx: android.content.Context, file: File): Uri {
            val cache = ctx.cacheDir.canonicalFile
            val f = file.canonicalFile
            val rel = if (f.path.startsWith(cache.path)) "cache/" + f.relativeTo(cache).path
                      else "files/" + f.relativeTo(ctx.filesDir.canonicalFile).path
            return Uri.Builder().scheme("content").authority(ctx.packageName + ".files").path(rel).build()
        }
    }
}
