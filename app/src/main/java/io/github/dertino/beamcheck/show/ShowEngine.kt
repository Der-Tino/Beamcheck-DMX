package io.github.dertino.beamcheck.show

import android.graphics.Color
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** One running effect, shared by the fixtures it was started on (their order = fan order). */
class FxSlot(
    val type: Int,
    val members: List<String>,
    var speed: Int = 4,          // index into ShowEngine.DIVISIONS
    var size: Float = 1f,
    var fan: Float = 0.5f,
    var colorA: Int = 0xFF0000,
    var colorB: Int = 0x0000FF,
) {
    fun toJson() = JSONObject().apply {
        put("type", type); put("speed", speed); put("size", size.toDouble()); put("fan", fan.toDouble())
        put("a", colorA); put("b", colorB); put("members", JSONArray(members))
    }

    companion object {
        fun fromJson(o: JSONObject) = FxSlot(
            o.optInt("type"), o.optJSONArray("members")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
            o.optInt("speed", 4), o.optDouble("size", 1.0).toFloat(), o.optDouble("fan", 0.5).toFloat(),
            o.optInt("a", 0xFF0000), o.optInt("b", 0x0000FF),
        )
    }
}

/** Everything a scene stores: static looks per fixture plus the running effects. */
class Look {
    val color = HashMap<String, Int>()          // 0xRRGGBB, UV_COLOR = UV
    val dimmer = HashMap<String, Float>()        // 0..1
    val pan = HashMap<String, Float>()           // 0..1
    val tilt = HashMap<String, Float>()
    val colorFx = HashMap<String, FxSlot>()
    val beamFx = HashMap<String, FxSlot>()
    val moveFx = HashMap<String, FxSlot>()
    /** Beam/optics channels set by hand (gobo, prism, zoom …): fixture → channel keyword → value. */
    val raw = HashMap<String, HashMap<String, Int>>()

    fun copy(): Look = fromJson(toJson())

    fun toJson(): JSONObject {
        fun fx(m: Map<String, FxSlot>): JSONArray {
            val a = JSONArray()
            for (s in m.values.distinct()) a.put(s.toJson())
            return a
        }
        fun num(m: Map<String, Float>) = JSONObject().apply { m.forEach { (k, v) -> put(k, v.toDouble()) } }
        return JSONObject().apply {
            put("color", JSONObject().apply { color.forEach { (k, v) -> put(k, v) } })
            put("dimmer", num(dimmer)); put("pan", num(pan)); put("tilt", num(tilt))
            put("colorFx", fx(colorFx)); put("beamFx", fx(beamFx)); put("moveFx", fx(moveFx))
            put("raw", JSONObject().apply { raw.forEach { (f, m) -> put(f, JSONObject().apply { m.forEach { (k, v) -> put(k, v) } }) } })
        }
    }

    companion object {
        fun fromJson(o: JSONObject): Look {
            val l = Look()
            o.optJSONObject("color")?.let { c -> c.keys().forEach { l.color[it] = c.optInt(it) } }
            fun num(name: String, m: HashMap<String, Float>) = o.optJSONObject(name)?.let { c -> c.keys().forEach { m[it] = c.optDouble(it).toFloat() } }
            num("dimmer", l.dimmer); num("pan", l.pan); num("tilt", l.tilt)
            fun fx(name: String, m: HashMap<String, FxSlot>) = o.optJSONArray(name)?.let { a ->
                for (i in 0 until a.length()) { val s = FxSlot.fromJson(a.getJSONObject(i)); s.members.forEach { m[it] = s } }
            }
            fx("colorFx", l.colorFx); fx("beamFx", l.beamFx); fx("moveFx", l.moveFx)
            o.optJSONObject("raw")?.let { r ->
                r.keys().forEach { f -> r.optJSONObject(f)?.let { m -> l.raw[f] = HashMap<String, Int>().apply { m.keys().forEach { k -> put(k, m.optInt(k)) } } } }
            }
            return l
        }
    }
}

class Scene(var name: String, var look: Look) {
    /** Pad colour: the most common static colour of the scene. */
    fun padColor(): Int = look.color.values.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 0x888888
    fun toJson() = JSONObject().apply { put("name", name); put("look", look.toJson()) }
    companion object { fun fromJson(o: JSONObject) = Scene(o.optString("name"), Look.fromJson(o.optJSONObject("look") ?: JSONObject())) }
}

/**
 * Live show engine: renders all patched fixtures to DMX frames (one per universe) from the
 * programmer look, the running effects and the show keys. Rendering runs on the sender thread,
 * edits on the UI thread – both under [lock].
 */
class ShowEngine {
    val lock = Any()

    var show: LoadedShow? = null
        set(v) { synchronized(lock) { field = v } }

    var look = Look()
    private var fadeFrom: Look? = null
    private var fadeStart = 0L
    var fadeMs = 0L

    /** The frames of the last render (stage view). */
    @Volatile var lastFrames: Map<Int, ByteArray> = emptyMap()
        private set

    // show keys
    @Volatile var master = 1f
    @Volatile var blackout = false
    @Volatile var smoke = false
    @Volatile var strobe = false
    @Volatile var strobeHz = 10f
    @Volatile var blinder = false
    val noBlinder = HashSet<String>()
    val noStrobe = HashSet<String>()

    // tempo
    @Volatile var bpm = 120f
        private set
    private var beatT0 = SystemClock.elapsedRealtime()
    private val taps = ArrayList<Long>()

    fun setBpm(v: Float) {
        val now = SystemClock.elapsedRealtime()
        val b = beats(now)
        bpm = v.coerceIn(30f, 300f)
        beatT0 = now - (b * 60000f / bpm).toLong()
    }

    /** Tap tempo: average of the last taps; every tap also puts the beat on it. */
    fun tap() {
        val now = SystemClock.elapsedRealtime()
        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
        taps.add(now)
        while (taps.size > 6) taps.removeAt(0)
        if (taps.size >= 2) {
            val avg = (taps.last() - taps.first()).toFloat() / (taps.size - 1)
            bpm = (60000f / avg).coerceIn(30f, 300f)
        }
        beatT0 = now
    }

    fun beats(now: Long = SystemClock.elapsedRealtime()) = (now - beatT0) * bpm / 60000f

    /**
     * Edit mode: the output keeps running what was live ([liveLook]); recalls and changes only go
     * to the editor look, which the stage shows as a preview. Leaving edit mode returns to live.
     */
    @Volatile var blind = false
        private set
    private var liveLook: Look? = null
    /** Frames of the editor look while in edit mode (the stage preview); else the output frames. */
    @Volatile var previewFrames: Map<Int, ByteArray> = emptyMap()

    fun setBlind(on: Boolean) = synchronized(lock) {
        if (on == blind) return@synchronized
        if (on) { liveLook = look.copy(); fadeFrom = null; blind = true }
        else { look = liveLook ?: look; liveLook = null; fadeFrom = null; blind = false }
    }

    /** Edit mode: put the editor look on the output (and keep editing). */
    fun goLive() = synchronized(lock) { if (blind) liveLook = look.copy() }

    fun recall(scene: Scene) {
        synchronized(lock) {
            fadeFrom = if (fadeMs > 0 && !blind) look else null
            fadeStart = SystemClock.elapsedRealtime()
            look = scene.look.copy()
        }
    }

    /** Called after every change made with [edit] (edit mode stores it into the scene being edited). */
    var onEdited: (() -> Unit)? = null

    fun edit(block: (Look) -> Unit) {
        synchronized(lock) { fadeFrom = null; block(look) }
        onEdited?.invoke()
    }

    /** Still DMX values of [l] (effects at their start), per universe – for exporting scenes. */
    fun snapshot(l: Look): Map<Int, ByteArray> = synchronized(lock) {
        val s = show ?: return emptyMap()
        val ed = look
        look = l
        try {
            val frames = HashMap<Int, ByteArray>()
            for (f in s.fixtures) renderFixture(f, frames.getOrPut(f.universe) { ByteArray(512) }, 0f, 1f, null, false)
            frames
        } finally { look = ed }
    }

    // ------------------------------------------------------------------ render

    fun render(): Map<Int, ByteArray> {
        synchronized(lock) {
            val s = show ?: return emptyMap()
            val now = SystemClock.elapsedRealtime()
            val b = beats(now)
            if (blind) {
                // preview of the editor look first, then the output from the live look
                val pf = HashMap<Int, ByteArray>()
                for (f in s.fixtures) renderFixture(f, pf.getOrPut(f.universe) { ByteArray(512) }, b, 1f, null, false)
                previewFrames = pf
                val ed = look
                look = liveLook ?: ed
                try {
                    val frames = HashMap<Int, ByteArray>()
                    val strobeOnB = strobe && ((now % (1000f / strobeHz).toLong().coerceAtLeast(20)) < (500f / strobeHz))
                    for (f in s.fixtures) renderFixture(f, frames.getOrPut(f.universe) { ByteArray(512) }, b, 1f, null, strobeOnB)
                    lastFrames = frames
                    return frames
                } finally { look = ed }
            }
            val from = fadeFrom
            val k = if (from == null || fadeMs <= 0) 1f else ((now - fadeStart).toFloat() / fadeMs).coerceIn(0f, 1f)
            if (k >= 1f) fadeFrom = null
            val strobeOn = strobe && ((now % (1000f / strobeHz).toLong().coerceAtLeast(20)) < (500f / strobeHz))
            val frames = HashMap<Int, ByteArray>()
            for (f in s.fixtures) {
                val frame = frames.getOrPut(f.universe) { ByteArray(512) }
                renderFixture(f, frame, b, k, from, strobeOn)
            }
            lastFrames = frames
            previewFrames = frames
            return frames
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun lerpColor(a: Int, b: Int, t: Float) = rgb(
        lerp(r(a).toFloat(), r(b).toFloat(), t), lerp(g(a).toFloat(), g(b).toFloat(), t), lerp(bl(a).toFloat(), bl(b).toFloat(), t))

    private fun baseColor(l: Look, f: PatchedFixture, b: Float) =
        l.colorFx[f.name]?.let { colorFx(it, it.members.indexOf(f.name), it.members.size, b) } ?: l.color[f.name] ?: 0xFFFFFF
    private fun baseDim(l: Look, f: PatchedFixture, b: Float): Float {
        val d = l.dimmer[f.name] ?: 1f
        val fx = l.beamFx[f.name] ?: return d
        return d * beamFx(fx, fx.members.indexOf(f.name), fx.members.size, b)
    }
    private fun basePos(l: Look, f: PatchedFixture, b: Float): Pair<Float, Float> {
        val p = l.pan[f.name] ?: 0.5f; val t = l.tilt[f.name] ?: 0.5f
        val fx = l.moveFx[f.name] ?: return p to t
        val o = moveFx(fx, fx.members.indexOf(f.name), fx.members.size, b)
        return (p + o.first).coerceIn(0f, 1f) to (t + o.second).coerceIn(0f, 1f)
    }

    private fun renderFixture(f: PatchedFixture, frame: ByteArray, b: Float, k: Float, from: Look?, strobeOn: Boolean) {
        var color = baseColor(look, f, b)
        var dim = baseDim(look, f, b)
        var (pan, tilt) = basePos(look, f, b)
        if (from != null && k < 1f) {
            color = lerpColor(baseColor(from, f, b), color, k)
            dim = lerp(baseDim(from, f, b), dim, k)
            val p0 = basePos(from, f, b)
            pan = lerp(p0.first, pan, k); tilt = lerp(p0.second, tilt, k)
        }
        dim *= master
        if (blackout) dim = 0f
        val blind = blinder && f.name !in noBlinder && f.lightOutput
        if (blind) { color = 0xFFFFFF; dim = 1f }
        val strobing = strobe && f.name !in noStrobe && f.lightOutput
        val shutterStrobe = strobing && f.channels.any { c -> c.kind == ChanKind.SHUTTER && c.caps.any { it.effect is Effect.Strobe } }
        if (strobing && !shutterStrobe && !strobeOn) dim = 0f

        val uv = color == UV_COLOR
        var r = r(color); var g = g(color); var bb = bl(color)
        if (uv) { r = 40; g = 0; bb = 90 }
        val hasW = f.has(ChanKind.WHITE)
        var w = 0
        if (hasW && !uv) { w = minOf(r, g, bb); r -= w; g -= w; bb -= w }
        val scaleColors = !f.hasDimmer
        fun col(v: Int) = if (scaleColors) (v * dim).roundToInt() else v

        val pan16 = (pan * 65535f).roundToInt().coerceIn(0, 65535)
        val tilt16 = (tilt * 65535f).roundToInt().coerceIn(0, 65535)
        val dim16 = (dim.coerceIn(0f, 1f) * 65535f).roundToInt()
        val raw = look.raw[f.name]
        for ((i, c) in f.channels.withIndex()) {
            val slot = f.address - 1 + i
            if (slot !in 0 until 512) continue
            val v = when (c.kind) {
                ChanKind.DIMMER -> dim16 shr 8
                ChanKind.DIMMER_FINE -> dim16 and 0xFF
                ChanKind.RED -> col(r)
                ChanKind.GREEN -> col(g)
                ChanKind.BLUE -> col(bb)
                ChanKind.WHITE -> col(w)
                ChanKind.UV -> if (uv) col(255) else 0
                ChanKind.AMBER, ChanKind.LIME, ChanKind.INDIGO -> 0
                ChanKind.CYAN -> col(255 - r(color))
                ChanKind.MAGENTA -> col(255 - g(color))
                ChanKind.YELLOW -> col(255 - bl(color))
                ChanKind.COLOR_WHEEL, ChanKind.COLOR_MACRO -> wheelValue(c, color) ?: c.rest
                ChanKind.SHUTTER -> when {
                    shutterStrobe -> c.strobeValue(strobeHz) ?: c.rest
                    else -> c.openValue() ?: c.rest
                }
                ChanKind.PAN -> pan16 shr 8
                ChanKind.PAN_FINE -> pan16 and 0xFF
                ChanKind.TILT -> tilt16 shr 8
                ChanKind.TILT_FINE -> tilt16 and 0xFF
                ChanKind.FOG -> if (smoke) 255 else c.rest
                else -> raw?.get(c.kind.keyword) ?: c.rest
            }.coerceIn(0, 255)
            // highest takes precedence where devices overlap
            if (v > (frame[slot].toInt() and 0xFF)) frame[slot] = v.toByte()
        }
    }

    /** Colour wheel / macro: the slot whose colour is closest. */
    private fun wheelValue(c: FixtureChannel, color: Int): Int? {
        var best: Capability? = null
        var bestD = Int.MAX_VALUE
        for (cap in c.caps) {
            val e = cap.effect as? Effect.Color ?: continue
            if (e.c2 != null) continue
            val d = sq(r(e.c) - r(color)) + sq(g(e.c) - g(color)) + sq(bl(e.c) - bl(color))
            if (d < bestD) { bestD = d; best = cap }
        }
        return best?.let { (it.min + it.max) / 2 }
    }

    private fun sq(x: Int) = x * x

    // ------------------------------------------------------------------ effects

    private fun cycle(fx: FxSlot) = DIVISIONS[fx.speed.coerceIn(0, DIVISIONS.size - 1)]
    private fun frac(x: Float) = x - floor(x)
    /** Phase of member [i] of [n]: the fan spreads the members over one cycle. */
    private fun phase(fx: FxSlot, i: Int, n: Int, b: Float) = frac(b / cycle(fx) - (if (n > 0) i.toFloat() / n else 0f) * fx.fan)
    private fun step(fx: FxSlot, b: Float, steps: Int) = floor(b / cycle(fx) * steps).toInt()
    private fun hash(a: Int, b: Int): Float {
        var h = a * 374761393 + b * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    fun colorFx(fx: FxSlot, i0: Int, n0: Int, b: Float): Int {
        val i = i0.coerceAtLeast(0); val n = n0.coerceAtLeast(1)
        val p = phase(fx, i, n, b)
        return when (fx.type) {
            0 -> hsv(p * 360f, fx.size.coerceIn(0.2f, 1f))                                               // rainbow
            1 -> if (step(fx, b, n) % n == i) fx.colorA else fx.colorB                                    // chase
            2 -> if ((step(fx, b, 2) + i) % 2 == 0) fx.colorA else fx.colorB                               // alternate
            3 -> lerpColor(fx.colorA, fx.colorB, 0.5f - 0.5f * cos(2f * PI.toFloat() * p))                // fade A↔B
            4 -> RANDOM[(hash(step(fx, b, 4), i) * RANDOM.size).toInt().coerceIn(0, RANDOM.size - 1)]  // random
            5 -> if (p < fx.size.coerceIn(0.1f, 0.9f)) fx.colorA else fx.colorB                            // wave
            6 -> if ((i < n / 2) xor (step(fx, b, 1) % 2 == 1)) fx.colorA else fx.colorB                  // split
            7 -> lerpColor(fx.colorA, fx.colorB, (1f - frac(b / cycle(fx) * 4f)).pow(3) * fx.size)          // flash on beat
            else -> fx.colorA
        }
    }

    /** Intensity factor 0..1; size = depth. */
    fun beamFx(fx: FxSlot, i0: Int, n0: Int, b: Float): Float {
        val i = i0.coerceAtLeast(0); val n = n0.coerceAtLeast(1)
        val p = phase(fx, i, n, b)
        val raw = when (fx.type) {
            0 -> if (step(fx, b, n) % n == i) 1f else 0f                                                 // chase
            1 -> 0.5f + 0.5f * cos(2f * PI.toFloat() * p)                                                  // wave
            2 -> (1f - frac(b / cycle(fx) * 4f)).pow(3)                                                    // pulse on the beat
            3 -> if (hash(step(fx, b, 8), i) < 0.4f) 1f else 0f                                            // random sparkle
            4 -> { val m = (2 * n - 2).coerceAtLeast(1); val s = step(fx, b, m) % m; if ((if (s < n) s else m - s) == i) 1f else 0f } // bounce
            5 -> if ((step(fx, b, 2) + i) % 2 == 0) 1f else 0f                                             // odd / even
            6 -> p                                                                                         // ramp
            7 -> if (frac(b / cycle(fx) * 4f) < 0.12f) 1f else 0f                                          // strobe on the beat
            else -> 1f
        }
        return 1f - fx.size.coerceIn(0f, 1f) * (1f - raw)
    }

    /** Pan/tilt offsets (−0.5..0.5 scaled by size). */
    fun moveFx(fx: FxSlot, i0: Int, n0: Int, b: Float): Pair<Float, Float> {
        val i = i0.coerceAtLeast(0); val n = n0.coerceAtLeast(1)
        val a = 2f * PI.toFloat() * phase(fx, i, n, b)
        val s = fx.size.coerceIn(0f, 1f) * 0.35f
        return when (fx.type) {
            0 -> s * cos(a) to s * sin(a)                                                     // circle
            1 -> s * sin(a) to s * 0.6f * sin(2f * a)                                         // figure 8
            2 -> s * sin(a) to 0f                                                             // pan sweep
            3 -> 0f to s * sin(a)                                                             // tilt nod
            4 -> { val q = frac(a / (2f * PI.toFloat())) * 4f; val e = frac(q) * 2f - 1f        // square
                when (q.toInt()) { 0 -> s * e to -s; 1 -> s to s * e; 2 -> -s * e to s; else -> -s to -s * e } }
            5 -> s * sin(a) to s * 0.5f * cos(a)                                              // ellipse (ballyhoo-ish)
            6 -> { val st = step(fx, b, 2); s * (hash(st, i) * 2f - 1f) to s * (hash(st, i + 99) * 2f - 1f) } // random
            7 -> s * (if (n > 1) i.toFloat() / (n - 1) * 2f - 1f else 0f) * (0.5f + 0.5f * sin(a)) to 0f // fan in/out
            else -> 0f to 0f
        }
    }

    companion object {
        /** Beats per effect cycle. */
        val DIVISIONS = floatArrayOf(0.25f, 0.5f, 1f, 2f, 4f, 8f, 16f, 32f)
        val DIVISION_LABELS = arrayOf("¼", "½", "1", "2", "4", "8", "16", "32")
        const val UV_COLOR = 0x6A00FF
        /** 16 keys: colours, warm white, white, UV and black (= off). */
        val PALETTE = intArrayOf(
            0xFF0000, 0xFF6000, 0xFFB000, 0xFFFF00, 0x00FF00, 0x00FF90, 0x00FFFF, 0x0080FF,
            0x0000FF, 0x7000FF, 0xFF00FF, 0xFF0080, 0xFFD8A8, 0xFFFFFF, UV_COLOR, BLACK,
        )
        const val BLACK = 0x000000
        /** What Random picks from: the real colours, no white, UV or black. */
        val RANDOM = intArrayOf(0xFF0000, 0xFF6000, 0xFFB000, 0xFFFF00, 0x00FF00, 0x00FF90, 0x00FFFF, 0x0080FF,
            0x0000FF, 0x7000FF, 0xFF00FF, 0xFF0080)
        val COLOR_FX_DE = arrayOf("Regenbogen", "Lauflicht", "Wechsel", "Überblenden", "Zufall", "Welle", "Hälften", "Flash")
        val COLOR_FX_EN = arrayOf("Rainbow", "Chase", "Alternate", "Fade", "Random", "Wave", "Split", "Flash")
        val BEAM_FX_DE = arrayOf("Lauflicht", "Welle", "Puls", "Funkeln", "Ping-Pong", "Gerade/Ungerade", "Rampe", "Beat-Strobe")
        val BEAM_FX_EN = arrayOf("Chase", "Wave", "Pulse", "Sparkle", "Bounce", "Odd/Even", "Ramp", "Beat strobe")
        val MOVE_FX_DE = arrayOf("Kreis", "Acht", "Schwenk", "Nicken", "Quadrat", "Ellipse", "Zufall", "Fächer")
        val MOVE_FX_EN = arrayOf("Circle", "Figure 8", "Pan sweep", "Tilt nod", "Square", "Ellipse", "Random", "Fan")

        fun r(c: Int) = (c shr 16) and 0xFF
        fun g(c: Int) = (c shr 8) and 0xFF
        fun bl(c: Int) = c and 0xFF
        fun rgb(r: Float, g: Float, b: Float) =
            (r.roundToInt().coerceIn(0, 255) shl 16) or (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
        fun hsv(h: Float, s: Float): Int = Color.HSVToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s, 1f)) and 0xFFFFFF
        fun display(c: Int) = if (c == UV_COLOR) 0xFF7A30FF.toInt() else (0xFF000000.toInt() or c)
    }
}
