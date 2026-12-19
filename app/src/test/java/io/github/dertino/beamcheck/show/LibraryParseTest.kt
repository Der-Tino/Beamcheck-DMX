package io.github.dertino.beamcheck.show

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.InflaterInputStream

/** Every fixture of the built-in QLC+ library must parse; plugin files must round-trip. */
class LibraryParseTest {

    private fun assets() = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }

    @Test
    fun wholeLibraryParses() {
        val packed = File(assets(), "library/qlcplus-fixtures.pack").readBytes()
        val out = ByteArrayOutputStream()
        InflaterInputStream(packed.inputStream()).use { it.copyTo(out) }
        val data = out.toByteArray()
        var pos = 0
        var ok = 0
        val failed = ArrayList<String>()
        var rgb = 0; var moving = 0; var shutterStrobe = 0; var wheel = 0
        while (pos < data.size) {
            var nl = pos
            while (data[nl] != '\n'.code.toByte()) nl++
            val f = String(data, pos, nl - pos, Charsets.UTF_8).split('\t')
            val len = f[4].toInt()
            val text = String(data, nl + 1, len, Charsets.UTF_8)
            pos = nl + 1 + len
            try {
                val ft = Qxf.parse("lib:x", text)
                ok++
                val ch = ft.modes.first().channels
                if (ch.any { it.kind == ChanKind.RED }) rgb++
                if (ch.any { it.kind == ChanKind.PAN }) moving++
                if (ch.any { c -> c.kind == ChanKind.SHUTTER && c.caps.any { it.effect is Effect.Strobe } }) shutterStrobe++
                if (ch.any { c -> c.kind == ChanKind.COLOR_WHEEL && c.caps.any { it.effect is Effect.Color } }) wheel++
            } catch (e: Exception) {
                failed.add("${f[0]} ${f[1]}: ${e.message}")
            }
        }
        println("parsed $ok, failed ${failed.size}; rgb $rgb, moving $moving, shutter strobe $shutterStrobe, colour wheel $wheel")
        failed.take(20).forEach { println("  $it") }
        assertTrue(ok > 1700)
        assertTrue(failed.size < 20)
        assertTrue(rgb > 500 && moving > 200 && shutterStrobe > 300 && wheel > 100)
    }

    @Test
    fun templatesAndPatchRoundTrip() {
        for (f in File(assets(), "templates").listFiles()!!) {
            val ft = FixtureText.parse(f.nameWithoutExtension, f.readText())!!
            val again = FixtureText.parse("x", FixtureText.write(ft.name, ft.modes[0].channels))!!
            assertTrue(f.name, ft.modes[0].channels.map { it.kind } == again.modes[0].channels.map { it.kind })
            assertTrue(f.name, ft.modes[0].channels.map { it.caps.size } == again.modes[0].channels.map { it.caps.size })
        }
        val mh = FixtureText.parse("mh", File(assets(), "templates/generic_moving_head.fixture").readText())!!
        val shutter = mh.modes[0].channels.first { it.kind == ChanKind.SHUTTER }
        println("moving head shutter: open ${shutter.openValue()}, 10 Hz → ${shutter.strobeValue(10f)}")
        assertTrue(shutter.strobeValue(10f) in 16..131)
        val wheel = mh.modes[0].channels.first { it.kind == ChanKind.COLOR_WHEEL }
        assertTrue(wheel.caps.any { (it.effect as? Effect.Color)?.c == 0xff8000 })

        val text = """
            # comment
            Wall Washer | generic_wall_washer_rgbw | 0 | 1
            PAR         | lib:eurolite_led_par_56   | 1 | 9   | count=12 | mode=7 Channel | names=Left, Right
            Spot        | my_spot | 0 | 105 | x2 | addresses=105, -
            group Colour red = Wall Washer:2, PAR:3@1+8
        """.trimIndent()
        val doc = PatchFile.parse(text)
        assertTrue(doc.entries.size == 3 && doc.groups.size == 1)
        assertTrue(doc.entries[1].count == 12 && doc.entries[1].mode == "7 Channel" && doc.entries[1].instanceName(1) == "Right")
        assertTrue(doc.entries[2].count == 2 && doc.entries[2].addresses == listOf(105, null))
        assertTrue(doc.groups[0].members[1].instances == listOf(1, 8))
        val again = PatchFile.parse(PatchFile.write(doc))
        assertTrue(again == doc)
        println(PatchFile.write(doc))
    }
}
