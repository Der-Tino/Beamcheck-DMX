package io.github.dertino.beamcheck.show

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * First start: an example patch so the Show page shows right away what it can do –
 * an RGB pair left and right, a wall washer at the back, and one scene per song part
 * (intro, verse, chorus … changeover).
 */
object Demo {
    private const val PREF = "demo_created"
    private const val PREF_SONG = "demo_song_parts"

    private class Names(val left: String, val right: String, val wash: String) {
        val l = listOf("$left 1", "$left 2")
        val r = listOf("$right 1", "$right 2")
        val pars = l + r
        val all = pars + wash
    }

    private fun names() = Names(
        if (Lang.de) "PAR links" else "PAR left",
        if (Lang.de) "PAR rechts" else "PAR right",
        if (Lang.de) "Wallwash hinten" else "Wall wash rear",
    )

    fun ensure(ctx: Context, store: ConfigStore) {
        val prefs = ctx.getSharedPreferences("demo", Context.MODE_PRIVATE)
        val showFile = File(File(ctx.filesDir, "shows").apply { mkdirs() }, "_default.json")
        if (!prefs.getBoolean(PREF, false)) {
            prefs.edit().putBoolean(PREF, true).putBoolean(PREF_SONG, true).apply()
            // only into an empty app – never over a patch someone made or imported
            if (store.patchFile("").exists() || store.listPatches().size > 1) return
            val n = names()
            val doc = PatchDoc(
                mutableListOf(
                    PatchEntry(n.left, "generic_par_rgb", 0, 1, count = 2),
                    PatchEntry(n.right, "generic_par_rgb", 0, 7, count = 2),
                    PatchEntry(n.wash, "generic_wall_washer_rgbw", 0, 13),
                ),
                mutableListOf(
                    Group(if (Lang.de) "Links" else "Left", listOf(GroupMember(n.left, 1, emptyList()))),
                    Group(if (Lang.de) "Rechts" else "Right", listOf(GroupMember(n.right, 1, emptyList()))),
                ),
            )
            store.writePatch("", doc)
            val stage = JSONObject()
            stage.put(n.l[0], JSONArray().put(0.12).put(0.62)); stage.put(n.l[1], JSONArray().put(0.27).put(0.62))
            stage.put(n.r[0], JSONArray().put(0.73).put(0.62)); stage.put(n.r[1], JSONArray().put(0.88).put(0.62))
            stage.put(n.wash, JSONArray().put(0.5).put(0.18))
            val show = JSONObject().apply {
                put("scenes", songScenes(n)); put("grid", 4); put("bpm", 120.0); put("fade", 500L)
                put("master", 1.0); put("strobeHz", 10.0); put("stage", stage)
            }
            showFile.writeText(show.toString())
            return
        }
        // 2.4.x demo (red / blue / green / white, never changed): swap in the song parts once
        if (prefs.getBoolean(PREF_SONG, false)) return
        prefs.edit().putBoolean(PREF_SONG, true).apply()
        try {
            if (!showFile.exists()) return
            val o = JSONObject(showFile.readText())
            val a = o.optJSONArray("scenes") ?: return
            val used = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name") }
            val old = listOf(listOf("Rot", "Blau", "Grün", "Weiß"), listOf("Red", "Blue", "Green", "White"))
            if (used !in old) return
            val n = if (used[0] == "Rot") Names("PAR links", "PAR rechts", "Wallwash hinten") else Names("PAR left", "PAR right", "Wall wash rear")
            o.put("scenes", songScenes(n))
            showFile.writeText(o.toString())
        } catch (_: Exception) {}
    }

    private fun songScenes(n: Names): JSONArray {
        fun look(block: Look.() -> Unit) = Look().apply(block)
        fun Look.set(who: List<String>, c: Int, dim: Float = 1f) = who.forEach { color[it] = c; dimmer[it] = dim }
        fun Look.set(who: String, c: Int, dim: Float = 1f) = set(listOf(who), c, dim)
        fun fx(type: Int, who: List<String>, speed: Int, a: Int = 0xFF0000, b: Int = 0x0000FF, size: Float = 1f, fan: Float = 0.5f) =
            FxSlot(type, who, speed, size, fan, a, b)
        // speed = index into ShowEngine.DIVISIONS: 3 = 2 beats, 4 = 4 beats (one bar), 5 = 8, 6 = 16, 7 = 32
        val list = listOf(
            "Intro" to look {
                set(n.all, 0x0000FF, 0.6f)
                val w = fx(1, n.pars, 6, size = 0.6f, fan = 1f); n.pars.forEach { beamFx[it] = w }
            },
            "Verse" to look {
                set(n.pars, 0xFFB000, 0.8f); set(n.wash, 0x0080FF, 0.7f)
            },
            "Chorus" to look {
                set(n.pars, 0xFF0080); set(n.wash, 0xFFFFFF)
                val a = fx(2, n.pars, 3, a = 0xFF0080, b = 0x00FFFF); n.pars.forEach { colorFx[it] = a }
            },
            "Breakdown" to look {
                set(n.all, 0xFF0000, 0.9f)
                val w = fx(1, n.all, 5, size = 0.85f, fan = 0.5f); n.all.forEach { beamFx[it] = w }
            },
            "Bridge" to look {
                set(n.all, 0x7000FF, 0.8f)
                val f = fx(3, n.all, 6, a = 0x7000FF, b = 0x00FF90, fan = 0.6f); n.all.forEach { colorFx[it] = f }
            },
            "Solo" to look {
                set(n.l, 0xFFFFFF); set(n.r, 0x0000FF, 0.3f); set(n.wash, 0x0000FF, 0.4f)
            },
            "Drop" to look {
                set(n.all, 0xFF0000)
                val f = fx(7, n.all, 4, a = 0xFFFFFF, b = 0xFF0000); n.all.forEach { colorFx[it] = f }
                val p = fx(2, n.all, 4, size = 0.7f, fan = 0f); n.all.forEach { beamFx[it] = p }
            },
            "Outro" to look {
                set(n.all, 0xFF6000, 0.6f)
                val r = fx(0, n.all, 7, size = 1f, fan = 1f); n.all.forEach { colorFx[it] = r }
            },
            "Changeover" to look {
                set(n.all, 0xFFFFFF, 0.25f)
            },
        )
        val a = JSONArray()
        for ((name, l) in list) a.put(JSONObject().apply { put("name", name); put("look", l.toJson()) })
        return a
    }
}
