package art.cappuccino.paint

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Color as paint and as light: pigments that mix as they do on a palette, a color space whose
 * lightness matches what you see, and how a color looks lit and in shadow. web/pigment.js does the
 * same, and so does the wet brush's shader in renderer.cpp.
 */

private const val BANDS = 8
private val CYAN = floatArrayOf(0.944f, 0.965f, 1f, 1f, 1f, 0.605f, 0.019f, 0.012f)
private val MAGENTA = floatArrayOf(1f, 1f, 0.743f, 0.012f, 0.012f, 0.418f, 0.982f, 1f)
private val YELLOW = floatArrayOf(0.012f, 0.012f, 0.281f, 0.894f, 1f, 1f, 0.956f, 0.943f)
private val RED = floatArrayOf(0.053f, 0.031f, 0.012f, 0.012f, 0.012f, 0.377f, 1f, 1f)
private val GREEN = floatArrayOf(0.012f, 0.012f, 0.234f, 1f, 1f, 0.566f, 0.03f, 0.012f)
private val BLUE = floatArrayOf(1f, 1f, 0.699f, 0.092f, 0.012f, 0.012f, 0.028f, 0.036f)
private val BAND_TO_RED = floatArrayOf(0.0191f, 0.0573f, -0.1138f, -0.2797f, -0.0253f, 0.5604f, 0.6472f, 0.1348f)
private val BAND_TO_GREEN = floatArrayOf(-0.0161f, -0.0672f, 0.08f, 0.3797f, 0.4739f, 0.1889f, -0.0289f, -0.0103f)
private val BAND_TO_BLUE = floatArrayOf(0.1153f, 0.6345f, 0.3413f, 0.0085f, -0.0539f, -0.0347f, -0.0096f, -0.0015f)

private fun channels(color: Int) = floatArrayOf(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f)

private fun packed(red: Float, green: Float, blue: Float): Int {
    fun byte(value: Float) = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (0xFF shl 24) or (byte(red) shl 16) or (byte(green) shl 8) or byte(blue)
}

/** How much of each band of light a linear color reflects. */
private fun bands(c: FloatArray): FloatArray {
    val least = min(c[0], min(c[1], c[2]))
    val r = c[0] - least
    val g = c[1] - least
    val b = c[2] - least
    val cyan = min(g, b)
    val magenta = min(r, b)
    val yellow = min(r, g)
    return FloatArray(BANDS) {
        (
            least + cyan * CYAN[it] + magenta * MAGENTA[it] + yellow * YELLOW[it] +
                (r - magenta - yellow) * RED[it] + (g - cyan - yellow) * GREEN[it] + (b - cyan - magenta) * BLUE[it]
            ).coerceIn(0.004f, 1f)
    }
}

private fun fromBands(s: FloatArray) = floatArrayOf(
    s.indices.sumOf { (s[it] * BAND_TO_RED[it]).toDouble() }.toFloat(),
    s.indices.sumOf { (s[it] * BAND_TO_GREEN[it]).toDouble() }.toFloat(),
    s.indices.sumOf { (s[it] * BAND_TO_BLUE[it]).toDouble() }.toFloat(),
)

/** Mixes two colors as paint, [t] of the way to [to]: blue and yellow make green, not gray. */
fun mixPigment(from: Int, to: Int, t: Float): Int {
    val a = channels(from).also { c -> for (i in 0..2) c[i] = c[i].pow(2.2f) }
    val b = channels(to).also { c -> for (i in 0..2) c[i] = c[i].pow(2.2f) }
    fun weight(c: FloatArray) = sqrt(max(0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2], 0.01f))
    val wa = (1f - t) * (1f - t) * weight(a)
    val wb = t * t * weight(b)
    val share = wb / max(wa + wb, 1e-6f)
    val sa = bands(a)
    val sb = bands(b)
    val mixed = fromBands(
        FloatArray(BANDS) {
            val k = (1f - share) * (1f - sa[it]) * (1f - sa[it]) / (2f * sa[it]) + share * (1f - sb[it]) * (1f - sb[it]) / (2f * sb[it])
            1f + k - sqrt(k * k + 2f * k)
        },
    )
    val ra = fromBands(sa)
    val rb = fromBands(sb)
    fun channel(i: Int) = max(0f, mixed[i] + (1f - share) * (a[i] - ra[i]) + share * (b[i] - rb[i])).pow(1f / 2.2f)
    return packed(channel(0), channel(1), channel(2))
}

/** What two paints make: the mix across, and the same with white above and with a dark below. */
fun mixGrid(from: Int, to: Int, steps: Int = 7): List<List<Int>> {
    val middle = List(steps) { mixPigment(from, to, it / (steps - 1f)) }
    return listOf(
        middle.map { mixPigment(it, 0xFFFFFFFF.toInt(), 0.45f) },
        middle,
        middle.map { mixPigment(it, 0xFF1B1620.toInt(), 0.3f) },
    )
}

// --- OKLCH: lightness from 0 to 1 as the eye sees it, chroma, and hue in radians ----------------

private fun toLinear(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
private fun fromLinear(v: Float) = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f

fun toOklch(color: Int): FloatArray {
    val c = channels(color)
    val r = toLinear(c[0])
    val g = toLinear(c[1])
    val b = toLinear(c[2])
    val l = cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b)
    val m = cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b)
    val s = cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b)
    val a = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
    val bb = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
    return floatArrayOf(0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s, hypot(a, bb), atan2(bb, a))
}

private fun oklchLinear(light: Float, chroma: Float, hue: Float): FloatArray {
    val a = chroma * cos(hue)
    val b = chroma * sin(hue)
    val l = (light + 0.3963377774f * a + 0.2158037573f * b).let { it * it * it }
    val m = (light - 0.1055613458f * a - 0.0638541728f * b).let { it * it * it }
    val s = (light - 0.0894841775f * a - 1.2914855480f * b).let { it * it * it }
    return floatArrayOf(
        4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s,
        -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s,
        -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s,
    )
}

/** The strongest chroma a screen can show at this lightness and hue. */
fun mostChroma(light: Float, hue: Float): Float {
    var low = 0f
    var high = 0.4f
    repeat(14) {
        val middle = (low + high) / 2f
        if (oklchLinear(light, middle, hue).all { it in -0.0005f..1.0005f }) low = middle else high = middle
    }
    return low
}

fun fromOklch(light: Float, chroma: Float, hue: Float): Int {
    // The edge of what a screen shows dips near pure blue, so a color that already fits stays as it is.
    val asked = oklchLinear(light, chroma, hue)
    val c = if (asked.all { it in -0.002f..1.002f }) asked else oklchLinear(light, min(chroma, mostChroma(light, hue)), hue)
    return packed(fromLinear(max(0f, c[0])), fromLinear(max(0f, c[1])), fromLinear(max(0f, c[2])))
}

// --- Light on a color ---------------------------------------------------------------------------

/** A kind of light: its [key] color, what fills the shadows, and one line on how it behaves. */
class LightMood(val name: String, val about: String, val key: FloatArray, val fill: FloatArray)

val LIGHT_MOODS = listOf(
    LightMood("Daylight", "Slightly warm light, cool blue shadows.", floatArrayOf(1f, 0.96f, 0.86f), floatArrayOf(0.14f, 0.18f, 0.27f)),
    LightMood("Golden hour", "Orange light, and shadows that turn violet.", floatArrayOf(1.05f, 0.7f, 0.36f), floatArrayOf(0.13f, 0.12f, 0.26f)),
    LightMood("Overcast", "Soft light from everywhere, with gentle shadows.", floatArrayOf(0.55f, 0.58f, 0.62f), floatArrayOf(0.3f, 0.33f, 0.37f)),
    LightMood("Moonlight", "Dim blue light. Colors lose their strength.", floatArrayOf(0.26f, 0.36f, 0.58f), floatArrayOf(0.02f, 0.035f, 0.09f)),
    LightMood("Candlelight", "Deep orange light that falls into warm darks.", floatArrayOf(0.95f, 0.48f, 0.15f), floatArrayOf(0.05f, 0.02f, 0.025f)),
    LightMood("Neon", "Pink light against a cyan fill.", floatArrayOf(1f, 0.22f, 0.62f), floatArrayOf(0.02f, 0.15f, 0.24f)),
)

val LIGHT_STEPS = listOf("Highlight", "Light", "Halftone", "Shadow", "Reflected", "Cast")

private fun lit(local: FloatArray, mood: LightMood, key: Float, fill: Float, shine: Float = 0f): Int {
    fun channel(i: Int): Float {
        val surface = local[i] * (mood.key[i] * key + mood.fill[i] * fill)
        return fromLinear((surface + mood.key[i] * shine).coerceIn(0f, 1f))
    }
    return packed(channel(0), channel(1), channel(2))
}

/** [color] under a light, from its highlight to the shadow it casts, as LIGHT_STEPS names them. */
fun lightSteps(color: Int, mood: LightMood): List<Int> {
    val c = channels(color)
    // Pure black or a pure primary can't take a colored light, so paint is never quite pure.
    val local = FloatArray(3) { 0.02f + 0.95f * toLinear(c[it]) }
    return listOf(
        lit(local, mood, 1f, 1f, 0.45f), lit(local, mood, 1f, 1f), lit(local, mood, 0.42f, 1f),
        lit(local, mood, 0.02f, 0.75f), lit(local, mood, 0.07f, 1.35f), lit(local, mood, 0f, 0.4f),
    )
}

/** A ball of [color] under a light from the upper left, [size] pixels on each side, for studying. */
fun lightBall(color: Int, mood: LightMood, size: Int): IntArray {
    val c = channels(color)
    val local = FloatArray(3) { 0.02f + 0.95f * toLinear(c[it]) }
    val ground = floatArrayOf(0.42f, 0.4f, 0.38f)
    val key = floatArrayOf(-0.52f, -0.62f, 0.59f)
    val radius = size * 0.33f
    val cx = size * 0.46f
    val cy = size * 0.45f
    return IntArray(size * size) { index ->
        val x = (index % size + 0.5f - cx) / radius
        val y = (index / size + 0.5f - cy) / radius
        val reach = x * x + y * y
        // The shadow lies on the table, away from the light, darkest where the ball touches it.
        val sx = (x - 0.55f) / 1.25f
        val sy = (y - 1.0f) / 0.34f
        val shadow = 1f - smooth(0.35f, 1.15f, sqrt(sx * sx + sy * sy))
        val table = lit(ground, mood, 0.8f * (1f - shadow), 1f - 0.5f * shadow)
        if (reach >= 1.03f) return@IntArray table
        val z = sqrt(max(0f, 1f - reach))
        val facing = x * key[0] + y * key[1] + z * key[2]
        val half = max(0f, x * -0.29f + y * -0.35f + z * 0.89f)
        val bounce = max(0f, y) * 0.6f
        val ball = lit(local, mood, smooth(-0.06f, 1f, facing) * 1.02f, 0.75f + bounce, half.pow(46f) * 0.6f)
        if (reach <= 0.97f) ball else mixLight(ball, table, (reach - 0.97f) / 0.06f)
    }
}

private fun smooth(low: Float, high: Float, value: Float): Float {
    val t = ((value - low) / (high - low)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun mixLight(from: Int, to: Int, t: Float): Int {
    val a = channels(from)
    val b = channels(to)
    return packed(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t)
}
