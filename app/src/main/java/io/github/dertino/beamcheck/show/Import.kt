package io.github.dertino.beamcheck.show

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.dertino.beamcheck.show.Qxf.attr
import io.github.dertino.beamcheck.show.Qxf.kid
import io.github.dertino.beamcheck.show.Qxf.kids
import io.github.dertino.beamcheck.show.Qxf.txt
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Imports from the DMX Bridge plugin and QLC+: single patches (.dmxpatch), fixtures
 * (.fixture/.txt/.qxf), a zipped plugin config folder (.zip) and QLC+ projects (.qxw).
 */
class Importer(private val ctx: Context, private val store: ConfigStore) {

    class Result(val lines: MutableList<String> = ArrayList(), var patch: String? = null, var faderJson: String? = null)

    fun displayName(uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: "import"
    }

    /** Blocking (zip and library may take a moment) – call off the main thread. */
    fun import(uri: Uri): Result {
        val name = displayName(uri)
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalArgumentException("cannot read $name")
        return importBytes(name, bytes)
    }

    fun importBytes(name: String, bytes: ByteArray): Result {
        val ext = name.substringAfterLast('.', "").lowercase()
        val stem = name.substringBeforeLast('.')
        val r = Result()
        when {
            ext == "zip" || ext == "tinodmx" -> importZip(stem, bytes, r)
            ext == PatchFile.EXT -> r.patch = importPatchText(stem, String(bytes, Charsets.UTF_8), r)
            ext == "qxw" -> importWorkspace(stem, String(bytes, Charsets.UTF_8), r)
            ext == "qxf" -> {
                val text = String(bytes, Charsets.UTF_8)
                val h = Qxf.header(text) ?: throw IllegalArgumentException("$name: not a QLC+ fixture")
                val id = store.installQxf(Library.slug(h.first, h.second).ifEmpty { "fixture" }, text)
                r.lines.add(msg("Fixture „${h.first} ${h.second}“ übernommen ($id)", "Fixture “${h.first} ${h.second}” added ($id)"))
            }
            ext == "fixture" || ext == "txt" -> {
                val text = String(bytes, Charsets.UTF_8)
                // a .txt can be an old plugin patch as well
                if (ext == "txt" && looksLikePatch(text)) { r.patch = importPatchText(stem, text, r); return r }
                val id = freeFixtureId(slugOf(stem))
                FixtureText.parse(id, text) ?: throw IllegalArgumentException("$name: no channels found")
                File(store.fixturesDir, "$id.fixture").writeText(text)
                r.lines.add(msg("Fixture „$stem“ übernommen", "Fixture “$stem” added"))
            }
            else -> throw IllegalArgumentException(msg("$name: unbekanntes Format (.tinodmx, .dmxpatch, .fixture, .qxf, .qxw, .zip)",
                "$name: unknown format (.tinodmx, .dmxpatch, .fixture, .qxf, .qxw, .zip)"))
        }
        return r
    }

    private fun looksLikePatch(text: String) = FixtureText.cleanLines(text).filter { it.isNotEmpty() }
        .any { l -> l.split('|').size >= 4 && l.split('|')[2].trim().toIntOrNull() != null && !l.trim().first().isDigit() }

    private fun slugOf(s: String): String {
        val sb = StringBuilder()
        for (c0 in s.lowercase()) {
            val c = when (c0) { 'ä' -> 'a'; 'ö' -> 'o'; 'ü' -> 'u'; 'ß' -> 's'; else -> c0 }
            if (c in 'a'..'z' || c in '0'..'9') sb.append(c) else if (sb.isNotEmpty() && !sb.endsWith('_')) sb.append('_')
        }
        return sb.toString().trim('_').ifEmpty { "fixture" }
    }

    private fun freeFixtureId(base: String): String {
        val taken = store.fixtureFiles().map { it.first }.toSet()
        if (base !in taken) return base
        var k = 2
        while ("${base}_$k" in taken) k++
        return "${base}_$k"
    }

    private fun freePatchName(base: String): String {
        val clean = store.sanitizePatchName(base).ifEmpty { "Import" }
        val taken = store.listPatches().map { it.lowercase() }.toSet()
        if (clean.lowercase() !in taken) return clean
        var k = 2
        while ("$clean $k".lowercase() in taken) k++
        return "$clean $k"
    }

    private fun importPatchText(stem: String, text: String, r: Result): String {
        val doc = PatchFile.parse(text)
        val name = freePatchName(stem)
        store.writePatch(name, doc)
        r.lines.add(msg("Patch „$name“ mit ${doc.entries.size} Zeilen importiert", "Patch “$name” imported with ${doc.entries.size} lines"))
        return name
    }

    /**
     * A zipped DMX-Bridge config folder (with or without the top folder) or a TinoDMX backup
     * (the same plus tinodmx/…). Patch names are kept where possible, so scenes stay with them.
     */
    private fun importZip(stem: String, bytes: ByteArray, r: Result) {
        val entries = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val path = e.name.replace('\\', '/')
                if (path.split('/').any { it == ".." }) continue
                entries.add(path to z.readBytes())
            }
        }
        val patchMap = HashMap<String, String>()   // name in the zip ("" = default) → name here
        var fixtures = 0
        var shows = 0
        for ((path, data) in entries) {
            val segs = path.split('/')
            val file = segs.last()
            val fi = segs.indexOf("fixtures")
            val pi = segs.indexOf("patches")
            when {
                segs.contains("tinodmx") -> {}
                fi >= 0 && fi < segs.size - 1 -> {
                    val ext = file.substringAfterLast('.', "").lowercase()
                    if (ext !in listOf("fixture", "txt", "qxf")) continue
                    val rel = segs.subList(fi + 1, segs.size).joinToString("/")
                    val target = File(store.fixturesDir, rel)
                    if (!target.canonicalPath.startsWith(store.fixturesDir.canonicalPath)) continue
                    target.parentFile?.mkdirs()
                    // old plugin versions used .txt for fixtures
                    val out = if (ext == "txt") File(target.parentFile, target.nameWithoutExtension + ".fixture") else target
                    out.writeBytes(data)
                    fixtures++
                }
                pi >= 0 && (file.endsWith(".${PatchFile.EXT}") || file.endsWith(".txt")) -> {
                    val orig = file.substringBeforeLast('.')
                    val name = keepPatch(orig, String(data, Charsets.UTF_8), r)
                    patchMap[orig] = name; r.patch = name
                }
                file == "patch.${PatchFile.EXT}" || file == "patch.txt" -> {
                    val text = String(data, Charsets.UTF_8)
                    // default patch: into ours if that is still empty, else under the zip's name
                    val name = if (store.readPatch("").entries.isEmpty()) {
                        store.writePatch("", PatchFile.parse(text))
                        r.lines.add(msg("Standard-Patch übernommen", "Default patch taken over")); ""
                    } else importPatchText(stem, text, r)
                    patchMap[""] = name; r.patch = name
                }
                file == "config.txt" || file == "outputs.txt" -> {
                    val outs = ConfigStore.parseOutputs(String(data, Charsets.UTF_8))
                    if (outs.isNotEmpty()) {
                        store.writeOutputs(store.readOutputs() + outs)
                        r.lines.add(msg("${outs.size} Ausgänge übernommen", "${outs.size} outputs added"))
                        if (outs.values.any { !it.startsWith("artnet") && it != "off" })
                            r.lines.add(msg("USB-Ausgänge gehen auf Android nicht – diese Universen gehen per Art-Net raus.",
                                "USB outputs don't work on Android – those universes go out via Art-Net."))
                    }
                }
            }
        }
        // TinoDMX parts: scenes per patch, fader data
        val showDir = File(ctx.filesDir, "shows").apply { mkdirs() }
        for ((path, data) in entries) {
            val i = path.indexOf(Backup.SHOWS)
            if (i >= 0 && path.endsWith(".json")) {
                val orig = path.substring(i + Backup.SHOWS.length).removeSuffix(".json").let { if (it == "_default") "" else it }
                val name = patchMap[orig] ?: if (orig.isEmpty() || store.patchFile(orig).exists()) orig else null
                if (name == null) continue
                File(showDir, name.ifEmpty { "_default" } + ".json").writeBytes(data)
                shows++
            } else if (path.endsWith(Backup.FADER_JSON)) {
                r.faderJson = String(data, Charsets.UTF_8)
            }
        }
        if (shows > 0) r.lines.add(msg("$shows Shows mit Szenen übernommen", "$shows shows with scenes added"))
        if (fixtures > 0) r.lines.add(0, msg("$fixtures eigene Fixtures übernommen", "$fixtures own fixtures added"))
        if (r.lines.isEmpty() && r.faderJson == null) throw IllegalArgumentException(msg("Im ZIP ist kein DMX-Bridge-Ordner (patch.dmxpatch, patches/, fixtures/)",
            "The ZIP holds no DMX Bridge folder (patch.dmxpatch, patches/, fixtures/)"))
    }

    /** Same name if free or identical, else a free one. */
    private fun keepPatch(orig: String, text: String, r: Result): String {
        val clean = store.sanitizePatchName(orig)
        val f = if (clean.isNotEmpty()) store.patchFile(clean) else null
        if (f != null && (!f.exists() || PatchFile.parse(f.readText()) == PatchFile.parse(text))) {
            store.writePatch(clean, PatchFile.parse(text))
            r.lines.add(msg("Patch „$clean“ übernommen", "Patch “$clean” taken over"))
            return clean
        }
        return importPatchText(orig, text, r)
    }

    /** QLC+ project: devices and their universes; fixtures come from the built-in library. */
    private fun importWorkspace(stem: String, text: String, r: Result) {
        val root = Qxf.parseXml(text)
        val engine = (if (root.tagName == "Workspace") root.kid("Engine") else if (root.tagName == "Engine") root else null)
            ?: throw IllegalArgumentException(msg("Das ist keine QLC+-Projektdatei (.qxw)", "This is not a QLC+ project file (.qxw)"))
        val uniMap = HashMap<Int, Int>()
        engine.kid("InputOutputMap")?.kids("Universe")?.forEach { u ->
            val id = u.attr("ID")?.toIntOrNull() ?: return@forEach
            var ours = id
            for (o in u.kids("Output")) {
                if (o.attr("Plugin") == "ArtNet") o.kid("PluginParameters")?.attr("outputUni")?.toIntOrNull()?.let { ours = it }
            }
            uniMap[id] = ours.coerceIn(0, 32767)
        }
        val lib = Library.get(ctx)
        val doc = PatchDoc()
        for (f in engine.kids("Fixture")) {
            val manu = f.kid("Manufacturer")?.txt() ?: ""
            val model = f.kid("Model")?.txt() ?: ""
            val mode = f.kid("Mode")?.txt() ?: ""
            val label = (f.kid("Name")?.txt() ?: "").ifEmpty { model }
            val qlcUni = f.kid("Universe")?.txt()?.toIntOrNull() ?: 0
            val address = (f.kid("Address")?.txt()?.toIntOrNull() ?: 0) + 1
            val channels = (f.kid("Channels")?.txt()?.toIntOrNull() ?: 1).coerceAtLeast(1)
            val universe = uniMap[qlcUni] ?: qlcUni.coerceIn(0, 32767)
            if (manu.equals("generic", true) && model.equals("generic", true)) {
                doc.entries.add(PatchEntry(label, "generic_dimmer", universe, address, count = channels, spacing = 1))
                continue
            }
            val key = Library.slug(manu, model)
            val own = store.fixtureFiles().firstOrNull { (_, file) ->
                file.extension.equals("qxf", true) && Qxf.header(file.readText())?.let { Library.slug(it.first, it.second) } == key
            }
            val (fixture, defText) = when {
                own != null -> own.first to own.second.readText()
                lib.bySlug(key) != null -> (Library.LIB_PREFIX + key) to lib.text(lib.bySlug(key)!!)
                else -> {
                    r.lines.add(msg("„$label“ ($manu $model) nicht in der Bibliothek – übersprungen. Tipp: die .qxf-Datei extra importieren.",
                        "“$label” ($manu $model) not in the library – skipped. Tip: import its .qxf file as well."))
                    continue
                }
            }
            val modes = Qxf.modeNames(defText)
            val m = when {
                mode.isEmpty() || modes.size <= 1 -> null
                modes.any { it.equals(mode, true) } -> mode
                else -> { r.lines.add(msg("„$label“: Modus „$mode“ fehlt – erster Modus genommen", "“$label”: mode “$mode” missing – using the first")); null }
            }
            doc.entries.add(PatchEntry(label, fixture, universe, address, mode = m))
        }
        val name = freePatchName(stem)
        store.writePatch(name, doc)
        r.patch = name
        r.lines.add(0, msg("QLC+-Projekt als Patch „$name“ importiert: ${doc.entries.size} Geräte", "QLC+ project imported as patch “$name”: ${doc.entries.size} devices"))
        r.lines.add(msg("Szenen und Chaser aus QLC+ werden nicht übernommen.", "QLC+ scenes and chasers are not imported."))
    }

    private fun msg(de: String, en: String) = if (Lang.de) de else en
}
