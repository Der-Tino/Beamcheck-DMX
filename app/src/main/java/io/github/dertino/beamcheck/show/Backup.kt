package io.github.dertino.beamcheck.show

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Everything in one ZIP – laid out like the DMX Bridge plugin's folder, so the patches and
 * fixtures can go straight into it:
 *   patch.dmxpatch, patches/…, fixtures/…, outputs.txt      (plugin format)
 *   tinodmx/shows/<patch>.json                                (scenes, stage, show settings)
 *   tinodmx/fader.json                                        (lamps, presets, channels)
 */
object Backup {
    const val FADER_JSON = "tinodmx/fader.json"
    const val SHOWS = "tinodmx/shows/"

    fun build(ctx: Context, store: ConfigStore, faderJson: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun add(name: String, f: File) { z.putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            fun walk(dir: File, prefix: String) {
                for (f in dir.listFiles().orEmpty().sortedBy { it.name }) {
                    if (f.name.endsWith(".tmp") || f.name.endsWith(".bak")) continue
                    if (f.isDirectory) walk(f, "$prefix${f.name}/") else add(prefix + f.name, f)
                }
            }
            walk(store.dir, "")
            File(ctx.filesDir, "shows").listFiles().orEmpty().filter { it.extension == "json" }.forEach { add(SHOWS + it.name, it) }
            z.putNextEntry(ZipEntry(FADER_JSON)); z.write(faderJson.toByteArray()); z.closeEntry()
        }
        return out.toByteArray()
    }

    /** File for sharing, in the cache (served by [ShareProvider]). */
    fun shareFile(ctx: Context, bytes: ByteArray, name: String): Uri {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        File(dir, name).writeBytes(bytes)
        return Uri.parse("content://${ctx.packageName}.share/$name")
    }
}

/** Hands files from cache/share to other apps (WhatsApp, mail, Drive …) – no AndroidX needed. */
class ShareProvider : ContentProvider() {
    private fun file(uri: Uri): File? {
        val name = uri.lastPathSegment ?: return null
        if (name.contains('/') || name.startsWith(".")) return null
        return File(File(context!!.cacheDir, "share"), name).takeIf { it.exists() }
    }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val f = file(uri) ?: return null
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val f = file(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val c = MatrixCursor(cols)
        c.addRow(cols.map { if (it == OpenableColumns.SIZE) f.length() else f.name }.toTypedArray())
        return c
    }

    override fun getType(uri: Uri) = "application/zip"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
