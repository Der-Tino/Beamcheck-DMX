package io.github.dertino.beamcheck.show

import android.content.Context
import java.io.File

/** One line of a .dmxpatch file (same format as the DMX Bridge plugin). */
data class PatchEntry(
    var name: String,
    var fixture: String,
    var universe: Int,
    var address: Int,
    var mode: String? = null,
    var count: Int = 1,
    var spacing: Int? = null,
    var labels: List<String> = emptyList(),
    var addresses: List<Int?> = emptyList(),
    var shared: List<Int> = emptyList(),
) {
    fun instanceName(k: Int): String {
        val l = labels.getOrNull(k)?.trim().orEmpty()
        return when {
            l.isNotEmpty() -> l
            count > 1 -> "$name ${k + 1}"
            else -> name
        }
    }
}

/** "Moving Head:3@1+8" – channel 3 of line "Moving Head", devices 1 and 8 (empty = all). */
data class GroupMember(val entry: String, val channel: Int, val instances: List<Int>) {
    fun toText(): String {
        val s = "${entry.replace(',', ' ').replace('|', ' ')}:$channel"
        return if (instances.isEmpty()) s else s + "@" + instances.joinToString("+")
    }

    companion object {
        fun parse(t: String): GroupMember? {
            val at = t.indexOf('@')
            val left = if (at >= 0) t.substring(0, at) else t
            val inst = if (at >= 0) t.substring(at + 1) else null
            val colon = left.lastIndexOf(':'); if (colon < 0) return null
            val ch = left.substring(colon + 1).trim().toIntOrNull()?.takeIf { it >= 1 } ?: return null
            val instances = inst?.split('+', ' ', ';')?.mapNotNull { it.trim().toIntOrNull()?.takeIf { x -> x >= 1 } } ?: emptyList()
            return GroupMember(left.substring(0, colon).trim(), ch, instances)
        }
    }
}

data class Group(var name: String, var members: List<GroupMember>)

/** One real device in the patch, with its resolved channels. */
class PatchedFixture(
    val index: Int,
    val name: String,
    val entry: Int,          // index of its patch line
    val instance: Int,       // 0-based device number within the line
    val typeId: String,
    val typeName: String,
    val modeName: String,
    val universe: Int,
    val address: Int,        // 1-based
    val channels: List<FixtureChannel>,
) {
    val hasDimmer = channels.any { it.kind == ChanKind.DIMMER }
    fun has(k: ChanKind) = channels.any { it.kind == k }
    val hasColor = channels.any { it.kind.additive || it.kind == ChanKind.CYAN || it.kind == ChanKind.COLOR_WHEEL || it.kind == ChanKind.COLOR_MACRO }
    val canMove = has(ChanKind.PAN) || has(ChanKind.TILT)
    val isFog = has(ChanKind.FOG)
    val lightOutput = hasDimmer || hasColor
}

data class PatchDoc(val entries: MutableList<PatchEntry> = ArrayList(), val groups: MutableList<Group> = ArrayList())

/** A patch with resolved fixtures, ready for the show engine. */
class LoadedShow(
    val name: String,
    val doc: PatchDoc,
    val fixtures: List<PatchedFixture>,
    val messages: List<String>,
) {
    val universes: List<Int> get() = fixtures.map { it.universe }.distinct().sorted()
}

object PatchFile {
    const val EXT = "dmxpatch"

    private fun cell(s: String) = s.replace('|', '/').replace("#", "Nr.").replace(Regex("[\\n\\r\\t]"), " ").trim()

    fun parse(text: String, messages: MutableList<String>? = null): PatchDoc {
        val doc = PatchDoc()
        for ((ln0, line) in FixtureText.cleanLines(text).withIndex()) {
            if (line.isEmpty()) continue
            val ln = ln0 + 1
            val low = line.lowercase()
            val prefix = when { low.startsWith("gruppe ") -> 7; low.startsWith("group ") -> 6; else -> -1 }
            if (prefix > 0) {
                val rest = line.substring(prefix)
                val eq = rest.indexOf('=')
                if (eq < 0) { messages?.add("Line $ln: group without '='"); continue }
                val members = rest.substring(eq + 1).split(',').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { GroupMember.parse(it) }
                doc.groups.add(Group(rest.substring(0, eq).trim(), members))
                continue
            }
            val parts = line.split('|').map { it.trim() }
            if (parts.size < 4) { messages?.add("Line $ln: expected 'name | fixture | universe | address'"); continue }
            val tid = parts[1].lowercase().removeSuffix(".txt").removeSuffix(".qxf").removeSuffix(".fixture")
            val universe = parts[2].toIntOrNull()?.takeIf { it in 0..32767 } ?: run { messages?.add("Line $ln: universe '${parts[2]}' invalid"); null } ?: continue
            val address = parts[3].toIntOrNull()?.takeIf { it in 1..512 } ?: run { messages?.add("Line $ln: address '${parts[3]}' invalid"); null } ?: continue
            val e = PatchEntry(parts[0], tid, universe, address)
            for (extra in parts.drop(4).filter { it.isNotEmpty() }) {
                val eq = extra.indexOf('=')
                if (eq > 0) {
                    val v = extra.substring(eq + 1).trim()
                    when (extra.substring(0, eq).trim().lowercase()) {
                        "modus", "mode" -> e.mode = v
                        "anzahl", "count" -> v.toIntOrNull()?.takeIf { it in 1..512 }?.let { e.count = it }
                        "abstand", "spacing" -> v.toIntOrNull()?.takeIf { it in 1..512 }?.let { e.spacing = it }
                        "namen", "names" -> e.labels = v.split(',').map { it.trim() }
                        "adressen", "addresses" -> e.addresses = v.split(',').map { it.trim().toIntOrNull()?.takeIf { a -> a in 1..512 } }
                        "gemeinsam", "shared" -> e.shared = v.split(',', ' ', '+').mapNotNull { it.trim().toIntOrNull()?.takeIf { x -> x >= 1 } }
                    }
                } else if (extra.first() in "xX×" && extra.substring(1).trim().toIntOrNull() != null) {
                    e.count = extra.substring(1).trim().toInt().coerceIn(1, 512)
                } else {
                    e.mode = extra
                }
            }
            doc.entries.add(e)
        }
        return doc
    }

    fun write(doc: PatchDoc): String = buildString {
        append("# Patch list – saved by TinoDMX (same format as the DMX Bridge plugin)\n")
        append("# name | fixture | universe | start address | [mode=…] [count=n] [spacing=n]\n\n")
        val wName = (doc.entries.maxOfOrNull { cell(it.name).length } ?: 4).coerceAtLeast(4)
        val wFix = (doc.entries.maxOfOrNull { it.fixture.length } ?: 7).coerceAtLeast(7)
        for (e in doc.entries) {
            val sb = StringBuilder()
            sb.append(cell(e.name).padEnd(wName)).append(" | ").append(e.fixture.padEnd(wFix)).append(" | ")
                .append(e.universe).append(" | ").append(e.address)
            e.mode?.let { sb.append(" | mode=").append(cell(it)) }
            if (e.count > 1) sb.append(" | count=").append(e.count)
            e.spacing?.let { sb.append(" | spacing=").append(it) }
            val labels = e.labels.take(e.count).map { it.replace(',', ';').replace('|', ';').trim() }
            if (labels.any { it.isNotEmpty() }) sb.append(" | names=").append(labels.joinToString(", "))
            val addrs = e.addresses.take(e.count)
            if (addrs.any { it != null }) sb.append(" | addresses=").append(addrs.joinToString(", ") { it?.toString() ?: "-" })
            if (e.shared.isNotEmpty()) sb.append(" | shared=").append(e.shared.joinToString(","))
            append(sb.toString().trimEnd()).append('\n')
        }
        if (doc.groups.isNotEmpty()) {
            append("\n# group name = device:channel, device:channel@1+8\n")
            for (g in doc.groups) append("group ").append(g.name.replace('=', '-')).append(" = ")
                .append(g.members.joinToString(", ") { it.toText() }).append('\n')
        }
    }
}

/**
 * The config folder in app storage – laid out exactly like the plugin's DMX-Bridge folder,
 * so a zipped plugin folder can be imported as it is:
 *   patch.dmxpatch, patches/<name>.dmxpatch, fixtures/(sub folders/)*.fixture|.txt|.qxf
 */
class ConfigStore(private val ctx: Context) {
    val dir = File(ctx.filesDir, "config").apply { mkdirs() }
    val fixturesDir = File(dir, "fixtures").apply { mkdirs() }
    val patchesDir = File(dir, "patches").apply { mkdirs() }

    fun sanitizePatchName(name: String): String {
        val c = name.filter { it !in "/\\:*?\"<>|" && !it.isISOControl() }.take(60).trim().trim('.').trim()
        return if (c.equals("patch", true)) "" else c
    }

    fun patchFile(name: String) = if (name.isEmpty()) File(dir, "patch.${PatchFile.EXT}") else File(patchesDir, "$name.${PatchFile.EXT}")

    /** "" = default patch, then the named ones. */
    fun listPatches(): List<String> {
        val named = patchesDir.listFiles().orEmpty().filter { it.extension.equals(PatchFile.EXT, true) }
            .map { it.nameWithoutExtension }.filter { sanitizePatchName(it).isNotEmpty() }.sortedBy { it.lowercase() }
        return listOf("") + named
    }

    fun readPatch(name: String): PatchDoc = patchFile(name).takeIf { it.exists() }?.readText()?.let { PatchFile.parse(it) } ?: PatchDoc()

    fun writePatch(name: String, doc: PatchDoc) {
        val f = patchFile(name)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(PatchFile.write(doc))
        if (f.exists()) f.copyTo(File(f.parentFile, f.name + ".bak"), overwrite = true)
        tmp.renameTo(f)
    }

    fun deletePatch(name: String) { if (name.isNotEmpty()) patchFile(name).delete() }

    // ---- outputs per universe ("output 0 = artnet 192.168.1.50", same words as the plugin's config.txt)

    private val outputsFile get() = File(dir, "outputs.txt")

    /** universe → "artnet", "artnet <ip>", "off" or a plugin USB output (not possible on Android). */
    fun readOutputs(): Map<Int, String> = parseOutputs(outputsFile.takeIf { it.exists() }?.readText() ?: "")

    fun writeOutputs(m: Map<Int, String>) {
        outputsFile.writeText(buildString {
            append("# Output per universe (no entry: Art-Net to the target in the settings)\n")
            for ((u, v) in m.toSortedMap()) append("output ").append(u).append(" = ").append(v).append('\n')
        })
    }

    companion object {
        fun parseOutputs(text: String): Map<Int, String> {
            val m = LinkedHashMap<Int, String>()
            for (l in FixtureText.cleanLines(text)) {
                val eq = l.indexOf('='); if (eq < 0) continue
                val key = l.substring(0, eq).trim().lowercase()
                val rest = when { key.startsWith("ausgang") -> key.removePrefix("ausgang"); key.startsWith("output") -> key.removePrefix("output"); else -> continue }
                val u = rest.trim().toIntOrNull()?.takeIf { it in 0..32767 } ?: continue
                var v = l.substring(eq + 1).trim().replace(Regex("\\s+"), " ")
                val w = v.lowercase()
                if (w == "aus" || w == "none" || w == "nichts") v = "off"
                if (w.startsWith("art-net")) v = "artnet" + v.substring(7)
                m[u] = v
            }
            return m
        }
    }

    /** Own fixtures: id (file stem, lower case) → file. */
    fun fixtureFiles(): List<Pair<String, File>> {
        val out = ArrayList<Pair<String, File>>()
        fun walk(d: File, depth: Int) {
            for (f in d.listFiles().orEmpty()) {
                if (f.isDirectory) { if (depth < 3 && !f.name.startsWith(".")) walk(f, depth + 1); continue }
                val ext = f.extension.lowercase()
                if (ext == "fixture" || ext == "txt" || ext == "qxf") out.add(f.nameWithoutExtension.lowercase() to f)
            }
        }
        walk(fixturesDir, 0)
        return out.sortedBy { it.first }
    }

    fun templates(): List<Pair<String, String>> = ctx.assets.list("templates").orEmpty()
        .filter { it.endsWith(".fixture") }
        .map { it.removeSuffix(".fixture") to ctx.assets.open("templates/$it").use { s -> s.readBytes().toString(Charsets.UTF_8) } }

    /** All usable fixture types except the library: own files first, then the generic templates. */
    fun ownTypes(messages: MutableList<String>? = null): LinkedHashMap<String, FixtureType> {
        val map = LinkedHashMap<String, FixtureType>()
        for ((id, f) in fixtureFiles()) {
            if (map.containsKey(id)) continue
            try {
                val text = f.readText()
                val ft = if (f.extension.equals("qxf", true)) Qxf.parse(id, text) else FixtureText.parse(id, text)
                if (ft != null) map[id] = ft else messages?.add("fixtures/${f.name}: no channels")
            } catch (e: Exception) {
                messages?.add("fixtures/${f.name}: ${e.message}")
            }
        }
        for ((id, text) in templates()) if (!map.containsKey(id)) FixtureText.parse(id, text)?.let { map[id] = it }
        return map
    }

    /** Copies a QLC+ definition into fixtures/ under a free id; returns the id. */
    fun installQxf(baseId: String, text: String): String {
        var id = baseId
        var k = 2
        while (true) {
            val f = File(fixturesDir, "$id.qxf")
            if (!f.exists() || f.readText() == text) { f.writeText(text); return id }
            id = "${baseId}_$k"; k++
        }
    }

    /** Resolves a patch: fixture types (own, templates, lib:…), devices, addresses. */
    fun load(name: String): LoadedShow {
        val msgs = ArrayList<String>()
        val doc = readPatch(name)
        val types = ownTypes(msgs)
        val fixtures = ArrayList<PatchedFixture>()
        for ((ei, e) in doc.entries.withIndex()) {
            val ft = types[e.fixture] ?: if (e.fixture.startsWith(Library.LIB_PREFIX)) {
                try {
                    val lib = Library.get(ctx)
                    lib.bySlug(e.fixture.removePrefix(Library.LIB_PREFIX))?.let { lib.type(it) }?.also { types[e.fixture] = it }
                } catch (ex: Exception) { msgs.add("${e.name}: ${ex.message}"); null }
            } else null
            if (ft == null) { msgs.add("${e.name}: fixture '${e.fixture}' not found"); continue }
            val mode = ft.pickMode(e.mode)
            if (mode == null || mode.channels.isEmpty()) { msgs.add("${e.name}: mode '${e.mode}' not found"); continue }
            val len = mode.channels.size
            val step = e.spacing ?: len
            for (i in 0 until e.count) {
                val addr = e.addresses.getOrNull(i) ?: (e.address + i * step)
                if (addr + len - 1 > 512) { msgs.add("${e.instanceName(i)}: ends after 512"); break }
                fixtures.add(PatchedFixture(fixtures.size, e.instanceName(i), ei, i, e.fixture, ft.name, mode.name, e.universe, addr, mode.channels))
            }
        }
        return LoadedShow(name, doc, fixtures, msgs)
    }
}
