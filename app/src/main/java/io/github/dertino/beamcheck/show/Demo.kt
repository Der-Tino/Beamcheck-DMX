package io.github.dertino.beamcheck.show

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * First start: an example patch so the Show page shows right away what it can do –
 * an RGB pair left and right, a wall washer at the back, scenes red / blue / green / white.
 */
object Demo {
    private const val PREF = "demo_created"

    fun ensure(ctx: Context, store: ConfigStore) {
        val prefs = ctx.getSharedPreferences("demo", Context.MODE_PRIVATE)
        if (prefs.getBoolean(PREF, false)) return
        prefs.edit().putBoolean(PREF, true).apply()
        // only into an empty app – never over a patch someone made or imported
        if (store.patchFile("").exists() || store.listPatches().size > 1) return
        val left = if (Lang.de) "PAR links" else "PAR left"
        val right = if (Lang.de) "PAR rechts" else "PAR right"
        val wash = if (Lang.de) "Wallwash hinten" else "Wall wash rear"
        val doc = PatchDoc(
            mutableListOf(
                PatchEntry(left, "generic_par_rgb", 0, 1, count = 2),
                PatchEntry(right, "generic_par_rgb", 0, 7, count = 2),
                PatchEntry(wash, "generic_wall_washer_rgbw", 0, 13),
            ),
            mutableListOf(
                Group(if (Lang.de) "Links" else "Left", listOf(GroupMember(left, 1, emptyList()))),
                Group(if (Lang.de) "Rechts" else "Right", listOf(GroupMember(right, 1, emptyList()))),
            ),
        )
        store.writePatch("", doc)

        val names = listOf("$left 1", "$left 2", "$right 1", "$right 2", wash)
        fun scene(name: String, color: Int) = JSONObject().apply {
            put("name", name)
            put("look", Look().apply { names.forEach { this.color[it] = color; dimmer[it] = 1f } }.toJson())
        }
        val scenes = JSONArray()
        scenes.put(scene(if (Lang.de) "Rot" else "Red", 0xFF0000))
        scenes.put(scene(if (Lang.de) "Blau" else "Blue", 0x0000FF))
        scenes.put(scene(if (Lang.de) "Grün" else "Green", 0x00FF00))
        scenes.put(scene(if (Lang.de) "Weiß" else "White", 0xFFFFFF))
        val stage = JSONObject()
        stage.put("$left 1", JSONArray().put(0.12).put(0.62)); stage.put("$left 2", JSONArray().put(0.27).put(0.62))
        stage.put("$right 1", JSONArray().put(0.73).put(0.62)); stage.put("$right 2", JSONArray().put(0.88).put(0.62))
        stage.put(wash, JSONArray().put(0.5).put(0.18))
        val show = JSONObject().apply {
            put("scenes", scenes); put("grid", 4); put("bpm", 120.0); put("fade", 500L)
            put("master", 1.0); put("strobeHz", 10.0); put("stage", stage)
        }
        File(File(ctx.filesDir, "shows").apply { mkdirs() }, "_default.json").writeText(show.toString())
    }
}
