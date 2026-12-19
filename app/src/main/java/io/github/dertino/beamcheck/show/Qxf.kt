package io.github.dertino.beamcheck.show

import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory

/**
 * QLC+ fixture definitions (.qxf) – new format (Preset attributes, QLC+ 4.12+) and old one
 * (Group/Colour elements). Port of the plugin's qxf.rs.
 */
object Qxf {

    fun parseXml(text: String): Element {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = false
        f.isValidating = false
        try { f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) } catch (_: Exception) {}
        val doc = f.newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(text.trimStart('\uFEFF'))))
        return doc.documentElement
    }

    fun Element.kids(name: String): List<Element> {
        val out = ArrayList<Element>()
        var n = firstChild
        while (n != null) {
            if (n.nodeType == Node.ELEMENT_NODE && (n as Element).tagName == name) out.add(n)
            n = n.nextSibling
        }
        return out
    }

    fun Element.kid(name: String): Element? = kids(name).firstOrNull()
    fun Element.txt(): String = textContent?.trim() ?: ""
    fun Element.attr(name: String): String? {
        if (hasAttribute(name)) return getAttribute(name)
        val a = attributes
        for (i in 0 until a.length) if (a.item(i).nodeName.equals(name, true)) return a.item(i).nodeValue
        return null
    }

    /** Manufacturer, model, type of a definition (for the library list). */
    fun header(text: String): Triple<String, String, String>? = try {
        val root = parseXml(text)
        Triple(root.kid("Manufacturer")?.txt() ?: "", root.kid("Model")?.txt() ?: "", root.kid("Type")?.txt() ?: "")
    } catch (_: Exception) { null }

    fun modeNames(text: String): List<String> = try {
        parseXml(text).kids("Mode").mapNotNull { it.attr("Name") }
    } catch (_: Exception) { emptyList() }

    fun parse(id: String, text: String): FixtureType {
        val root = parseXml(text)
        if (root.tagName != "FixtureDefinition") throw IllegalArgumentException(
            if (Lang.de) "kein <FixtureDefinition> – ist das eine QLC+-Fixture?" else "no <FixtureDefinition> – is this a QLC+ fixture?")
        val manu = root.kid("Manufacturer")?.txt() ?: ""
        val model = root.kid("Model")?.txt() ?: id
        val name = "$manu $model".trim()

        val chans = LinkedHashMap<String, FixtureChannel>()
        for (ch in root.kids("Channel")) {
            val cname = ch.attr("Name") ?: "?"
            val kind = kindFromChannel(ch)
            val rest = ch.attr("Default")?.trim()?.toIntOrNull()?.coerceIn(0, 255) ?: 0
            val caps = ch.kids("Capability").mapNotNull { capability(it, kind) }
            chans[cname] = FixtureText.finalize(FixtureChannel(kind, cname, rest, caps))
        }
        val modes = ArrayList<FixtureMode>()
        for (m in root.kids("Mode")) {
            val mname = m.attr("Name") ?: "Mode"
            val list = ArrayList<Pair<Int, FixtureChannel>>()
            for (mc in m.kids("Channel")) {
                val num = mc.attr("Number")?.trim()?.toIntOrNull() ?: list.size
                val cn = mc.txt()
                list.add(num to (chans[cn] ?: FixtureChannel(ChanKind.OTHER, cn, 0, emptyList())))
            }
            modes.add(FixtureMode(mname, list.sortedBy { it.first }.map { it.second }))
        }
        if (modes.isEmpty()) throw IllegalArgumentException(if (Lang.de) "keine Modi definiert" else "no modes defined")
        return FixtureType(id, name, modes)
    }

    private fun kindFromChannel(ch: Element): ChanKind {
        ch.attr("Preset")?.let { kindFromPreset(it) }?.let { return it }
        val group = ch.kid("Group")
        val gname = group?.txt() ?: ""
        val fine = group?.attr("Byte")?.trim() == "1"
        val colour = ch.kid("Colour")?.txt()?.lowercase() ?: ""
        return when (gname) {
            "Intensity" -> {
                val k = when (colour) {
                    "red" -> ChanKind.RED; "green" -> ChanKind.GREEN; "blue" -> ChanKind.BLUE
                    "cyan" -> ChanKind.CYAN; "magenta" -> ChanKind.MAGENTA; "yellow" -> ChanKind.YELLOW
                    "white" -> ChanKind.WHITE; "amber" -> ChanKind.AMBER; "uv" -> ChanKind.UV
                    "lime" -> ChanKind.LIME; "indigo" -> ChanKind.INDIGO
                    else -> ChanKind.DIMMER
                }
                when {
                    !fine -> k
                    k == ChanKind.DIMMER -> ChanKind.DIMMER_FINE
                    else -> ChanKind.OTHER
                }
            }
            "Colour" -> ChanKind.COLOR_WHEEL
            "Gobo" -> ChanKind.GOBO
            "Prism" -> ChanKind.PRISM
            "Shutter" -> ChanKind.SHUTTER
            "Speed" -> ChanKind.EFFECT_SPEED
            "Effect" -> ChanKind.EFFECT
            "Pan" -> if (fine) ChanKind.PAN_FINE else ChanKind.PAN
            "Tilt" -> if (fine) ChanKind.TILT_FINE else ChanKind.TILT
            "Maintenance" -> ChanKind.MAINTENANCE
            else -> ChanKind.OTHER
        }
    }

    private fun kindFromPreset(p: String): ChanKind? {
        val fine = p.endsWith("Fine")
        val base = p.removeSuffix("Fine")
        return when {
            (base == "IntensityMasterDimmer" || base == "IntensityDimmer") -> if (fine) ChanKind.DIMMER_FINE else ChanKind.DIMMER
            base == "PositionPan" -> if (fine) ChanKind.PAN_FINE else ChanKind.PAN
            base == "PositionTilt" -> if (fine) ChanKind.TILT_FINE else ChanKind.TILT
            fine -> ChanKind.OTHER
            base == "IntensityRed" -> ChanKind.RED
            base == "IntensityGreen" -> ChanKind.GREEN
            base == "IntensityBlue" -> ChanKind.BLUE
            base == "IntensityCyan" -> ChanKind.CYAN
            base == "IntensityMagenta" -> ChanKind.MAGENTA
            base == "IntensityYellow" -> ChanKind.YELLOW
            base == "IntensityAmber" -> ChanKind.AMBER
            base == "IntensityWhite" -> ChanKind.WHITE
            base == "IntensityUV" -> ChanKind.UV
            base == "IntensityIndigo" -> ChanKind.INDIGO
            base == "IntensityLime" -> ChanKind.LIME
            base == "ColorMacro" -> ChanKind.COLOR_MACRO
            base == "ColorWheel" -> ChanKind.COLOR_WHEEL
            base == "ColorCTOMixer" || base == "ColorCTCMixer" || base == "ColorCTBMixer" -> ChanKind.CTO
            base == "GoboWheel" || base == "GoboIndex" -> ChanKind.GOBO
            base == "ShutterStrobeSlowFast" || base == "ShutterStrobeFastSlow" -> ChanKind.SHUTTER
            base == "ShutterIrisMinToMax" || base == "ShutterIrisMaxToMin" -> ChanKind.IRIS
            base == "BeamFocusNearFar" || base == "BeamFocusFarNear" -> ChanKind.FOCUS
            base == "BeamZoomSmallBig" || base == "BeamZoomBigSmall" -> ChanKind.ZOOM
            base == "PrismRotationSlowFast" || base == "PrismRotationFastSlow" -> ChanKind.PRISM_ROTATION
            base.startsWith("Speed") -> ChanKind.PT_SPEED
            base == "NoFunction" -> ChanKind.OTHER
            else -> null
        }
    }

    private fun isStrobePreset(p: String) = listOf("Strobe", "Pulse", "Ramp", "Flicker", "Lightning").any { p.contains(it) }

    private fun defaultStrobe(p: String): Pair<Float, Float> =
        if (p.contains("FastToSlow") || p.contains("FastSlow")) FixtureText.STROBE_TO to FixtureText.STROBE_FROM
        else FixtureText.STROBE_FROM to FixtureText.STROBE_TO

    private fun capability(c: Element, kind: ChanKind): Capability? {
        var min = c.attr("Min")?.trim()?.toIntOrNull() ?: return null
        var max = c.attr("Max")?.trim()?.toIntOrNull() ?: return null
        if (min > max) { val t = min; min = max; max = t }
        min = min.coerceIn(0, 255); max = max.coerceIn(0, 255)
        val labelRaw = c.txt()
        val preset = c.attr("Preset") ?: ""
        val res1 = c.attr("Res1") ?: c.attr("Res")
        val res2 = c.attr("Res2")
        fun num(s: String?) = s?.trim()?.toFloatOrNull()

        val effect: Effect = when {
            preset == "ShutterOpen" -> Effect.Open
            preset == "ShutterClose" -> Effect.Closed
            isStrobePreset(preset) -> {
                val a = num(res1); val b = num(res2)
                val (from, to) = when {
                    a != null && b != null -> a to b
                    a != null -> a to a
                    else -> defaultStrobe(preset)
                }
                Effect.Strobe(from, to, preset.contains("Random"))
            }
            else -> {
                val col = res1?.let { FixtureText.parseColor(it) } ?: c.attr("Color")?.let { FixtureText.parseColor(it) }
                if (col != null) {
                    val col2 = res2?.let { FixtureText.parseColor(it) } ?: c.attr("Color2")?.let { FixtureText.parseColor(it) }
                    Effect.Color(col, col2)
                } else if (kind == ChanKind.SHUTTER) {
                    val l = labelRaw.lowercase()
                    when {
                        listOf("strobe", "flash", "blitz", "puls").any { l.contains(it) } -> {
                            val (from, to) = defaultStrobe(labelRaw.replace(" ", ""))
                            Effect.Strobe(from, to, l.contains("random") || l.contains("zufall"))
                        }
                        l.contains("close") || l.contains("blackout") || l.contains("zu") -> Effect.Closed
                        l.contains("open") || l.contains("offen") || l.contains("on") -> Effect.Open
                        else -> Effect.Nothing
                    }
                } else if (labelRaw.isEmpty()) Effect.Nothing else Effect.Text
            }
        }
        return Capability(min, max, effect, labelRaw.ifEmpty { preset })
    }
}
