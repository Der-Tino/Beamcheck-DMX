package io.github.dertino.beamcheck.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Renders a small patch and checks the DMX values the engine writes. */
class EngineTest {
    private fun assets() = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
    private fun tpl(id: String) = FixtureText.parse(id, File(assets(), "templates/$id.fixture").readText())!!

    private fun show(): LoadedShow {
        val par = tpl("generic_par_rgbw").modes[0]
        val mh = tpl("generic_moving_head").modes[0]
        val doc = PatchDoc(mutableListOf(PatchEntry("PAR", "generic_par_rgbw", 0, 1, count = 2), PatchEntry("MH", "generic_moving_head", 1, 1)))
        val fx = listOf(
            PatchedFixture(0, "PAR 1", 0, 0, "p", "PAR", "Standard", 0, 1, par.channels),
            PatchedFixture(1, "PAR 2", 0, 1, "p", "PAR", "Standard", 0, 1 + par.channels.size, par.channels),
            PatchedFixture(2, "MH", 1, 0, "m", "MH", "Standard", 1, 1, mh.channels),
        )
        return LoadedShow("t", doc, fx, emptyList())
    }

    private fun u(b: Byte) = b.toInt() and 0xFF

    @Test
    fun staticLookBlinderStrobeBlackout() {
        val s = show()
        val e = ShowEngine()
        e.show = s
        val par = s.fixtures[0].channels.map { it.kind }
        println("PAR channels: $par")
        e.edit { l -> l.color["PAR 1"] = 0xFF0000; l.color["PAR 2"] = 0xFFFFFF; l.dimmer["PAR 2"] = 0.5f; l.color["MH"] = 0xFF8000; l.pan["MH"] = 0.25f }
        var f = e.render()
        val u0 = f[0]!!; val u1 = f[1]!!
        fun at(fix: Int, k: ChanKind, frame: ByteArray): Int {
            val pf = s.fixtures[fix]
            return u(frame[pf.address - 1 + pf.channels.indexOfFirst { it.kind == k }])
        }
        println("PAR1 R G B W D = ${at(0, ChanKind.RED, u0)} ${at(0, ChanKind.GREEN, u0)} ${at(0, ChanKind.BLUE, u0)} ${at(0, ChanKind.WHITE, u0)} ${if (s.fixtures[0].hasDimmer) at(0, ChanKind.DIMMER, u0) else -1}")
        assertEquals(255, at(0, ChanKind.RED, u0)); assertEquals(0, at(0, ChanKind.GREEN, u0))
        // white on an RGBW fixture = the white LED only
        assertEquals(0, at(1, ChanKind.RED, u0))
        assertTrue(at(1, ChanKind.WHITE, u0) in 120..255)
        // moving head: colour wheel orange, pan 25 %, shutter open, dimmer full
        val wheel = s.fixtures[2].channels.first { it.kind == ChanKind.COLOR_WHEEL }
        assertEquals("Orange", wheel.capAt(at(2, ChanKind.COLOR_WHEEL, u1))?.label)
        assertEquals(64, at(2, ChanKind.PAN, u1))
        assertEquals(255, at(2, ChanKind.DIMMER, u1))
        assertTrue(s.fixtures[2].channels.first { it.kind == ChanKind.SHUTTER }.capAt(at(2, ChanKind.SHUTTER, u1))?.effect == Effect.Open)

        e.blinder = true
        f = e.render()
        assertEquals(255, at(0, ChanKind.WHITE, f[0]!!))
        e.blinder = false
        e.strobe = true; e.strobeHz = 10f
        f = e.render()
        val sh = s.fixtures[2].channels.first { it.kind == ChanKind.SHUTTER }
        assertTrue(sh.capAt(at(2, ChanKind.SHUTTER, f[1]!!))?.effect is Effect.Strobe)
        e.strobe = false
        e.blackout = true
        f = e.render()
        assertEquals(0, at(0, ChanKind.RED, f[0]!!)); assertEquals(0, at(2, ChanKind.DIMMER, f[1]!!))
        e.blackout = false; e.master = 0.5f
        f = e.render()
        assertTrue(at(2, ChanKind.DIMMER, f[1]!!) in 126..129)
    }

    @Test
    fun effectsStayInRange() {
        val s = show()
        val e = ShowEngine()
        e.show = s
        val names = s.fixtures.map { it.name }
        for (t in 0 until 8) {
            val slot = FxSlot(t, names, 2, 1f, 0.5f, 0xFF0000, 0x0000FF)
            for (step in 0 until 64) {
                val b = step / 8f
                for (i in names.indices) {
                    val c = e.colorFx(slot, i, names.size, b); assertTrue(c in 0..0xFFFFFF)
                    val d = e.beamFx(slot, i, names.size, b); assertTrue("beam $t $d", d in 0f..1f)
                    val m = e.moveFx(slot, i, names.size, b); assertTrue(m.first in -0.5f..0.5f && m.second in -0.5f..0.5f)
                }
            }
        }
        // a chase lights exactly one of three per step
        val chase = FxSlot(0, names, 2, 1f, 0f)
        for (step in 0 until 12) {
            val b = step / 3f + 0.01f
            assertEquals(1, names.indices.count { e.beamFx(chase, it, 3, b) > 0.5f })
        }
        // scenes survive JSON
        e.edit { l -> l.color["PAR 1"] = 0x00FF00; l.beamFx["PAR 1"] = FxSlot(1, listOf("PAR 1", "PAR 2")); l.beamFx["PAR 2"] = l.beamFx["PAR 1"]!! }
        val back = Look.fromJson(e.look.toJson())
        assertEquals(0x00FF00, back.color["PAR 1"]); assertTrue(back.beamFx["PAR 1"] === back.beamFx["PAR 2"])
    }

    @Test
    fun goboFromRawAndOutputs() {
        val s = show()
        val e = ShowEngine()
        e.show = s
        val mh = s.fixtures[2]
        val gobo = mh.channels.first { it.kind == ChanKind.GOBO }
        val cap = gobo.caps.last()
        e.edit { l -> l.raw.getOrPut("MH") { HashMap() }[ChanKind.GOBO.keyword] = (cap.min + cap.max) / 2 }
        val f = e.render()[1]!!
        assertEquals((cap.min + cap.max) / 2, u(f[mh.address - 1 + mh.channels.indexOf(gobo)]))
        assertTrue(Look.fromJson(e.look.toJson()).raw["MH"]?.get("gobo") == (cap.min + cap.max) / 2)

        val outs = ConfigStore.parseOutputs("artnet_ip = 2.255.255.255\nausgang 0 = artnet 192.168.1.50\noutput 1 = aus\nausgang 2 = enttec-pro COM3 # usb\n")
        assertEquals(mapOf(0 to "artnet 192.168.1.50", 1 to "off", 2 to "enttec-pro COM3"), outs)
    }
}
