package art.cappuccino.paint

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Writes an animated GIF. Every frame shares one palette of up to 256 colors, picked from the
 * colors the frames use most, which suits drawn animation with its few flat colors.
 */
object GifEncoder {
    /** [frames] are opaque ARGB pixels; [delays] are in hundredths of a second, one per frame. */
    fun encode(frames: List<IntArray>, width: Int, height: Int, delays: List<Int>, loop: Boolean, out: OutputStream) {
        val palette = palette(frames)
        val lookup = IntArray(1 shl 15) { -1 }
        fun index(color: Int): Int {
            val key = ((color shr 9) and 0x7C00) or ((color shr 6) and 0x3E0) or ((color shr 3) and 0x1F)
            if (lookup[key] < 0) lookup[key] = nearest(palette, color)
            return lookup[key]
        }
        out.write("GIF89a".toByteArray())
        short(out, width)
        short(out, height)
        out.write(0xF7) // A global table of 256 colors.
        out.write(0)
        out.write(0)
        for (i in 0 until 256) {
            val color = palette.getOrElse(i) { 0 }
            out.write((color shr 16) and 0xFF)
            out.write((color shr 8) and 0xFF)
            out.write(color and 0xFF)
        }
        if (loop) {
            out.write(byteArrayOf(0x21, 0xFF.toByte(), 11) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0))
        }
        frames.forEachIndexed { frame, pixels ->
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0))
            short(out, delays[frame].coerceAtLeast(2))
            out.write(0)
            out.write(0)
            out.write(0x2C)
            short(out, 0)
            short(out, 0)
            short(out, width)
            short(out, height)
            out.write(0)
            val indices = ByteArray(pixels.size) { index(pixels[it]).toByte() }
            out.write(8)
            lzw(indices, out)
        }
        out.write(0x3B)
    }

    private fun short(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    /** The most used colors, by 5 bits a channel, averaged within each bin. */
    private fun palette(frames: List<IntArray>): IntArray {
        val count = IntArray(1 shl 15)
        val red = LongArray(1 shl 15)
        val green = LongArray(1 shl 15)
        val blue = LongArray(1 shl 15)
        frames.forEach { pixels ->
            val step = maxOf(1, pixels.size / 200_000)
            for (i in pixels.indices step step) {
                val color = pixels[i]
                val key = ((color shr 9) and 0x7C00) or ((color shr 6) and 0x3E0) or ((color shr 3) and 0x1F)
                count[key]++
                red[key] += ((color shr 16) and 0xFF).toLong()
                green[key] += ((color shr 8) and 0xFF).toLong()
                blue[key] += (color and 0xFF).toLong()
            }
        }
        val used = count.indices.filter { count[it] > 0 }.sortedByDescending { count[it] }.take(256)
        return IntArray(used.size) { i ->
            val key = used[i]
            val n = count[key]
            ((red[key] / n).toInt() shl 16) or ((green[key] / n).toInt() shl 8) or (blue[key] / n).toInt()
        }
    }

    private fun nearest(palette: IntArray, color: Int): Int {
        var best = 0
        var bestDistance = Int.MAX_VALUE
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        palette.forEachIndexed { i, entry ->
            val dr = r - ((entry shr 16) and 0xFF)
            val dg = g - ((entry shr 8) and 0xFF)
            val db = b - (entry and 0xFF)
            val distance = 2 * dr * dr + 4 * dg * dg + 3 * db * db
            if (distance < bestDistance) {
                bestDistance = distance
                best = i
            }
        }
        return best
    }

    /** LZW-compresses 8-bit indices into GIF data sub-blocks. */
    private fun lzw(indices: ByteArray, out: OutputStream) {
        val clear = 256
        val end = 257
        val data = ByteArrayOutputStream()
        var bits = 0
        var bitCount = 0
        var codeSize = 9
        fun put(code: Int) {
            bits = bits or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                data.write(bits and 0xFF)
                bits = bits ushr 8
                bitCount -= 8
            }
        }
        val table = HashMap<Int, Int>()
        var next = 258
        put(clear)
        var prefix = indices.firstOrNull()?.toInt()?.and(0xFF) ?: run {
            put(end)
            if (bitCount > 0) data.write(bits and 0xFF)
            blocks(data.toByteArray(), out)
            return
        }
        for (i in 1 until indices.size) {
            val symbol = indices[i].toInt() and 0xFF
            val key = (prefix shl 8) or symbol
            val found = table[key]
            if (found != null) {
                prefix = found
                continue
            }
            put(prefix)
            if (next < 4096) {
                table[key] = next++
                if (next > (1 shl codeSize) && codeSize < 12) codeSize++
            } else {
                put(clear)
                table.clear()
                next = 258
                codeSize = 9
            }
            prefix = symbol
        }
        put(prefix)
        put(end)
        if (bitCount > 0) data.write(bits and 0xFF)
        blocks(data.toByteArray(), out)
    }

    private fun blocks(bytes: ByteArray, out: OutputStream) {
        var offset = 0
        while (offset < bytes.size) {
            val size = minOf(255, bytes.size - offset)
            out.write(size)
            out.write(bytes, offset, size)
            offset += size
        }
        out.write(0)
    }
}
