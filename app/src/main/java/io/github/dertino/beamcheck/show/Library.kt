package io.github.dertino.beamcheck.show

import android.content.Context
import java.io.ByteArrayOutputStream
import java.util.zip.InflaterInputStream

/**
 * Built-in QLC+ fixture library (Apache-2.0, see assets/library/QLCPLUS-LICENSE.txt), the same
 * pack the DMX Bridge plugin ships. Unpacked on first use (≈15 MB, takes a moment).
 */
class Library private constructor(private val data: ByteArray, val entries: List<Entry>) {

    class Entry(
        val manufacturer: String,
        val model: String,
        val kind: String,
        val file: String,
        val custom: Boolean,
        internal val start: Int,
        internal val len: Int,
    ) {
        val search = "$manufacturer $model $kind".lowercase().replace('_', ' ')
        val slug get() = slug(manufacturer, model)
        val title get() = "${manufacturer.replace('_', ' ')} $model"
    }

    fun text(e: Entry) = String(data, e.start, e.len, Charsets.UTF_8)

    /** All words must appear (manufacturer, model or type). */
    fun search(query: String, limit: Int = 300): List<Entry> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return entries.asSequence().filter { e -> words.all { e.search.contains(it) } }.take(limit).toList()
    }

    fun bySlug(slug: String) = entries.firstOrNull { it.slug == slug }

    fun type(e: Entry): FixtureType = Qxf.parse(LIB_PREFIX + e.slug, text(e))

    companion object {
        const val LIB_PREFIX = "lib:"

        @Volatile private var instance: Library? = null

        fun isLoaded() = instance != null

        /** Blocking – call from a background thread. */
        @Synchronized
        fun get(ctx: Context): Library {
            instance?.let { return it }
            val packed = ctx.assets.open("library/qlcplus-fixtures.pack").use { it.readBytes() }
            val out = ByteArrayOutputStream(16 * 1024 * 1024)
            InflaterInputStream(packed.inputStream()).use { it.copyTo(out) }
            var data = out.toByteArray()
            val entries = ArrayList<Entry>()
            var pos = 0
            while (pos < data.size) {
                var nl = pos
                while (nl < data.size && data[nl] != '\n'.code.toByte()) nl++
                if (nl >= data.size) break
                val f = String(data, pos, nl - pos, Charsets.UTF_8).split('\t')
                if (f.size < 5) break
                val len = f[4].toIntOrNull() ?: break
                val start = nl + 1
                if (start + len > data.size) break
                entries.add(Entry(f[0], f[1], f[2], f[3], false, start, len))
                pos = start + len
            }
            // own definitions (assets/library/custom)
            val extra = ByteArrayOutputStream()
            extra.write(data)
            for (name in ctx.assets.list("library/custom").orEmpty().filter { it.endsWith(".qxf") }) {
                val bytes = ctx.assets.open("library/custom/$name").use { it.readBytes() }
                val h = Qxf.header(String(bytes, Charsets.UTF_8)) ?: continue
                entries.add(Entry(h.first, h.second, h.third, name, true, extra.size(), bytes.size))
                extra.write(bytes)
            }
            data = extra.toByteArray()
            entries.sortWith(compareBy({ it.manufacturer.lowercase() }, { it.model.lowercase() }))
            return Library(data, entries).also { instance = it }
        }

        /** File-name style id, e.g. "eurolite_led_par_56" – same as the plugin's. */
        fun slug(manufacturer: String, model: String): String {
            val raw = "$manufacturer $model".lowercase()
            val sb = StringBuilder()
            for (c0 in raw) {
                val c = when (c0) { 'ä' -> 'a'; 'ö' -> 'o'; 'ü' -> 'u'; 'ß' -> 's'; else -> c0 }
                if ((c in 'a'..'z') || (c in '0'..'9')) sb.append(c)
                else if (!sb.endsWith('_')) sb.append('_')
            }
            return sb.toString().trim('_')
        }
    }
}
