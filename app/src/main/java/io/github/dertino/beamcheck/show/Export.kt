package io.github.dertino.beamcheck.show

import android.content.Context

/**
 * QLC+ workspace (.qxw): the patch as fixtures, the groups as fixture groups and every scene as a
 * QLC+ Scene with its DMX values. Effects can't be carried over – a scene with an effect is saved
 * as it looks at the start of the effect. Everything else (effects, stage, pads, fader layout)
 * goes into TinoDMX's own file.
 */
object Export {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun qxw(ctx: Context, show: LoadedShow, scenes: List<Scene>, engine: ShowEngine): String {
        val lib = try { Library.get(ctx) } catch (_: Exception) { null }
        val unis = show.fixtures.map { it.universe }.distinct().sorted()
        val qlcUni = unis.withIndex().associate { (i, u) -> u to i }
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE Workspace>\n")
        sb.append("<Workspace xmlns=\"http://www.qlcplus.org/Workspace\" CurrentWindow=\"FunctionManager\">\n")
        sb.append(" <Creator>\n  <Name>Q Light Controller Plus</Name>\n  <Version>4.13.1</Version>\n  <Author>TinoDMX</Author>\n </Creator>\n")
        sb.append(" <Engine>\n  <InputOutputMap>\n")
        for (u in unis) {
            // Art-Net output on our universe number, so it comes out where TinoDMX sent it
            sb.append("   <Universe Name=\"Universe ${u + 1}\" ID=\"${qlcUni[u]}\">\n")
            sb.append("    <Output Plugin=\"ArtNet\" Line=\"0\">\n     <PluginParameters outputUni=\"$u\"/>\n    </Output>\n   </Universe>\n")
        }
        sb.append("  </InputOutputMap>\n")
        for ((id, f) in show.fixtures.withIndex()) {
            val entry = if (f.typeId.startsWith(Library.LIB_PREFIX)) lib?.bySlug(f.typeId.removePrefix(Library.LIB_PREFIX)) else null
            val manu = entry?.manufacturer?.replace('_', ' ') ?: "Generic"
            val model = entry?.model ?: "Generic"
            sb.append("  <Fixture>\n")
            sb.append("   <Manufacturer>${esc(manu)}</Manufacturer>\n   <Model>${esc(model)}</Model>\n")
            sb.append("   <Mode>${esc(if (entry != null) f.modeName else "${f.channels.size} Channel")}</Mode>\n")
            sb.append("   <ID>$id</ID>\n   <Name>${esc(f.name)}</Name>\n")
            sb.append("   <Universe>${qlcUni[f.universe]}</Universe>\n   <Address>${f.address - 1}</Address>\n")
            sb.append("   <Channels>${f.channels.size}</Channels>\n  </Fixture>\n")
        }
        // groups: a row of heads each
        for ((gi, g) in show.doc.groups.withIndex()) {
            val members = show.fixtures.withIndex().filter { (_, f) ->
                val e = show.doc.entries.getOrNull(f.entry) ?: return@filter false
                g.members.any { m -> m.entry.equals(e.name, true) && (m.instances.isEmpty() || (f.instance + 1) in m.instances) }
            }
            if (members.isEmpty()) continue
            sb.append("  <FixtureGroup ID=\"$gi\">\n   <Name>${esc(g.name)}</Name>\n   <Size X=\"${members.size}\" Y=\"1\"/>\n")
            for ((x, m) in members.withIndex()) sb.append("   <Head X=\"$x\" Y=\"0\" Fixture=\"${m.index}\">0</Head>\n")
            sb.append("  </FixtureGroup>\n")
        }
        for ((sid, sc) in scenes.withIndex()) {
            val frames = engine.snapshot(sc.look)
            sb.append("  <Function ID=\"$sid\" Type=\"Scene\" Name=\"${esc(sc.name)}\">\n")
            sb.append("   <Speed FadeIn=\"${engine.fadeMs}\" FadeOut=\"0\" Duration=\"0\"/>\n")
            for ((id, f) in show.fixtures.withIndex()) {
                val fr = frames[f.universe] ?: continue
                val vals = f.channels.indices.joinToString(",") { c ->
                    val a = f.address - 1 + c
                    "$c," + (if (a in 0 until 512) fr[a].toInt() and 0xFF else 0)
                }
                sb.append("   <FixtureVal ID=\"$id\">$vals</FixtureVal>\n")
            }
            sb.append("  </Function>\n")
        }
        sb.append(" </Engine>\n</Workspace>\n")
        return sb.toString()
    }
}
