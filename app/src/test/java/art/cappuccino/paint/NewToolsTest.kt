package art.cappuccino.paint

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NewToolsTest {
    @Test
    fun holdsRepeatFramesAndPingPongComesBack() {
        assertEquals(listOf(0, 1, 1, 2), playOrder(listOf(1, 2, 1), PlayMode.LOOP))
        assertEquals(listOf(0, 1, 2, 3, 2, 1), playOrder(listOf(1, 1, 1, 1), PlayMode.PING_PONG))
        assertEquals(listOf(0, 1, 0, 1), animationTimeline(listOf(1, 1), PlayMode.LOOP, 2))
        assertEquals(listOf(0, 1), animationTimeline(listOf(1, 1), PlayMode.ONCE, 3))
    }

    @Test
    fun deeperOnionSkinFadesWithDistance() {
        val shares = frameShares(5, 2, onion = true, depth = 2, share = 0.4f)
        assertArrayEquals(floatArrayOf(0.2f, 0.4f, 1f, 0.4f, 0.2f), shares, 1e-6f)
    }

    @Test
    fun speedLightensPressureAndTheCurveShapesIt() {
        assertEquals(0.5f, feltPressure(0.5f, null, 0f, 1f), 1e-6f)
        assertEquals(0.5f * (1f - SPEED_MOST), feltPressure(0.5f, null, 1f, 1f), 1e-6f)
        val soft = curveTable(gammaCurve(0.5f))
        assertTrue(feltPressure(0.25f, soft, 0f, 0f) > 0.45f)
        assertEquals(gammaCurve(0.75f).map { it.toList() }, curveFromText(curveText(gammaCurve(0.75f)))!!.map { it.toList() })
        assertNull(curveFromText("nonsense"))
    }

    @Test
    fun brushFilesComeBackAsTheSameBrush() {
        val tip = ByteArray(BRUSH_TIP_SIZE * BRUSH_TIP_SIZE) { (it % 251).toByte() }
        val brush = BrushKind("a", "Dry", 0.3f, 0.12f, 0.8f, 0.4f, 0.6f, 0.7f, 50f, tip = tip, scatter = 0.2f, followStroke = true, taper = 0.3f)
        val back = brushFromJson(brushJson(brush), "b")!!
        assertEquals("b", back.id)
        assertEquals("Dry", back.label)
        assertEquals(0.12f, back.spacing, 1e-6f)
        assertEquals(0.2f, back.scatter, 1e-6f)
        assertTrue(back.followStroke && back.custom)
        assertArrayEquals(tip, back.tip)
        assertNull(brushFromJson("{\"label\":\"x\"}", "c"))
    }

    @Test
    fun brushFilesBringTheSurfaceFromAPhoto() {
        val paper = ByteArray(OWN_PAPER_SIZE * OWN_PAPER_SIZE) { (it % 253).toByte() }
        val brush = BrushKind("a", "Bark", 0.4f, 0.05f, 0.9f, 0.3f, 1f, 0f, 80f, surface = BrushSurface(paper = OWN_PAPER), ownPaper = paper)
        val back = brushFromJson(brushJson(brush), "b")!!
        assertEquals(OWN_PAPER, back.surface.paper)
        assertArrayEquals(paper, back.ownPaper)
        assertArrayEquals(paper, back.derived("erase-", eraser = true, BrushMode.PAINT).ownPaper)
        // Without it, there's nothing for the number to point to.
        val without = BrushKind("a", "Bark", 0.4f, 0.05f, 0.9f, 0.3f, 1f, 0f, 80f, surface = BrushSurface(paper = OWN_PAPER))
        assertEquals(PAPERS.lastIndex, brushFromJson(brushJson(without), "b")!!.surface.paper)
    }

    @Test
    fun procreateSetsGiveOneBrushPerShape() {
        val zip = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { out ->
                for (folder in listOf("one", "two")) {
                    out.putNextEntry(ZipEntry("$folder/Shape.png"))
                    out.write(byteArrayOf(1, 2, 3))
                    out.putNextEntry(ZipEntry("$folder/Brush.archive"))
                    out.write(byteArrayOf(0))
                }
                out.putNextEntry(ZipEntry("two/Grain.png"))
                out.write(byteArrayOf(4))
            }
        }.toByteArray()
        val found = procreateBrushes(zip)
        assertEquals(listOf("one", "two"), found.map { it.folder })
        assertEquals(listOf(false, true), found.map { it.hasGrain })
        assertTrue(procreateBrushes(byteArrayOf(9, 9, 9)).isEmpty())
    }

    @Test
    fun anyBrushCanEraseOrSmudgeAndIsFoundAgain() {
        val ink = BrushKind.INK
        val eraser = BrushKind.erasing(ink)
        assertTrue(eraser.isEraser)
        assertEquals(BrushMode.SMUDGE, BrushKind.smudging(ink).mode)
        assertTrue(eraser === BrushKind.erasing(ink))
        assertTrue(BrushKind.find(eraser.id, BrushKind.entries) === eraser)
        assertNotNull(BrushKind.find(BrushKind.smudging(ink).id, BrushKind.entries))
    }

    @Test
    fun gifFramesDecodeToTheirColors() {
        val width = 37
        val height = 23
        val red = 0xFFD03020.toInt()
        val blue = 0xFF2040C0.toInt()
        // Varied enough that the code table grows past 9 bits and fills up.
        val first = IntArray(width * height) { if ((it * 7 + it / 5) % 3 == 0) red else blue }
        val second = IntArray(width * height) { if (it % 2 == 0) blue else 0xFFFFFFFF.toInt() }
        val big = IntArray(300 * 300) { i -> if ((i * 31 + i / 7 + i / 300) % 5 < 2) red else blue }
        val out = ByteArrayOutputStream()
        GifEncoder.encode(listOf(first, second), width, height, listOf(10, 20), loop = true, out)
        val frames = decodeGif(out.toByteArray())
        assertEquals(2, frames.size)
        assertArrayEquals(first.map { it and 0xFFFFFF }.toIntArray(), frames[0])
        assertArrayEquals(second.map { it and 0xFFFFFF }.toIntArray(), frames[1])
        val bigOut = ByteArrayOutputStream()
        GifEncoder.encode(listOf(big), 300, 300, listOf(10), loop = false, bigOut)
        assertArrayEquals(big.map { it and 0xFFFFFF }.toIntArray(), decodeGif(bigOut.toByteArray())[0])
    }

    /** A plain GIF reader for the files [GifEncoder] writes: global palette, full frames. */
    private fun decodeGif(bytes: ByteArray): List<IntArray> {
        fun u(i: Int) = bytes[i].toInt() and 0xFF
        val width = u(6) or (u(7) shl 8)
        val height = u(8) or (u(9) shl 8)
        val palette = IntArray(256) { (u(13 + it * 3) shl 16) or (u(14 + it * 3) shl 8) or u(15 + it * 3) }
        var at = 13 + 768
        val frames = ArrayList<IntArray>()
        while (u(at) != 0x3B) {
            when (u(at)) {
                0x21 -> {
                    at += 2
                    while (u(at) != 0) at += u(at) + 1
                    at++
                }
                0x2C -> {
                    at += 10
                    val minimum = u(at++)
                    val data = ByteArrayOutputStream()
                    while (u(at) != 0) {
                        data.write(bytes, at + 1, u(at))
                        at += u(at) + 1
                    }
                    at++
                    frames.add(lzwDecode(data.toByteArray(), minimum, width * height).map { palette[it] }.toIntArray())
                }
                else -> error("unexpected block ${u(at)}")
            }
        }
        return frames
    }

    private fun lzwDecode(data: ByteArray, minimum: Int, count: Int): IntArray {
        val clear = 1 shl minimum
        val end = clear + 1
        val out = ArrayList<Int>(count)
        var table = ArrayList<List<Int>>()
        fun reset() {
            table = ArrayList((0 until clear).map { listOf(it) } + listOf(emptyList(), emptyList()))
        }
        reset()
        var size = minimum + 1
        var bit = 0
        var previous: List<Int>? = null
        while (true) {
            var code = 0
            for (i in 0 until size) {
                val byte = data[(bit + i) / 8].toInt() and 0xFF
                code = code or (((byte shr ((bit + i) % 8)) and 1) shl i)
            }
            bit += size
            if (code == clear) {
                reset()
                size = minimum + 1
                previous = null
                continue
            }
            if (code == end) break
            val entry = when {
                code < table.size -> table[code]
                previous != null -> previous + previous[0]
                else -> error("bad code")
            }
            out.addAll(entry)
            if (previous != null && table.size < 4096) table.add(previous + entry[0])
            if (table.size == (1 shl size) && size < 12) size++
            previous = entry
        }
        return out.toIntArray()
    }
}
