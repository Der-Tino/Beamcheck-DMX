package io.github.dertino.beamcheck.show

/**
 * Fixture model – a port of the DMX Bridge plugin's (config.rs) so patches, fixture files
 * and QLC+ definitions mean exactly the same in both.
 */

enum class ChanKind(val keyword: String, val labelDe: String, val labelEn: String, vararg val keys: String) {
    DIMMER("dimmer", "Dimmer", "Dimmer", "dimmer", "master", "intensity", "intensität", "helligkeit"),
    DIMMER_FINE("dimmer_fine", "Dimmer fein", "Dimmer fine", "dimmer_fein", "dimmer_fine"),
    RED("red", "Rot", "Red", "rot", "red", "r"),
    GREEN("green", "Grün", "Green", "grün", "gruen", "green", "g"),
    BLUE("blue", "Blau", "Blue", "blau", "blue", "b"),
    WHITE("white", "Weiß", "White", "weiß", "weiss", "white", "w"),
    AMBER("amber", "Amber", "Amber", "amber", "a"),
    UV("uv", "UV", "UV", "uv", "u"),
    LIME("lime", "Lime", "Lime", "lime"),
    INDIGO("indigo", "Indigo", "Indigo", "indigo"),
    CYAN("cyan", "Cyan", "Cyan", "cyan", "c"),
    MAGENTA("magenta", "Magenta", "Magenta", "magenta", "m"),
    YELLOW("yellow", "Gelb", "Yellow", "gelb", "yellow", "y"),
    COLOR_WHEEL("colorwheel", "Farbrad", "Color wheel", "farbrad", "colorwheel", "color_wheel"),
    COLOR_MACRO("colormacro", "Farbmakro", "Color macro", "farbmakro", "colormacro", "color_macro"),
    CTO("cto", "Farbtemperatur", "Color temp.", "cto", "farbtemperatur", "ctc", "ctb"),
    SHUTTER("strobe", "Strobe/Shutter", "Strobe/Shutter", "strobe", "strobo", "shutter", "blitz"),
    PAN("pan", "Pan", "Pan", "pan"),
    PAN_FINE("pan_fine", "Pan fein", "Pan fine", "pan_fein", "pan_fine"),
    TILT("tilt", "Tilt", "Tilt", "tilt"),
    TILT_FINE("tilt_fine", "Tilt fein", "Tilt fine", "tilt_fein", "tilt_fine"),
    PT_SPEED("pt_speed", "Pan/Tilt-Speed", "Pan/tilt speed", "pt_speed", "pan_tilt_speed", "bewegung_speed"),
    GOBO("gobo", "Gobo", "Gobo", "gobo"),
    GOBO_ROTATION("gobo_rotation", "Gobo-Rotation", "Gobo rotation", "gobo_rotation", "goborotation"),
    PRISM("prism", "Prisma", "Prism", "prisma", "prism"),
    PRISM_ROTATION("prism_rotation", "Prisma-Rotation", "Prism rotation", "prisma_rotation", "prism_rotation"),
    FOCUS("focus", "Fokus", "Focus", "fokus", "focus"),
    ZOOM("zoom", "Zoom", "Zoom", "zoom"),
    IRIS("iris", "Iris", "Iris", "iris"),
    FROST("frost", "Frost", "Frost", "frost"),
    ROTATION("rotation", "Rotation", "Rotation", "rotation", "drehung"),
    EFFECT("effect", "Effekt/Programm", "Effect/program", "effekt", "effect", "programm", "program", "makro", "macro", "modus"),
    EFFECT_SPEED("speed", "Speed", "Speed", "speed", "geschwindigkeit", "effekt_speed"),
    FOG("fog", "Nebel", "Fog", "nebel", "fog", "haze", "hazer"),
    MAINTENANCE("maintenance", "Wartung", "Maintenance", "wartung", "maintenance", "reset"),
    OTHER("other", "Sonst", "Other", "sonst", "other", "sonstiges", "nichts", "-");

    fun label(): String = if (Lang.de) labelDe else labelEn

    /** Additive light colours (preview, master without a dimmer channel). */
    val additive: Boolean
        get() = this == RED || this == GREEN || this == BLUE || this == WHITE || this == AMBER ||
            this == UV || this == LIME || this == INDIGO

    companion object {
        fun parse(s: String): ChanKind? {
            val l = s.trim().lowercase()
            return values().firstOrNull { k -> k.keys.contains(l) }
        }
    }
}

object Lang {
    val de: Boolean get() = java.util.Locale.getDefault().language == "de"
}

sealed class Effect {
    object Nothing : Effect()
    object Open : Effect()
    object Closed : Effect()
    data class Strobe(val from: Float, val to: Float, val random: Boolean) : Effect()
    data class Color(val c: Int, val c2: Int?) : Effect()
    object Text : Effect()
}

data class Capability(val min: Int, val max: Int, val effect: Effect, val label: String) {
    fun contains(v: Int) = v in min..max

    fun strobeHz(v: Int): Float? {
        val e = effect as? Effect.Strobe ?: return null
        if (max <= min) return e.from
        val t = ((v - min).toFloat() / (max - min)).coerceIn(0f, 1f)
        return e.from + (e.to - e.from) * t
    }

    /** DMX value for a wanted frequency (null if outside this range). */
    fun valueForHz(hz: Float): Int? {
        val e = effect as? Effect.Strobe ?: return null
        val lo = minOf(e.from, e.to); val hi = maxOf(e.from, e.to)
        if (hz < lo - 1e-3f || hz > hi + 1e-3f) return null
        if (kotlin.math.abs(e.to - e.from) < 1e-6f || max == min) return min
        val t = ((hz - e.from) / (e.to - e.from)).coerceIn(0f, 1f)
        return Math.round(min + t * (max - min))
    }
}

data class FixtureChannel(val kind: ChanKind, val label: String, val rest: Int, val caps: List<Capability>) {
    fun capAt(v: Int) = caps.firstOrNull { it.contains(v) }
    fun openValue(): Int? = caps.firstOrNull { it.effect == Effect.Open }?.let { (it.min + it.max) / 2 }
    fun closedValue(): Int? = caps.firstOrNull { it.effect == Effect.Closed }?.let { (it.min + it.max) / 2 }

    /** Best value to strobe at about [hz] (non-random strobe ranges first). */
    fun strobeValue(hz: Float): Int? {
        val strobes = caps.filter { (it.effect as? Effect.Strobe)?.random == false }
        for (c in strobes) c.valueForHz(hz)?.let { return it }
        // outside every range: take the nearest end of the first strobe range
        val c = strobes.firstOrNull() ?: return null
        val e = c.effect as Effect.Strobe
        val lowEnd = if (e.from <= e.to) c.min else c.max
        val highEnd = if (e.from <= e.to) c.max else c.min
        return if (hz < minOf(e.from, e.to)) lowEnd else highEnd
    }
}

data class FixtureMode(val name: String, val channels: List<FixtureChannel>)

data class FixtureType(val id: String, val name: String, val modes: List<FixtureMode>) {
    fun pickMode(req: String?): FixtureMode? {
        if (req.isNullOrBlank()) return modes.firstOrNull()
        val r = req.lowercase()
        return modes.firstOrNull { it.name.lowercase() == r } ?: modes.firstOrNull { it.name.lowercase().contains(r) }
    }
}

object FixtureText {
    /** Strobe range when nothing is given (typical PARs: 1–25 Hz). */
    const val STROBE_FROM = 1f
    const val STROBE_TO = 25f

    fun defaultShutterCaps() = listOf(
        Capability(0, 9, Effect.Open, if (Lang.de) "offen" else "open"),
        Capability(10, 255, Effect.Strobe(STROBE_FROM, STROBE_TO, false), "Strobe"),
    )

    fun finalize(ch: FixtureChannel): FixtureChannel {
        val caps = if (ch.kind == ChanKind.SHUTTER && ch.caps.isEmpty()) defaultShutterCaps() else ch.caps
        return ch.copy(caps = caps.sortedBy { it.min })
    }

    /** "#ff8800", "ff8800" or a colour name → 0xRRGGBB */
    fun parseColor(s: String): Int? {
        val l = s.trim().lowercase()
        val named = when (l) {
            "rot", "red" -> 0xff0000
            "grün", "gruen", "green" -> 0x00ff00
            "blau", "blue" -> 0x0000ff
            "weiß", "weiss", "white" -> 0xffffff
            "gelb", "yellow" -> 0xffff00
            "cyan" -> 0x00ffff
            "magenta" -> 0xff00ff
            "orange" -> 0xff8000
            "pink" -> 0xff69b4
            "lila", "violett", "purple" -> 0x8000ff
            "amber" -> 0xffbf00
            "uv" -> 0x6a00ff
            "warmweiß", "warmweiss", "warmwhite" -> 0xffd8a8
            "kaltweiß", "kaltweiss", "coldwhite" -> 0xe8f0ff
            else -> null
        }
        if (named != null) return named
        val hex = l.trimStart('#')
        if (hex.length != 6) return null
        return hex.toIntOrNull(16)
    }

    private fun parseRange(s: String): Pair<Int, Int>? {
        val i = s.indexOf('-'); if (i < 0) return null
        val a = s.substring(0, i).trim().toIntOrNull() ?: return null
        val b = s.substring(i + 1).trim().toIntOrNull() ?: return null
        if (a !in 0..255 || b !in 0..255 || a > b) return null
        return a to b
    }

    fun parseEffect(s: String): Effect {
        val l = s.trim().lowercase()
        val words = l.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val word = words.firstOrNull() ?: ""
        val rest = words.drop(1)
        return when (word) {
            "", "aus", "nichts", "-", "none", "keine", "off" -> Effect.Nothing
            "offen", "open", "an", "on" -> Effect.Open
            "zu", "geschlossen", "closed", "blackout" -> Effect.Closed
            "strobe", "strobo", "puls", "pulse", "zufall", "random" -> {
                val random = word == "zufall" || word == "random"
                val raw = rest.joinToString(" ")
                val perMinute = raw.contains("bpm")
                val nums = raw.replace("bpm", " ").replace("hz", " ").replace(',', '.')
                    .split(Regex("[\\s\\-–]+")).filter { it.isNotEmpty() }.mapNotNull { it.toFloatOrNull() }
                val k = if (perMinute) 1f / 60f else 1f
                when (nums.size) {
                    0 -> Effect.Strobe(STROBE_FROM, STROBE_TO, random)
                    1 -> Effect.Strobe(nums[0] * k, nums[0] * k, random)
                    else -> Effect.Strobe(nums[0] * k, nums[1] * k, random)
                }
            }
            "farbe", "color", "colour" -> {
                val cols = rest.mapNotNull { parseColor(it) }
                when (cols.size) {
                    0 -> Effect.Text
                    1 -> Effect.Color(cols[0], null)
                    else -> Effect.Color(cols[0], cols[1])
                }
            }
            else -> Effect.Text
        }
    }

    /** '#' starts a comment – except right before a hex colour (#ff0000). */
    fun stripComment(l: String): String {
        var i = 0
        while (true) {
            val pos = l.indexOf('#', i)
            if (pos < 0) return l
            val hex = l.length >= pos + 7 && (pos + 1 until pos + 7).all { l[it].isLetterOrDigit() && l[it].lowercaseChar() in "0123456789abcdef" } &&
                (pos + 7 >= l.length || !l[pos + 7].isLetterOrDigit())
            if (!hex) return l.substring(0, pos)
            i = pos + 1
        }
    }

    fun cleanLines(text: String) = text.lines().map { stripComment(it).trim() }

    /** Own fixture file (plugin format): "name = …", "1 | dimmer | Dimmer | 255", "  10-255 | strobe 1-25 | Strobe". */
    fun parse(id: String, text: String): FixtureType? {
        var name = id
        val chans = ArrayList<FixtureChannel?>()
        var current = -1
        for (line in cleanLines(text)) {
            if (line.isBlank()) continue
            if (!line.contains('|')) {
                val eq = line.indexOf('=')
                if (eq > 0 && line.substring(0, eq).trim().equals("name", true)) name = line.substring(eq + 1).trim()
                continue
            }
            val parts = line.split('|').map { it.trim() }
            if (parts[0].contains('-')) {
                val r = parseRange(parts[0]) ?: continue
                if (current < 0) continue
                val effStr = parts.getOrElse(1) { "" }
                val label = parts.getOrNull(2)?.takeIf { it.isNotEmpty() } ?: effStr
                val ch = chans[current] ?: continue
                chans[current] = ch.copy(caps = ch.caps + Capability(r.first, r.second, parseEffect(effStr), label))
                continue
            }
            val n = parts[0].toIntOrNull()?.takeIf { it in 1..512 } ?: continue
            val kind = ChanKind.parse(parts.getOrElse(1) { "" }) ?: run { current = -1; null } ?: continue
            val label = parts.getOrNull(2)?.takeIf { it.isNotEmpty() } ?: kind.label()
            val rest = parts.getOrNull(3)?.toIntOrNull()?.coerceIn(0, 255) ?: 0
            while (chans.size < n) chans.add(null)
            chans[n - 1] = FixtureChannel(kind, label, rest, emptyList())
            current = n - 1
        }
        if (chans.isEmpty()) return null
        val channels = chans.mapIndexed { i, c ->
            finalize(c ?: FixtureChannel(ChanKind.OTHER, "${if (Lang.de) "Kanal" else "Channel"} ${i + 1}", 0, emptyList()))
        }
        return FixtureType(id, name, listOf(FixtureMode("Standard", channels)))
    }

    private fun effectText(e: Effect): String = when (e) {
        Effect.Nothing -> "off"
        Effect.Open -> "open"
        Effect.Closed -> "closed"
        is Effect.Strobe -> "${if (e.random) "random" else "strobe"} ${fmt(e.from)}-${fmt(e.to)}"
        is Effect.Color -> "color " + hex(e.c) + (e.c2?.let { " " + hex(it) } ?: "")
        Effect.Text -> ""
    }

    private fun fmt(x: Float) = if (x == Math.round(x).toFloat()) Math.round(x).toString() else String.format(java.util.Locale.ROOT, "%.1f", x)
    private fun hex(c: Int) = String.format("#%06x", c and 0xFFFFFF)

    /** Writes a fixture in the plugin's text format. */
    fun write(name: String, channels: List<FixtureChannel>): String = buildString {
        append("name = ").append(name).append('\n')
        for ((i, c) in channels.withIndex()) {
            append(i + 1).append(" | ").append(c.kind.keyword).append(" | ").append(c.label.replace("|", "/"))
            if (c.rest != 0) append(" | ").append(c.rest)
            append('\n')
            for (cap in c.caps) {
                val et = effectText(cap.effect)
                append("   ").append(cap.min).append('-').append(cap.max).append(" | ").append(et)
                if (cap.label.isNotEmpty() && cap.label != et) append(" | ").append(cap.label.replace("|", "/"))
                append('\n')
            }
        }
    }
}
