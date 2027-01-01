package art.cappuccino.paint

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min
import kotlin.math.max
import kotlin.math.pow

const val DEFAULT_CANVAS_WIDTH = 4096
const val DEFAULT_CANVAS_HEIGHT = 2732
const val MAX_CANVAS_SIDE = 8192

private const val MIN_LAYERS = 8
private const val MAX_LAYER_LIMIT = 64

/** Layers use a share of device memory, so smaller canvases can hold more of them. */
fun layerLimit(width: Int, height: Int, deviceMemoryBytes: Long): Int {
    val perLayer = width.toLong() * height * 4
    return (deviceMemoryBytes / 5 / perLayer).toInt().coerceIn(MIN_LAYERS, MAX_LAYER_LIMIT)
}

enum class BrushMode { PAINT, FILL, SMUDGE, GRADIENT, LASSO, CLONE }

private const val FAINTEST_STAMP = 1f / 255f
private const val SHAPE_SPACING = 0.035f
// Brushes with stamps farther apart than this, such as leaves, are meant to show each one.
private const val LOOSE_SPACING = 0.2f
/** How much the stamps of a brush with a fully rough edge differ from each other. */
const val ROUGH_SIZE_JITTER = 0.1f
const val ROUGH_ANGLE_JITTER = 0.01f

/** The surfaces a brush can catch on, in the engine's order. */
val PAPERS = listOf("None", "Sketch", "Cold press", "Canvas", "Rough", "Laid", "Streaks", "Plaster", "Grunge")
/** The surface a brush brings along, such as one from a photo, after PAPERS. */
val OWN_PAPER = PAPERS.size
/** How many pixels across it is, as kPaperSize in papers.h. */
const val OWN_PAPER_SIZE = 512
const val SMALLEST_GRAIN = 0.5f
const val BIGGEST_GRAIN = 3f

/**
 * How a brush meets what's under it: [wet], how much it mixes with the paint already there, which of
 * PAPERS its strokes catch on, how much of the grain shows, how big it is, where 1 is its own size,
 * and how rough the stroke's edge is, from 0, clean, to 1. The other amounts run from 0 to 1.
 */
data class BrushSurface(val wet: Float = 0f, val paper: Int = 0, val depth: Float = 0.8f, val scale: Float = 1f, val rough: Float = 0f) {
    fun text() = "$wet,$paper,$depth,$scale,$rough"

    companion object {
        /** Reads [text], or null when it isn't one. Older ones stop at the depth. */
        fun from(text: String?): BrushSurface? {
            val parts = text?.split(",")?.map { it.toFloatOrNull() ?: return null } ?: return null
            if (parts.size < 3) return null
            val paper = parts[1].toInt().let { if (it == OWN_PAPER) it else it.coerceIn(PAPERS.indices) }
            return BrushSurface(parts[0], paper, parts[2], parts.getOrElse(3) { 1f }, parts.getOrElse(4) { 0f })
        }
    }
}

class BrushKind(
    val id: String,
    val label: String,
    val minScale: Float,
    val spacing: Float,
    val flow: Float,
    val pressureFlow: Float,
    val hardness: Float,
    val grain: Float,
    val defaultSize: Float,
    val isEraser: Boolean = false,
    val mode: BrushMode = BrushMode.PAINT,
    val tip: ByteArray? = null,
    val custom: Boolean = false,
    val scatter: Float = 0f,
    val sizeJitter: Float = 0f,
    val angleJitter: Float = 0f,
    val shadeJitter: Float = 0f,
    val hueJitter: Float = 0f,
    val strokeJitter: Float = 0f,
    /** Turns the tip along the stroke, as a bristle brush drags, instead of with the pen. */
    val followStroke: Boolean = false,
    /** How far strokes thin at their ends unless you change it, from 0 to 1. */
    val taper: Float = 0f,
    val surface: BrushSurface = BrushSurface(),
    /** For the pencils of 3D layers, which one it is in the engine. -1 paints. */
    val sketch: Int = -1,
    /** Its own surface, for OWN_PAPER: OWN_PAPER_SIZE x OWN_PAPER_SIZE heights. */
    val ownPaper: ByteArray? = null,
) {
    val isTool get() = !isEraser && mode != BrushMode.PAINT

    /** The same brush with its settings and tip, made to erase or to smudge. */
    fun derived(prefix: String, eraser: Boolean, as_: BrushMode) = BrushKind(
        "$prefix$id", label, minScale, spacing, flow, pressureFlow, hardness, grain, defaultSize, eraser, as_, tip, custom,
        scatter, sizeJitter, angleJitter, if (eraser) 0f else shadeJitter, if (eraser) 0f else hueJitter, 0f, followStroke, taper,
        surface.copy(wet = 0f), ownPaper = ownPaper,
    )

    /**
     * Stamp alpha that builds up to about [opacity] across one stamp width. Layers keep 8 bits, so
     * a fainter stamp than [FAINTEST_STAMP] would round to nothing and the brush wouldn't paint.
     */
    fun stampFlow(opacity: Float): Float =
        if (opacity >= 1f) flow else max(flow * (1f - (1f - opacity).pow(spacing)), min(flow, FAINTEST_STAMP))

    /** Stamps this far apart draw a picked shape's corners as one edge, not as the teeth of a saw. */
    val shapeSpacing get() = if (spacing > LOOSE_SPACING) spacing else min(spacing, SHAPE_SPACING)

    /** [stampFlow] for a picked shape, whose closer stamps each lay down less. */
    fun shapeFlow(opacity: Float): Float {
        val stamp = stampFlow(opacity)
        return if (stamp >= 1f) stamp else max(1f - (1f - stamp).pow(shapeSpacing / spacing), min(flow, FAINTEST_STAMP))
    }

    /**
     * The color one stroke paints with. [strokeJitter] moves the hue, saturation, and value a little
     * for each stroke, so repeated marks such as leaves don't all match.
     */
    fun strokeColor(base: Int, random: java.util.Random, variety: Float = 0f): Int {
        val strokeJitter = max(strokeJitter, variety)
        if (strokeJitter <= 0f || isEraser) return base
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(base, hsv)
        fun spread() = random.nextFloat() * 2f - 1f
        hsv[0] = (hsv[0] + spread() * STROKE_HUE_DEGREES * strokeJitter + 360f) % 360f
        hsv[1] = (hsv[1] + spread() * STROKE_SPREAD * strokeJitter).coerceIn(0f, 1f)
        hsv[2] = (hsv[2] + spread() * STROKE_SPREAD * strokeJitter).coerceIn(0f, 1f)
        return android.graphics.Color.HSVToColor(android.graphics.Color.alpha(base), hsv)
    }

    /** Each dab's lightness change, raised by the color variety you set for this brush. */
    fun stampShade(variety: Float) = if (isEraser) shadeJitter else max(shadeJitter, variety * VARIETY_SHADE)

    /** Each dab's hue change, raised by the color variety you set for this brush. */
    fun stampHue(variety: Float) = if (isEraser) hueJitter else max(hueJitter, variety * VARIETY_HUE)

    companion object {
        private const val VARIETY_SHADE = 0.1f
        private const val VARIETY_HUE = 0.25f
        private const val STROKE_HUE_DEGREES = 24f
        private const val STROKE_SPREAD = 0.14f
        val INK = BrushKind("ink", "Ink", 0.12f, 0.08f, 1f, 0f, 1f, 0f, 24f)
        private val LINER = BrushKind("liner", "Liner", 0.85f, 0.06f, 1f, 0f, 1f, 0f, 12f)
        private val PENCIL = BrushKind("pencil", "Pencil", 0.5f, 0.1f, 0.35f, 0.8f, 0.7f, 0.8f, 16f)
        private val FINE_PENCIL = BrushKind("fine-pencil", "Fine pencil", 0.35f, 0.05f, 0.55f, 0.95f, 0.8f, 0.65f, 9f)
        private val SOFT_PENCIL = BrushKind("soft-pencil", "Soft pencil", 0.55f, 0.07f, 0.42f, 0.9f, 0.55f, 0.95f, 30f)
        private val CHARCOAL = BrushKind("charcoal", "Charcoal", 0.7f, 0.1f, 0.55f, 0.6f, 0.6f, 1f, 60f)
        private val CHALK = BrushKind("chalk", "Chalk", 0.8f, 0.12f, 0.6f, 0.3f, 0.8f, 0.9f, 80f)
        private val MARKER = BrushKind("marker", "Marker", 0.9f, 0.05f, 0.18f, 0.2f, 0.9f, 0f, 70f)
        private val SOFT = BrushKind("soft", "Soft", 0.6f, 0.06f, 0.08f, 0.7f, 0f, 0f, 160f)
        private val WASH = BrushKind("wash", "Wash", 0.7f, 0.08f, 0.05f, 0.5f, 0.2f, 0.35f, 220f)
        private const val TIP_SIZE = 128

        /** Scattered soft dots, repeatable because the seed is fixed. */
        private fun spongeTip(): ByteArray {
            val random = java.util.Random(11)
            val tip = ByteArray(TIP_SIZE * TIP_SIZE)
            repeat(420) {
                val x = random.nextInt(TIP_SIZE)
                val y = random.nextInt(TIP_SIZE)
                val radius = 1 + random.nextInt(4)
                for (dy in -radius..radius) {
                    for (dx in -radius..radius) {
                        val px = x + dx
                        val py = y + dy
                        if (px in 0 until TIP_SIZE && py in 0 until TIP_SIZE && dx * dx + dy * dy <= radius * radius) {
                            tip[py * TIP_SIZE + px] = -1
                        }
                    }
                }
            }
            return tip
        }

        /** Broken parallel bristle lines. */
        private fun dryBrushTip(): ByteArray {
            val random = java.util.Random(23)
            val tip = ByteArray(TIP_SIZE * TIP_SIZE)
            var row = 0
            while (row < TIP_SIZE) {
                val thickness = 1 + random.nextInt(3)
                val start = random.nextInt(24)
                val end = TIP_SIZE - random.nextInt(24)
                for (y in row until minOf(TIP_SIZE, row + thickness)) {
                    for (x in start until end) {
                        if (random.nextInt(9) != 0) tip[y * TIP_SIZE + x] = -1
                    }
                }
                row += thickness + 1 + random.nextInt(3)
            }
            return tip
        }

        private val SPONGE = BrushKind(
            "sponge", "Sponge", 0.8f, 0.45f, 0.55f, 0.5f, 0.5f, 0f, 120f, tip = spongeTip(),
        )
        private val DRY_BRUSH = BrushKind(
            "dry-brush", "Dry brush", 0.7f, 0.12f, 0.45f, 0.5f, 0.5f, 0.3f, 110f, tip = dryBrushTip(),
        )
        /**
         * A loaded flat bristle brush: rows of bristles across a rounded tip, nearly all of them
         * laying paint, with ragged ends and a few dry bristles that leave thin streaks.
         */
        private fun acrylicTip(): ByteArray {
            val random = java.util.Random(31)
            val tip = ByteArray(TIP_SIZE * TIP_SIZE)
            for (y in 0 until TIP_SIZE) {
                val v = y / (TIP_SIZE - 1f) * 2f - 1f
                val half = (kotlin.math.sqrt(1f - v * v * 0.85f) * TIP_SIZE / 2f).toInt()
                val start = TIP_SIZE / 2 - half + random.nextInt(24)
                val end = TIP_SIZE / 2 + half - random.nextInt(24)
                // Some bristles carry no paint and some only a little, so streaks show along the stroke.
                val load = random.nextInt(10)
                if (load < 2) continue
                for (x in start until end) {
                    if (random.nextInt(if (load < 4) 2 else 16) != 0) tip[y * TIP_SIZE + x] = -1
                }
            }
            return tip
        }

        /** A drier load: bristles that skip over the canvas, leaving broken, scumbled runs. */
        private fun dryAcrylicTip(): ByteArray {
            val random = java.util.Random(37)
            val tip = ByteArray(TIP_SIZE * TIP_SIZE)
            var y = 0
            while (y < TIP_SIZE) {
                val thickness = 2 + random.nextInt(3)
                var x = random.nextInt(12)
                val end = TIP_SIZE - random.nextInt(12)
                while (x < end) {
                    val run = 4 + random.nextInt(18)
                    val painted = random.nextInt(10) < 7
                    for (row in y until minOf(TIP_SIZE, y + thickness)) {
                        for (column in x until minOf(end, x + run)) {
                            if (painted && random.nextInt(7) != 0) tip[row * TIP_SIZE + column] = -1
                        }
                    }
                    x += run
                }
                y += thickness + random.nextInt(2)
            }
            return tip
        }

        private val ACRYLIC = BrushKind(
            "acrylic", "Acrylic", 0.65f, 0.05f, 0.8f, 0.3f, 0.75f, 0.12f, 100f, tip = acrylicTip(),
            shadeJitter = 0.04f, strokeJitter = 0.06f, followStroke = true,
        )
        private val DRY_ACRYLIC = BrushKind(
            "dry-acrylic", "Dry acrylic", 0.6f, 0.1f, 0.75f, 0.5f, 0.6f, 0.55f, 120f, tip = dryAcrylicTip(),
            shadeJitter = 0.06f, strokeJitter = 0.08f, followStroke = true,
        )
        val TEXTURE_BRUSHES = listOf(SPONGE, DRY_BRUSH, ACRYLIC, DRY_ACRYLIC)

        // Tips for the illustrator brushes. Whole-number math only, so web/brushes.js makes the very
        // same textures. Each pixel is measured from the tip's middle: dx and dy run from -127 to 127.
        private const val TIP_EDGE = 127 * 127

        private fun roundTip(seed: Long, paint: (java.util.Random, Int, Int, Int) -> Boolean): ByteArray {
            val random = java.util.Random(seed)
            val tip = ByteArray(TIP_SIZE * TIP_SIZE)
            for (y in 0 until TIP_SIZE) {
                for (x in 0 until TIP_SIZE) {
                    val dx = x * 2 - 127
                    val dy = y * 2 - 127
                    val reach = dx * dx + dy * dy
                    if (reach < TIP_EDGE && paint(random, dx, dy, reach)) tip[y * TIP_SIZE + x] = -1
                }
            }
            return tip
        }

        /** Matte and opaque, with a grainy, dry edge. */
        private fun gouacheTip() = roundTip(41) { random, _, _, reach ->
            val inner = TIP_EDGE * 90 / 100
            reach < inner || random.nextInt(100) < (TIP_EDGE - reach) * 100 / (TIP_EDGE - inner)
        }

        /** Wax dragged over paper: rows of heavy and light pressure. */
        private fun crayonTip(): ByteArray {
            val random = java.util.Random(59)
            val loads = IntArray(TIP_SIZE) { if (random.nextInt(4) == 0) 40 else 85 }
            return roundTip(60) { pixels, _, dy, _ -> pixels.nextInt(100) < loads[(dy + 127) / 2] }
        }

        /** Soft and chalky, thick in the middle and powdery toward the edge. */
        private fun pastelTip() = roundTip(61) { random, _, _, reach ->
            random.nextInt(100) < minOf(95, (TIP_EDGE - reach) * 100 / TIP_EDGE + 20)
        }

        /** Ink from a dry brush or a worn nib: solid, with speckled gaps toward the edge. */
        private fun dryInkTip() = roundTip(47) { random, _, _, reach ->
            if (reach > TIP_EDGE * 6 / 10) random.nextInt(10) < 7 else random.nextInt(40) != 0
        }

        /** Scattered pixels, thinning toward the edge so dabs blend without rings, for grain over color. */
        private fun noiseTip() = roundTip(71) { random, _, _, reach -> random.nextInt(100) < (TIP_EDGE - reach) * 60 / TIP_EDGE }

        /** A flat nib held at a slant, so strokes swell and thin with their direction. */
        private fun calligraphyTip() = roundTip(0) { _, dx, dy, _ ->
            val across = dx - dy
            val along = dx + dy
            across * across < 800 && along * along < 28800
        }

        /** Thick bristles in clumps: most carry paint, a few run dry. */
        private fun oilTip(): ByteArray {
            val random = java.util.Random(43)
            val tip = ByteArray(TIP_SIZE * TIP_SIZE)
            var y = 0
            while (y < TIP_SIZE) {
                val clump = 3 + random.nextInt(6)
                val load = random.nextInt(10)
                for (row in y until minOf(TIP_SIZE, y + clump)) {
                    val start = random.nextInt(30)
                    val end = TIP_SIZE - random.nextInt(30)
                    for (x in start until end) {
                        val laid = when {
                            load < 1 -> false
                            load < 3 -> random.nextInt(2) == 0
                            else -> random.nextInt(16) != 0
                        }
                        if (laid) tip[row * TIP_SIZE + x] = -1
                    }
                }
                y += clump
            }
            return tip
        }

        private fun dots(seed: Long, count: Int, smallest: Int, spread: Int): ByteArray {
            val random = java.util.Random(seed)
            val tip = ByteArray(TIP_SIZE * TIP_SIZE)
            repeat(count) {
                val cx = random.nextInt(TIP_SIZE)
                val cy = random.nextInt(TIP_SIZE)
                val radius = smallest + random.nextInt(spread)
                val fromMiddle = (cx * 2 - 127) * (cx * 2 - 127) + (cy * 2 - 127) * (cy * 2 - 127)
                if (fromMiddle > TIP_EDGE) return@repeat
                for (dy in -radius..radius) {
                    for (dx in -radius..radius) {
                        val px = cx + dx
                        val py = cy + dy
                        if (px in 0 until TIP_SIZE && py in 0 until TIP_SIZE && dx * dx + dy * dy <= radius * radius) {
                            tip[py * TIP_SIZE + px] = -1
                        }
                    }
                }
            }
            return tip
        }

        /** A cluster of small, separate dots, for shading in points. */
        private fun stippleTip() = dots(53, 16, 3, 5)

        /** Flicked paint: a few big drops and many small ones. */
        private fun spatterTip(): ByteArray {
            val big = dots(67, 8, 4, 11)
            val small = dots(68, 40, 1, 2)
            return ByteArray(big.size) { if (big[it] != 0.toByte() || small[it] != 0.toByte()) -1 else 0 }
        }

        /** Ink pressed through rough paper: solid, with a torn, ragged edge. */
        private fun roughInkTip() = roundTip(79) { random, _, _, reach ->
            reach < TIP_EDGE * 7 / 10 || random.nextInt(100) < 55
        }

        /** A worn round brush: gritty and broken all the way through. */
        private fun roughRoundTip() = roundTip(83) { random, _, _, _ -> random.nextInt(100) < 70 }

        /** Blotchy patches with holes in them, for weathered and dirty surfaces. */
        private fun grungeTip(): ByteArray {
            val blots = dots(89, 12, 6, 16)
            val random = java.util.Random(90)
            return ByteArray(blots.size) { if (blots[it] != 0.toByte() && random.nextInt(100) < 75) -1 else 0 }
        }

        /** A four-point sparkle: thin arms that taper from a bright middle. */
        private fun starTip() = roundTip(0) { _, dx, dy, _ -> kotlin.math.abs(dx) * kotlin.math.abs(dy) < 260 }

        /**
         * Soft round puffs, bright in the middle and fading to nothing, painted as gray levels so
         * overlapping dabs blend without rings. Each puff is x, y, and radius in tip pixels.
         */
        private fun puffs(puffs: List<IntArray>): ByteArray = ByteArray(TIP_SIZE * TIP_SIZE) { index ->
            val x = index % TIP_SIZE
            val y = index / TIP_SIZE
            var best = 0L
            for ((cx, cy, radius) in puffs) {
                val outside = radius.toLong() * radius - ((x - cx) * (x - cx) + (y - cy) * (y - cy))
                if (outside <= 0) continue
                val square = radius.toLong() * radius
                best = maxOf(best, outside * outside * 255 / (square * square))
            }
            best.toInt().toByte()
        }

        /** A cumulus: lumps heaped on a flatter base. */
        private fun cloudTip(): ByteArray {
            val random = java.util.Random(73)
            val lumps = List(4) { intArrayOf(36 + random.nextInt(56), 46 + random.nextInt(24), 32 + random.nextInt(16)) } +
                List(3) { intArrayOf(32 + it * 32, 84, 34) }
            return puffs(lumps)
        }

        private val GOUACHE = BrushKind(
            "gouache", "Gouache", 0.7f, 0.05f, 0.9f, 0.35f, 0.6f, 0.3f, 90f, tip = gouacheTip(), strokeJitter = 0.05f,
        )
        private val OIL = BrushKind(
            "oil", "Oil", 0.65f, 0.05f, 0.85f, 0.3f, 0.7f, 0.15f, 120f, tip = oilTip(),
            shadeJitter = 0.06f, hueJitter = 0.04f, strokeJitter = 0.08f, followStroke = true,
        )
        private val CALLIGRAPHY = BrushKind("calligraphy", "Calligraphy", 0.3f, 0.03f, 1f, 0f, 1f, 0f, 30f, tip = calligraphyTip(), taper = 0.3f)
        private val DRY_INK = BrushKind("dry-ink", "Dry ink", 0.2f, 0.07f, 1f, 0.1f, 0.9f, 0.35f, 26f, tip = dryInkTip(), taper = 0.35f)
        private val STIPPLE = BrushKind(
            "stipple", "Stipple", 0.6f, 0.6f, 1f, 0.3f, 0.9f, 0f, 60f, tip = stippleTip(),
            scatter = 0.25f, sizeJitter = 0.4f, angleJitter = 1f,
        )
        private val CRAYON = BrushKind("crayon", "Crayon", 0.7f, 0.08f, 0.7f, 0.5f, 0.8f, 0.85f, 40f, tip = crayonTip(), angleJitter = 0.15f)
        private val PASTEL = BrushKind("pastel", "Pastel", 0.75f, 0.07f, 0.45f, 0.5f, 0.4f, 0.8f, 80f, tip = pastelTip(), angleJitter = 1f)
        private val SPATTER = BrushKind(
            "spatter", "Spatter", 0.8f, 1.2f, 1f, 0.2f, 0.9f, 0f, 140f, tip = spatterTip(),
            scatter = 0.5f, sizeJitter = 0.7f, angleJitter = 1f,
        )
        private val NOISE = BrushKind("noise", "Noise", 0.9f, 0.3f, 0.25f, 0.3f, 0.5f, 0.4f, 200f, tip = noiseTip(), angleJitter = 1f)
        private val ROUGH_INK = BrushKind("rough-ink", "Rough ink", 0.25f, 0.05f, 1f, 0.1f, 1f, 0.2f, 30f, tip = roughInkTip(), angleJitter = 1f)
        private val ROUGH_ROUND = BrushKind(
            "rough-round", "Rough round", 0.6f, 0.08f, 0.6f, 0.4f, 0.7f, 0.6f, 70f, tip = roughRoundTip(), angleJitter = 1f,
        )
        private val GRUNGE = BrushKind(
            "grunge", "Grunge", 0.8f, 0.25f, 0.5f, 0.3f, 0.6f, 0.3f, 160f, tip = grungeTip(),
            scatter = 0.2f, sizeJitter = 0.4f, angleJitter = 1f, shadeJitter = 0.08f,
        )
        private val CLOUDS = BrushKind(
            "clouds", "Clouds", 0.6f, 0.12f, 0.22f, 0.5f, 0.2f, 0f, 300f, tip = cloudTip(),
            scatter = 0.2f, sizeJitter = 0.35f, angleJitter = 0.05f, shadeJitter = 0.05f, strokeJitter = 0.05f,
        )
        private val STARS = BrushKind(
            "stars", "Stars", 0.5f, 1.5f, 1f, 0.2f, 0.9f, 0f, 60f, tip = starTip(),
            scatter = 1.2f, sizeJitter = 0.9f, angleJitter = 0.2f, shadeJitter = 0.2f,
        )
        private val SNOW = BrushKind(
            "snow", "Snow", 0.6f, 1f, 0.9f, 0.2f, 0.5f, 0f, 50f, tip = puffs(listOf(intArrayOf(64, 64, 60))),
            scatter = 1.4f, sizeJitter = 0.8f, shadeJitter = 0.1f,
        )
        private val GRAPHITE = BrushKind(
            "graphite", "Graphite", 0.45f, 0.06f, 0.6f, 0.85f, 0.75f, 0f, 18f, surface = BrushSurface(paper = 1, depth = 0.95f),
        )
        private val WATERCOLOR = BrushKind(
            "watercolor", "Watercolor", 0.55f, 0.07f, 0.12f, 0.4f, 0.55f, 0f, 180f, surface = BrushSurface(0.45f, 2, 0.6f),
        )
        private val WET_OIL = BrushKind(
            "wet-oil", "Wet oil", 0.7f, 0.05f, 0.9f, 0.2f, 0.7f, 0f, 110f, tip = oilTip(),
            strokeJitter = 0.05f, followStroke = true, surface = BrushSurface(0.7f, 3, 0.35f),
        )
        private val SOFT_BLEND = BrushKind(
            "soft-blend", "Soft blend", 0.75f, 0.06f, 0.35f, 0.6f, 0.15f, 0f, 150f, surface = BrushSurface(0.75f),
        )
        private val DRY_CANVAS = BrushKind(
            "dry-canvas", "Dry canvas", 0.75f, 0.07f, 0.7f, 0.5f, 0.7f, 0f, 120f, tip = dryAcrylicTip(),
            followStroke = true, surface = BrushSurface(paper = 3, depth = 1f),
        )
        /** Brushes that mix with the paint under them. */
        val WET_BRUSHES = listOf(WATERCOLOR, WET_OIL, SOFT_BLEND, DRY_CANVAS)

        // Opaque paint in planes: flat and angular tips with torn edges and streaks, each stroke a
        // little off your color, as painters block in a scene before any detail.
        private val BLOCK_IN = BrushKind(
            "block-in", "Block in", 0.75f, 0.03f, 1f, 0.1f, 0.95f, 0f, 110f, tip = shapeTip("Square", 0.05f),
            shadeJitter = 0.02f, strokeJitter = 0.3f, followStroke = true, surface = BrushSurface(paper = 6, depth = 0.4f, rough = 0.45f),
        )
        private val FLAT_GOUACHE = BrushKind(
            "flat-gouache", "Flat gouache", 0.7f, 0.025f, 1f, 0.2f, 0.95f, 0f, 90f, tip = shapeTip("Flat", 0.05f),
            shadeJitter = 0.02f, strokeJitter = 0.2f, surface = BrushSurface(paper = 2, depth = 0.5f, rough = 0.35f),
        )
        private val BRISTLE_DRAG = BrushKind(
            "bristle-drag", "Bristle drag", 0.8f, 0.025f, 0.9f, 0.35f, 0.9f, 0f, 120f, tip = shapeTip("Bristles", 0.1f),
            strokeJitter = 0.25f, followStroke = true, surface = BrushSurface(paper = 6, depth = 0.75f, rough = 0.5f),
        )
        private val FACET = BrushKind(
            "facet", "Facet", 0.3f, 0.025f, 1f, 0.05f, 1f, 0f, 80f, tip = shapeTip("Triangle", 0f),
            strokeJitter = 0.3f, surface = BrushSurface(paper = 7, depth = 0.25f, rough = 0.3f),
        )
        private val PALETTE_KNIFE = BrushKind(
            "palette-knife", "Palette knife", 0.9f, 0.025f, 1f, 0.15f, 1f, 0f, 130f, tip = turnedTip(shapeTip("Flat", 0f)),
            shadeJitter = 0.03f, strokeJitter = 0.25f, followStroke = true, surface = BrushSurface(0.25f, 7, 0.6f, 1.4f, 0.55f),
        )
        private val SCUMBLE = BrushKind(
            "scumble", "Scumble", 0.7f, 0.05f, 0.7f, 0.6f, 0.7f, 0f, 170f, tip = shapeTip("Oval", 0.3f),
            strokeJitter = 0.2f, surface = BrushSurface(paper = 8, depth = 1f, scale = 1.2f, rough = 0.8f),
        )
        private val VINE_CHARCOAL = BrushKind(
            "vine-charcoal", "Vine charcoal", 0.6f, 0.05f, 0.55f, 0.7f, 0.6f, 0f, 55f, surface = BrushSurface(paper = 5, depth = 0.9f, rough = 0.5f),
        )

        // Uneven on purpose, with broken edges and a surface of their own, in 2D as in the 3D pencils.
        private val CHARCOAL_BLOCK = BrushKind(
            "charcoal-block", "Charcoal block", 0.75f, 0.03f, 0.8f, 0.45f, 0.85f, 0f, 120f, tip = shapeTip("Flat", 0.1f),
            surface = BrushSurface(paper = 8, depth = 0.95f, rough = 0.8f),
        )
        private val DRY_SUMI = BrushKind(
            "dry-sumi", "Dry sumi", 0.35f, 0.025f, 1f, 0.2f, 0.95f, 0f, 90f, tip = shapeTip("Bristles", 0.05f),
            followStroke = true, taper = 0.2f, surface = BrushSurface(paper = 6, depth = 0.95f, scale = 1.3f, rough = 0.75f),
        )
        private val TORN_EDGE = BrushKind(
            "torn-edge", "Torn edge", 0.85f, 0.03f, 1f, 0.05f, 1f, 0f, 100f, tip = shapeTip("Round", 0.02f),
            surface = BrushSurface(paper = 7, depth = 0.35f, scale = 1.5f, rough = 1f),
        )
        private val CRACKED = BrushKind(
            "cracked", "Cracked paint", 0.8f, 0.03f, 1f, 0.3f, 0.9f, 0f, 140f, tip = shapeTip("Square", 0.1f),
            strokeJitter = 0.1f, followStroke = true, surface = BrushSurface(paper = 7, depth = 1f, scale = 2f, rough = 0.6f),
        )
        val INK_BRUSHES = listOf(CALLIGRAPHY, DRY_INK, DRY_SUMI, STIPPLE)
        val PAINTERLY_BRUSHES = listOf(BLOCK_IN, FLAT_GOUACHE, BRISTLE_DRAG, FACET, PALETTE_KNIFE, SCUMBLE, CRACKED, TORN_EDGE)
        val GRAIN_BRUSHES = listOf(CRAYON, PASTEL, CHARCOAL_BLOCK, SPATTER, NOISE, ROUGH_INK, ROUGH_ROUND, GRUNGE)
        val ELEMENT_BRUSHES = listOf(CLOUDS, STARS, SNOW)

        private fun sketchPencil(id: String, label: String, sketch: Int, size: Float, surface: BrushSurface = BrushSurface()) =
            BrushKind("sketch-$id", label, 0.35f, 0.04f, 1f, 0f, 1f, 0f, size, surface = surface, sketch = sketch)

        /** The pencils of 3D layers, in the engine's order, with the same numbers as web/studio/sketch.js. */
        val SKETCH_PENCILS = listOf(
            sketchPencil("pencil", "3D pencil", 0, 20f, BrushSurface(paper = 1, depth = 0.85f, rough = 0.25f)),
            sketchPencil("ink", "3D ink", 1, 16f),
            sketchPencil("ribbon", "Ribbon", 2, 70f),
            sketchPencil("tube", "Tube", 3, 60f),
            sketchPencil("hatch", "Hatching", 4, 90f),
            sketchPencil("charcoal", "3D charcoal", 5, 60f, BrushSurface(paper = 8, depth = 0.9f, rough = 0.7f)),
            sketchPencil("dry", "3D dry brush", 6, 110f, BrushSurface(paper = 6, depth = 0.85f, scale = 1.2f, rough = 0.7f)),
        )

        private fun blobTip(paint: (Float, Float) -> Boolean) = ByteArray(TIP_SIZE * TIP_SIZE) { index ->
            val x = (index % TIP_SIZE) / (TIP_SIZE - 1f) * 2f - 1f
            val y = (index / TIP_SIZE) / (TIP_SIZE - 1f) * 2f - 1f
            if (paint(x, y)) -1 else 0
        }

        private val LEAVES = BrushKind(
            "leaves", "Leaves", 0.5f, 0.55f, 0.9f, 0.2f, 0.8f, 0f, 90f,
            tip = blobTip { x, y -> x * x * 7f + y * y < 0.95f },
            scatter = 0.7f, sizeJitter = 0.5f, angleJitter = 1f, shadeJitter = 0.25f, hueJitter = 0.3f, strokeJitter = 0.4f,
        )
        private val GRASS = BrushKind(
            "grass", "Grass", 0.6f, 0.2f, 0.9f, 0.2f, 0.8f, 0f, 120f,
            tip = blobTip { x, y -> kotlin.math.abs(x) < 0.09f * (1f - y) && y > -0.95f },
            scatter = 0.45f, sizeJitter = 0.5f, angleJitter = 0.09f, shadeJitter = 0.2f, hueJitter = 0.25f, strokeJitter = 0.3f,
        )
        private val ROCKS = BrushKind(
            "rocks", "Rocks", 0.6f, 0.6f, 1f, 0.1f, 0.9f, 0.25f, 110f,
            tip = blobTip { x, y -> kotlin.math.abs(x) + kotlin.math.abs(y) * 1.3f + kotlin.math.abs(x + y) * 0.35f < 1f },
            scatter = 0.6f, sizeJitter = 0.7f, angleJitter = 1f, shadeJitter = 0.3f, strokeJitter = 0.2f,
        )
        private val PARTICLES = BrushKind(
            "particles", "Particles", 0.4f, 0.5f, 1f, 0.4f, 0.5f, 0f, 90f,
            scatter = 1.1f, sizeJitter = 0.9f, shadeJitter = 0.15f,
        )
        val SCATTER_BRUSHES = listOf(LEAVES, GRASS, ROCKS, PARTICLES)

        val SMUDGE = BrushKind(
            "smudge", "Smudge", 0.6f, 0.2f, 0.65f, 0.4f, 0.5f, 0f, 90f, mode = BrushMode.SMUDGE,
        )
        val CLONE = BrushKind("clone", "Clone", 0.5f, 0.08f, 0.9f, 0.4f, 0.4f, 0f, 70f, mode = BrushMode.CLONE)
        private const val ERASE_PREFIX = "erase-with:"
        private const val SMUDGE_PREFIX = "smudge-with:"
        private val derivedKinds = HashMap<String, BrushKind>()

        /** Any brush as an eraser, the same one each time, so it's selected like the others. */
        fun erasing(kind: BrushKind) = derivedKinds.getOrPut(ERASE_PREFIX + kind.id) { kind.derived(ERASE_PREFIX, true, BrushMode.PAINT) }

        /** Any brush as a smudge, the same one each time. */
        fun smudging(kind: BrushKind) = derivedKinds.getOrPut(SMUDGE_PREFIX + kind.id) { kind.derived(SMUDGE_PREFIX, false, BrushMode.SMUDGE) }

        /** The brush with [id] among [all], including brushes made to erase or smudge. */
        fun find(id: String, all: List<BrushKind>): BrushKind? = when {
            id.startsWith(ERASE_PREFIX) -> all.firstOrNull { it.id == id.removePrefix(ERASE_PREFIX) }?.let(::erasing)
            id.startsWith(SMUDGE_PREFIX) -> all.firstOrNull { it.id == id.removePrefix(SMUDGE_PREFIX) }?.let(::smudging)
            else -> all.firstOrNull { it.id == id }
        }
        val FILL = BrushKind("fill", "Fill", 1f, 1f, 1f, 0f, 1f, 0f, 40f, mode = BrushMode.FILL)
        val GRADIENT = BrushKind(
            "gradient", "Gradient", 1f, 1f, 1f, 0f, 1f, 0f, 40f, mode = BrushMode.GRADIENT,
        )
        val LASSO_FILL = BrushKind(
            "lasso-fill", "Lasso fill", 1f, 1f, 1f, 0f, 1f, 0f, 40f, mode = BrushMode.LASSO,
        )
        val ERASE_INK = BrushKind("erase-ink", "Ink", 0.12f, 0.08f, 1f, 0f, 1f, 0f, 40f, true)
        private val ERASERS = listOf(
            ERASE_INK,
            BrushKind("erase-liner", "Liner", 0.85f, 0.06f, 1f, 0f, 1f, 0f, 24f, true),
            BrushKind("erase-fine-pencil", "Fine pencil", 0.35f, 0.05f, 0.55f, 0.95f, 0.8f, 0.65f, 18f, true),
            BrushKind("erase-pencil", "Pencil", 0.5f, 0.1f, 0.35f, 0.8f, 0.7f, 0.8f, 30f, true),
            BrushKind("erase-soft-pencil", "Soft pencil", 0.55f, 0.07f, 0.42f, 0.9f, 0.55f, 0.95f, 50f, true),
            BrushKind("erase-charcoal", "Charcoal", 0.7f, 0.1f, 0.55f, 0.6f, 0.6f, 1f, 80f, true),
            BrushKind("erase-chalk", "Chalk", 0.8f, 0.12f, 0.6f, 0.3f, 0.8f, 0.9f, 80f, true),
            BrushKind("erase-marker", "Marker", 0.9f, 0.05f, 0.18f, 0.2f, 0.9f, 0f, 90f, true),
            BrushKind("erase-soft", "Soft", 0.6f, 0.06f, 0.15f, 0.5f, 0f, 0f, 160f, true),
            BrushKind("erase-wash", "Wash", 0.7f, 0.08f, 0.08f, 0.5f, 0.2f, 0.35f, 220f, true),
            BrushKind("erase-lasso", "Lasso", 1f, 1f, 1f, 0f, 1f, 0f, 40f, true, BrushMode.LASSO),
        )
        val PAINT_BRUSHES = listOf(INK, LINER, FINE_PENCIL, PENCIL, SOFT_PENCIL, CHARCOAL, CHALK, MARKER, SOFT, WASH)
        val BRUSH_FAMILIES = listOf(
            "Sketch" to PAINT_BRUSHES.take(7) + GRAPHITE + VINE_CHARCOAL,
            "Ink" to INK_BRUSHES,
            "Paint" to WET_BRUSHES + PAINT_BRUSHES.drop(7) + TEXTURE_BRUSHES + listOf(GOUACHE, OIL),
            "Painterly" to PAINTERLY_BRUSHES,
            "Rough" to GRAIN_BRUSHES,
            "Elements" to ELEMENT_BRUSHES + SCATTER_BRUSHES,
        )
        val entries = PAINT_BRUSHES + GRAPHITE + VINE_CHARCOAL + PAINTERLY_BRUSHES + WET_BRUSHES + TEXTURE_BRUSHES + listOf(GOUACHE, OIL) + INK_BRUSHES + GRAIN_BRUSHES + ELEMENT_BRUSHES + SCATTER_BRUSHES + listOf(SMUDGE, CLONE, FILL, GRADIENT, LASSO_FILL) + ERASERS
    }
}

/** Blend modes in the engine's order. From Overlay on, they read the colors underneath. */
val BLEND_MODES = listOf(
    "Normal", "Multiply", "Screen", "Additive", "Darken", "Lighten", "Soft light", "Subtract", "Exclusion",
    "Overlay", "Hard light", "Color dodge", "Color burn", "Difference", "Hue", "Saturation", "Color", "Luminosity",
    "Linear burn", "Darker color", "Lighter color", "Vivid light", "Linear light", "Pin light", "Hard mix", "Divide",
)

/** How the blend list groups them: darkening, lightening, contrast, difference, and color parts. */
val BLEND_GROUPS = listOf(
    listOf(0),
    listOf(1, 4, 12, 18, 19, 7),
    listOf(2, 5, 11, 3, 20),
    listOf(9, 6, 10, 21, 22, 23, 24),
    listOf(13, 8, 25),
    listOf(14, 15, 16, 17),
)

data class LayerInfo(
    val id: Int,
    var name: String,
    var opacity: Float = 1f,
    var visible: Boolean = true,
    var blend: Int = 0,
    var alphaLock: Boolean = false,
    var file: String? = null,
    var clip: Boolean = false,
    var groupId: Int = 0,
    var maskId: Int = 0,
    var maskEnabled: Boolean = true,
    var maskFile: String? = null,
    var text: String? = null,
    var textSize: Float = 0f,
    var textColor: Int = 0,
    var sticker: Boolean = false,
    var textStyle: TextStyle = TextStyle(),
    /** Fill and the magic wand find their edges on this layer, as your line art. */
    var reference: Boolean = false,
    /** As an animation frame, how many frames it stays on screen. */
    var hold: Int = 1,
    /** Set on a layer that recolors what's under it. Its paint then hides the effect. */
    var adjust: Adjustment? = null,
    /** A 3D layer: it holds strokes in space instead of paint. */
    var sketch: Boolean = false,
)

/**
 * What an adjustment layer does: a filter by its number, its slider values in the filter's order, and
 * a color or curves for the filters that use them. It never changes in place, so undo can keep it.
 */
class Adjustment(
    val kind: Int,
    val values: List<Float> = emptyList(),
    val color: Int = 0xFF000000.toInt(),
    val curves: List<List<List<Float>>> = emptyList(),
) {
    fun with(values: List<Float> = this.values, color: Int = this.color, curves: List<List<List<Float>>> = this.curves) =
        Adjustment(kind, values, color, curves)

    /** The engine's table for its curves, or null when it isn't Curves. */
    fun table(): ByteArray? =
        if (curves.size == CURVE_CHANNELS.size) curvesBytes(curves.map { line -> line.map { it.toFloatArray() } }) else null

    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind)
        .put("values", JSONArray(values.map { it.toDouble() }))
        .put("color", color)
        .put("curves", JSONArray(curves.map { line -> JSONArray(line.map { point -> JSONArray(point.map { it.toDouble() }) }) }))

    companion object {
        fun fromJson(json: JSONObject?): Adjustment? {
            if (json == null || ADJUSTMENT_KINDS.none { it.id == json.optInt("kind") }) return null
            fun numbers(array: JSONArray) = (0 until array.length()).map { array.getDouble(it).toFloat() }
            fun arrays(array: JSONArray) = (0 until array.length()).map { array.getJSONArray(it) }
            return Adjustment(
                json.getInt("kind"),
                json.optJSONArray("values")?.let(::numbers).orEmpty(),
                json.optInt("color", 0xFF000000.toInt()),
                json.optJSONArray("curves")?.let(::arrays).orEmpty().map { line -> arrays(line).map(::numbers) },
            )
        }

        /** A new adjustment of a kind, at its starting values. */
        fun of(kind: FilterKind, color: Int) = Adjustment(
            kind.id, kind.sliders.map { it.start }, color,
            if (kind === CURVES_KIND) CURVE_CHANNELS.map { listOf(listOf(0f, 0f), listOf(1f, 1f)) } else emptyList(),
        )
    }
}

data class LayerGroup(
    val id: Int,
    var name: String,
    var visible: Boolean = true,
    var opacity: Float = 1f,
    var collapsed: Boolean = false,
)

val VIEW_MODES = listOf("Color", "Grayscale", "Two values", "Three values")

/** Ways to look at the artwork, by the engine's number, and what each one is for. */
val VIEW_CHECKS = listOf(
    Triple(0, "Color", ""),
    Triple(5, "Squint", "Only the big shapes stay. If it still reads, the design is strong."),
    Triple(1, "Gray", "Values without color. Most of an image's strength lives here."),
    Triple(2, "2 values", "Light against dark, as in a notan study."),
    Triple(3, "3 values", "Dark, middle, and light: your big value groups."),
    Triple(6, "Value zones", "Eight steps of value, each in its own color, so close values show apart."),
    Triple(7, "Temperature", "Orange leans warm and blue leans cool. Warm light wants cool shadows."),
    Triple(8, "Saturation", "White is strongest. Keep it where you want the eye to land."),
    Triple(4, "Print", "A close guide to CMYK print. Real results depend on the printer and paper."),
)

val GUIDES = listOf("None", "Thirds", "Golden", "Grid", "Isometric", "Views", "Frames")

/**
 * A filter slider and how its value reads: "px" for pixels, "deg" for an angle in radians, "level"
 * for a 0 to 255 tone, "gamma" for a midtone power, "times" for a multiplier shown as a percentage,
 * "dir" for a direction named by where it comes from, "signed" for a push either way, "tones" for
 * shadows, midtones, or highlights, "hue" for a spot on the color wheel, and "%" for a share of the slider's range.
 */
class FilterSlider(val label: String, val low: Float, val high: Float, val start: Float, val unit: String = "%")

/** A filter's label, its engine number, one line on what it does, and its sliders in order. */
class FilterKind(val label: String, val id: Int, val about: String, val sliders: List<FilterSlider>, val usesColor: Boolean = false) {
    /** Where its place on the canvas starts among its sliders, across and then down, or -1 without one. */
    val place = sliders.indexOfFirst { it.label == "Across" }
}

val FILTERS = listOf(
    FilterKind("Blur", 1, "Softens the whole layer.", listOf(FilterSlider("Radius", 0f, 120f, 12f, "px"))),
    FilterKind(
        "Motion blur", 2, "Smears the layer in one direction, as if it moved.",
        listOf(FilterSlider("Distance", 0f, 240f, 40f, "px"), FilterSlider("Angle", 0f, 3.1416f, 0f, "deg")),
    ),
    FilterKind("Sharpen", 3, "Crisps up soft edges.", listOf(FilterSlider("Amount", 0f, 3f, 1f, "times"))),
    FilterKind("Noise", 4, "Adds a fine grain.", listOf(FilterSlider("Amount", 0f, 0.5f, 0.1f))),
    FilterKind(
        "Gradient map", 5, "Recolors the layer: darks to black, midtones to your color, lights to white.",
        listOf(FilterSlider("Amount", 0f, 1f, 1f)), usesColor = true,
    ),
    FilterKind(
        "Levels", 6, "Sets the darkest and lightest points, and how bright the midtones are.",
        listOf(
            FilterSlider("Black point", 0f, 0.5f, 0f, "level"),
            FilterSlider("Midtones", 0.3f, 3f, 1f, "gamma"),
            FilterSlider("White point", 0.5f, 1f, 1f, "level"),
        ),
    ),
    FilterKind(
        "Depth fade", 7, "Washes the layer toward your color, so it sits farther back.",
        listOf(FilterSlider("Amount", 0f, 1f, 0.3f)), usesColor = true,
    ),
    FilterKind(
        "Light", LIGHT_FILTER, "Shades flat shapes as if they were rounded, on a layer of its own clipped to this one.",
        listOf(
            FilterSlider("Light from", 0f, 6.2832f, 2.36f, "dir"),
            FilterSlider("Light height", 0.1f, 1.45f, 0.6f, "deg"),
            FilterSlider("Roundness", 4f, 300f, 60f, "px"),
            FilterSlider("Strength", 0f, 1f, 0.8f),
        ),
    ),
    FilterKind(
        "Color balance", 10, "Pushes the shadows, midtones, or highlights toward a color.",
        listOf(
            FilterSlider("Cyan to red", -1f, 1f, 0f, "signed"),
            FilterSlider("Magenta to green", -1f, 1f, 0f, "signed"),
            FilterSlider("Yellow to blue", -1f, 1f, 0f, "signed"),
            FilterSlider("Tones", 0f, 1f, 0.5f, "tones"),
        ),
    ),
    FilterKind(
        "Recolor", 11, "Swaps one hue in the layer for your color, keeping its light and shade.",
        listOf(
            FilterSlider("Hue to change", 0f, 1f, 0f, "hue"),
            FilterSlider("Range", 0.02f, 0.5f, 0.12f),
            FilterSlider("Amount", 0f, 1f, 1f),
        ),
        usesColor = true,
    ),
    FilterKind(
        "Bloom", 12, "Makes the bright parts glow.",
        listOf(
            FilterSlider("Radius", 2f, 120f, 30f, "px"),
            FilterSlider("Threshold", 0f, 0.95f, 0.6f),
            FilterSlider("Strength", 0f, 2f, 0.8f, "times"),
        ),
    ),
    FilterKind(
        "Halftone", 13, "Turns tones into printed dots.",
        listOf(
            FilterSlider("Dot size", 3f, 40f, 8f, "px"),
            FilterSlider("Angle", 0f, 1.5708f, 0.785f, "deg"),
            FilterSlider("Color", 0f, 1f, 0f),
        ),
    ),
    FilterKind(
        "Chromatic", 14, "Splits red and blue apart toward the edges, as a cheap lens does.",
        listOf(FilterSlider("Amount", 0f, 60f, 8f, "px"), FilterSlider("Falloff", 0.5f, 3f, 1.5f, "gamma")),
    ),
    FilterKind(
        "Glitch", 15, "Slips bands of the layer sideways and splits their colors.",
        listOf(
            FilterSlider("Amount", 0f, 200f, 40f, "px"),
            FilterSlider("Band height", 2f, 120f, 18f, "px"),
            FilterSlider("Bands", 0f, 1f, 0.3f),
        ),
    ),
    FilterKind(
        "Perspective blur", 16, "Streaks toward a point, as when a camera zooms. Drag on the canvas to move it.",
        listOf(
            FilterSlider("Amount", 0f, 300f, 60f, "px"),
            FilterSlider("Across", 0f, 1f, 0.5f),
            FilterSlider("Down", 0f, 1f, 0.5f),
        ),
    ),
    FilterKind(
        "Lamp", 17, "Places a light in your color on the canvas. Drag on the canvas to move it.",
        listOf(
            FilterSlider("Across", 0f, 1f, 0.35f), FilterSlider("Down", 0f, 1f, 0.3f),
            FilterSlider("Radius", 0.05f, 1.2f, 0.45f), FilterSlider("Brightness", 0f, 2f, 1f, "times"),
            FilterSlider("Height", 0.05f, 1.5f, 0.5f), FilterSlider("Roundness", 4f, 300f, 80f, "px"),
            FilterSlider("Darkness around it", 0f, 1f, 0.7f),
        ),
        usesColor = true,
    ),
    FilterKind(
        "Rim light", 18, "Lights the edges that face the light with your color, to lift a figure off its background.",
        listOf(
            FilterSlider("Light from", 0f, 6.2832f, 2.36f, "dir"), FilterSlider("Width", 2f, 160f, 36f, "px"),
            FilterSlider("Strength", 0f, 2f, 1f, "times"), FilterSlider("Softness", 0f, 1f, 0.4f),
        ),
        usesColor = true,
    ),
    FilterKind(
        "Light rays", 19, "The bright parts stream away from a point. Drag on the canvas to move it.",
        listOf(
            FilterSlider("Across", 0f, 1f, 0.5f), FilterSlider("Down", 0f, 1f, 0.1f),
            FilterSlider("Length", 0.05f, 1f, 0.6f), FilterSlider("Strength", 0f, 2f, 1.3f, "times"),
            FilterSlider("Threshold", 0f, 0.95f, 0.5f),
        ),
        usesColor = true,
    ),
    FilterKind(
        "Cast shadow", 20, "Drops the layer's shape behind it, away from the light.",
        listOf(
            FilterSlider("Light from", 0f, 6.2832f, 2.36f, "dir"), FilterSlider("Length", 0f, 400f, 60f, "px"),
            FilterSlider("Softness", 0f, 160f, 24f, "px"), FilterSlider("Strength", 0f, 1f, 0.6f),
        ),
        usesColor = true,
    ),
    FilterKind(
        "Time of day", 21, "Relights a scene from sunrise to night, with haze that thickens toward the top.",
        listOf(FilterSlider("Hour", 0f, 1f, 0.5f, "hour"), FilterSlider("Haze", 0f, 1f, 0.15f), FilterSlider("Strength", 0f, 1f, 1f)),
    ),
    FilterKind(
        "Paper", 22, "Sets the layer on lit paper or canvas.",
        listOf(
            FilterSlider("Surface", 0f, 3f, 1f, "paper"), FilterSlider("Grain size", 0.5f, 4f, 1.5f, "times"),
            FilterSlider("Depth", 0f, 1f, 0.5f), FilterSlider("Light from", 0f, 6.2832f, 2.36f, "dir"),
        ),
    ),
    FilterKind(
        "Impasto", 23, "Gives brush marks thickness, so they catch the light like oil paint.",
        listOf(
            FilterSlider("Thickness", 0f, 3f, 1f, "times"), FilterSlider("Ridge width", 0.5f, 8f, 2f, "gamma"),
            FilterSlider("Light from", 0f, 6.2832f, 2.36f, "dir"), FilterSlider("Gloss", 0f, 1f, 0.35f),
        ),
    ),
    FilterKind(
        "Watercolor", 24, "Pools pigment at the edges and settles it into the paper.",
        listOf(
            FilterSlider("Edge width", 2f, 80f, 18f, "px"), FilterSlider("Edge darkness", 0f, 1f, 0.6f),
            FilterSlider("Granulation", 0f, 1f, 0.4f), FilterSlider("Wander", 0f, 80f, 14f, "px"),
        ),
    ),
)

/** A layer a work setup adds: its name, blend, opacity, and whether it clips to the one below. */
class SetupLayer(val name: String, val blend: Int = 0, val opacity: Float = 1f, val clip: Boolean = false)

/** Layers for a character, from the bottom up. */
val CHARACTER_LAYERS = listOf(
    SetupLayer("Flat colors"), SetupLayer("Shadows", BLEND_MODES.indexOf("Multiply"), 0.7f, true),
    SetupLayer("Lights", BLEND_MODES.indexOf("Soft light"), 0.9f, true), SetupLayer("Line art"), SetupLayer("Sketch", opacity = 0.4f),
)

/** Layers for a place, from the far sky to what's near. */
val ENVIRONMENT_LAYERS = listOf(
    SetupLayer("Sky"), SetupLayer("Far"), SetupLayer("Middle"), SetupLayer("Near"),
    SetupLayer("Glow", BLEND_MODES.indexOf("Screen"), 0.8f), SetupLayer("Sketch", opacity = 0.4f),
)

/** The filter panel's tabs, each with its filters by number. */
val FILTER_GROUPS = listOf(
    "Color" to listOf(9, 6, 10, 11, 5),
    "Light" to listOf(17, 18, 20, 8, 19, 12, 21, 7),
    "Texture" to listOf(22, 23, 24, 4, 13),
    "Focus" to listOf(1, 2, 16, 3, 14, 15),
)

/** How many slider values the engine takes for a filter. */
const val FILTER_VALUES = 8

/** Curves has no sliders: you shape it by dragging points on its line. */
val CURVES_KIND = FilterKind(
    "Curves", 9, "Drag the line up to brighten, down to darken. Tap it to add a point; drag a point off to remove it.", emptyList(),
)

/** Hue and saturation as a layer. On a layer's own paint, the Adjust panel does this. */
val HUE_KIND = FilterKind(
    "Hue", 25, "Turns, strengthens, or lightens every color.",
    listOf(
        FilterSlider("Hue", -0.5f, 0.5f, 0f, "hue"), FilterSlider("Saturation", 0f, 2f, 1f, "times"),
        FilterSlider("Brightness", -0.5f, 0.5f, 0f, "signed"),
    ),
)

/** The filters that can be a layer of their own: the ones that change color a pixel at a time. */
val ADJUSTMENT_KINDS: List<FilterKind> =
    listOf(HUE_KIND, CURVES_KIND) + listOf(6, 10, 11, 5, 7, 21).map { id -> FILTERS.first { it.id == id } }

/** The curve channels, in the order the editor offers them. */
val CURVE_CHANNELS = listOf("Value", "Red", "Green", "Blue")

/** A straight curve: two points, x then y, from 0 to 1. */
fun straightCurve() = mutableListOf(floatArrayOf(0f, 0f), floatArrayOf(1f, 1f))

/**
 * The curve through [points] at 256 steps, from 0 to 255. It's smooth and never overshoots
 * between points, so a curve that rises keeps rising (Fritsch-Carlson monotone cubic).
 */
fun curveTable(points: List<FloatArray>): IntArray {
    val sorted = points.sortedBy { it[0] }
    val x = sorted.map { it[0] }
    val y = sorted.map { it[1] }
    val n = x.size
    if (n < 2) return IntArray(256) { it }
    val secant = FloatArray(n - 1) { (y[it + 1] - y[it]) / kotlin.math.max(x[it + 1] - x[it], 1e-6f) }
    val tangent = FloatArray(n) { i ->
        when (i) {
            0 -> secant[0]
            n - 1 -> secant[n - 2]
            else -> if (secant[i - 1] * secant[i] <= 0f) 0f else (secant[i - 1] + secant[i]) / 2f
        }
    }
    for (i in 0 until n - 1) {
        if (secant[i] == 0f) {
            tangent[i] = 0f
            tangent[i + 1] = 0f
            continue
        }
        val a = tangent[i] / secant[i]
        val b = tangent[i + 1] / secant[i]
        val length = a * a + b * b
        if (length > 9f) {
            val scale = 3f / kotlin.math.sqrt(length)
            tangent[i] = scale * a * secant[i]
            tangent[i + 1] = scale * b * secant[i]
        }
    }
    return IntArray(256) { step ->
        val at = step / 255f
        val value = when {
            at <= x[0] -> y[0]
            at >= x[n - 1] -> y[n - 1]
            else -> {
                var i = 0
                while (at > x[i + 1]) i++
                val h = x[i + 1] - x[i]
                val t = (at - x[i]) / h
                val t2 = t * t
                val t3 = t2 * t
                (2 * t3 - 3 * t2 + 1) * y[i] + (t3 - 2 * t2 + t) * h * tangent[i] +
                    (-2 * t3 + 3 * t2) * y[i + 1] + (t3 - t2) * h * tangent[i + 1]
            }
        }
        (value.coerceIn(0f, 1f) * 255f).roundToIntSafe()
    }
}

private fun Float.roundToIntSafe() = kotlin.math.round(this).toInt()

/** The engine's table for four curves (value, red, green, blue): red, green, blue, then value, per step. */
fun curvesBytes(curves: List<List<FloatArray>>): ByteArray {
    val tables = curves.map(::curveTable)
    return ByteArray(256 * 4) { index ->
        val step = index / 4
        when (index % 4) {
            0 -> tables[1][step]
            1 -> tables[2][step]
            2 -> tables[3][step]
            else -> tables[0][step]
        }.toByte()
    }
}

/** The light filter, whose sliders the engine reads in its own order. */
const val LIGHT_FILTER = 8

/** Where light comes from, by eighths of a turn counterclockwise from the right. */
val LIGHT_DIRECTIONS = listOf("right", "upper right", "top", "upper left", "left", "lower left", "bottom", "lower right")

/** The time of day filter's hours, from one end of its slider to the other. */
val DAY_HOURS = listOf("sunrise", "morning", "noon", "golden hour", "sunset", "dusk", "night")

/** The engine's values for a filter: the light filter wants roundness, height, strength, then direction. */
fun engineFilterValues(kind: FilterKind, values: FloatArray): FloatArray =
    if (kind.id == LIGHT_FILTER) floatArrayOf(values[2], values[1], values[3], values[0], 0f, 0f, 0f, 0f) else values.copyOf(FILTER_VALUES)

/** How a filter slider's value reads beside it. */
fun filterValueText(slider: FilterSlider, value: Float): String = when (slider.unit) {
    "px" -> "${Math.round(value)} px"
    "deg" -> "${Math.round(Math.toDegrees(value.toDouble()))}°"
    "level" -> "${Math.round(value * 255)}"
    "gamma" -> String.format(java.util.Locale.US, "%.2f", value)
    "times" -> "${Math.round(value * 100)}%"
    "signed" -> (if (value > 0.005f) "+" else "") + "${Math.round(value * 100)}"
    "tones" -> if (value < 0.34f) "shadows" else if (value > 0.66f) "highlights" else "midtones"
    "hue" -> "${Math.round(value * 360)}°"
    "hour" -> DAY_HOURS[Math.round(value * (DAY_HOURS.size - 1))]
    "paper" -> PAPERS[Math.round(value) + 1]
    "dir" -> LIGHT_DIRECTIONS[Math.floorMod(Math.round(value / (Math.PI / 4)).toInt(), 8)]
    else -> "${Math.round((value - slider.low) / (slider.high - slider.low) * 100)}%"
}

val LIQUIFY_TOOLS = listOf("Push", "Grow", "Shrink", "Restore")

class ToolSettings(var diameter: Float, var opacity: Float = 1f, var stabilizer: Float = 0f)

fun findArtworks(artworks: List<ArtworkInfo>, query: String) =
    artworks.filter { it.name.contains(query.trim(), ignoreCase = true) }

/** A sketchbook. [cover] is the artwork on its cover, or empty for the latest. */
data class Project(val id: String, var name: String, var color: Int = 0, val cover: String = "")

enum class Light(val label: String, val degrees: Int) {
    OFF("Off", 0),
    LEFT("Left", 180),
    TOP("Top", 270),
    RIGHT("Right", 0),
    BOTTOM("Bottom", 90),
}

data class ArtworkInfo(
    val id: String,
    val name: String,
    val projectId: String,
    val updated: Long,
    val variationOf: String = "",
    val width: Int = DEFAULT_CANVAS_WIDTH,
    val height: Int = DEFAULT_CANVAS_HEIGHT,
    val layers: Int = 0,
)

/** Every button that can live on a bar, by key. */
val BAR_KEYS = listOf(
    "projects", "more", "references", "view", "tools", "brushes", "eraser", "layers",
    "create", "study", "artwork", "export", "settings", "quick",
)

/** The bar the companion holds, the one with the color, and the one that opens under More. */
val DEFAULT_BARS = listOf(
    listOf("projects", "more", "references", "view", "tools"),
    listOf("brushes", "eraser", "layers"),
    listOf("create", "study", "artwork", "export", "settings", "quick"),
)

/**
 * Drawing Assist: once a stroke has moved [decide] away from where it began, it picks the guide
 * direction closest to its heading and stays on that line. Directions are in radians; a line
 * runs both ways, so 0 covers left and right alike. Returns the angle to keep, or null to draw freely.
 */
fun assistAngle(directions: FloatArray, dx: Float, dy: Float): Float? {
    if (directions.isEmpty()) return null
    val heading = kotlin.math.atan2(dy, dx)
    fun apart(angle: Float): Float {
        val turn = ((heading - angle) % PI_F + PI_F) % PI_F
        return kotlin.math.min(turn, PI_F - turn)
    }
    return directions.minByOrNull(::apart)
}

private const val PI_F = Math.PI.toFloat()

/** Every shortcut the QuickMenu can hold, by key. */
val QUICK_ACTIONS = listOf("undo", "redo", "brush", "eraser", "layer", "merge", "flip", "fit", "hide", "select", "opacity")

/** The QuickMenu's six slots until you choose your own. */
val DEFAULT_QUICK = listOf("undo", "redo", "eraser", "layer", "flip", "opacity")

/** Reads the saved slots, keeping six known shortcuts. */
fun readQuickMenu(saved: String?): List<String> {
    val keys = saved?.split(',')?.filter { it in QUICK_ACTIONS }.orEmpty()
    return if (keys.size == DEFAULT_QUICK.size) keys else DEFAULT_QUICK
}

const val MORE_BAR = 2

/** Reads saved bars, written as keys with commas between them and bars between bars, keeping every button once and no bar empty. */
fun readBars(saved: String?): List<List<String>> {
    val bars = saved?.split('|')?.map { bar -> bar.split(',').filter { it in BAR_KEYS } } ?: return DEFAULT_BARS
    if (bars.size != DEFAULT_BARS.size || bars.any { it.isEmpty() }) return DEFAULT_BARS
    val seen = HashSet<String>()
    val clean = bars.map { bar -> bar.filter(seen::add) }.map { it.toMutableList() }
    // A button added in an update lands where it starts out.
    BAR_KEYS.filter { it !in seen }.forEach { key -> clean[DEFAULT_BARS.indexOfFirst { key in it }].add(key) }
    if (clean.any { it.isEmpty() } || "more" in clean[MORE_BAR]) return DEFAULT_BARS
    return clean
}

fun writeBars(bars: List<List<String>>) = bars.joinToString("|") { it.joinToString(",") }

/**
 * Moves a button to another place, or returns null when that would leave its bar empty or put
 * More inside the bar it opens.
 */
fun moveBarItem(bars: List<List<String>>, key: String, toBar: Int, index: Int): List<List<String>>? {
    val from = bars.indexOfFirst { key in it }
    if (from < 0 || toBar !in bars.indices) return null
    if (from != toBar && bars[from].size == 1) return null
    if (key == "more" && toBar == MORE_BAR) return null
    val moved = bars.map { bar -> bar.filter { it != key }.toMutableList() }
    moved[toBar].add(index.coerceIn(0, moved[toBar].size), key)
    return moved
}

/** A row of the layer list as shown, top first: a group's header, or a layer and the group it's in. */
sealed class ShownRow {
    data class Header(val group: Int, val collapsed: Boolean) : ShownRow()
    data class Layer(val id: Int, val group: Int) : ShownRow()
}

/**
 * Where a dragged layer lands. [rows] are the rows shown without it, top first, and [slot] is how
 * many of them end up above it. Dropped just under an open group's header or between two of its
 * layers, it joins that group; anywhere else it's on its own. Returns the new order, bottom first,
 * and the group it's in, 0 for none.
 */
fun dropLayer(order: List<Int>, groups: Map<Int, Int>, layerId: Int, rows: List<ShownRow>, slot: Int): Pair<List<Int>, Int> {
    val topFirst = order.asReversed().filter { it != layerId }.toMutableList()
    val above = rows.getOrNull(slot - 1)
    val below = rows.getOrNull(slot)
    val group = when {
        above is ShownRow.Header && !above.collapsed -> above.group
        above is ShownRow.Layer && above.group != 0 && below is ShownRow.Layer && below.group == above.group -> above.group
        else -> 0
    }
    val members = { id: Int -> topFirst.indices.filter { groups[topFirst[it]] == id } }
    val at = when (above) {
        null -> 0
        is ShownRow.Header -> if (above.collapsed) (members(above.group).maxOrNull() ?: -1) + 1 else members(above.group).minOrNull() ?: topFirst.size
        is ShownRow.Layer -> topFirst.indexOf(above.id) + 1
    }
    topFirst.add(at.coerceIn(0, topFirst.size), layerId)
    return topFirst.asReversed() to group
}

/** How much speed dynamics can thin a stroke at full speed, as a share of its pressure. */
const val SPEED_MOST = 0.85f

/**
 * What a brush feels from the pen: the [raw] pressure through the brush's [curve] (a 256-step
 * table, or straight when null), then lightened by [speed] from 0 to 1 as far as [dynamics] says.
 */
fun feltPressure(raw: Float, curve: IntArray?, dynamics: Float, speed: Float): Float {
    val clamped = raw.coerceIn(0f, 1f)
    val curved = if (curve == null) clamped else curve[(clamped * 255f).roundToIntSafe()] / 255f
    return curved * (1f - dynamics * speed * SPEED_MOST)
}

/** A pressure curve that feels like the old soft-to-firm setting [gamma]. */
fun gammaCurve(gamma: Float): MutableList<FloatArray> =
    (0..4).map { val x = it / 4f; floatArrayOf(x, x.pow(gamma)) }.toMutableList()

/** A curve's points as "x,y;x,y", for saving. */
fun curveText(points: List<FloatArray>) = points.joinToString(";") { "${it[0]},${it[1]}" }

fun curveFromText(text: String?): MutableList<FloatArray>? = text?.split(";")?.mapNotNull { pair ->
    pair.split(",").takeIf { it.size == 2 }?.let { (x, y) -> floatArrayOf(x.toFloatOrNull() ?: return@mapNotNull null, y.toFloatOrNull() ?: return@mapNotNull null) }
}?.takeIf { it.size >= 2 }?.toMutableList()

/** Shapes any brush can paint with instead of its own tip. "Own" keeps the brush's tip. */
val BRUSH_SHAPES = listOf("Own", "Round", "Square", "Flat", "Oval", "Triangle", "Star", "Leaf", "Bristles")

/**
 * A brush tip, [BRUSH_TIP_SIZE] on each side, in one of [BRUSH_SHAPES]. [softness] from 0 to 1
 * blurs its edge, so soft brushes stay soft in any shape. The engine reads 0.42 of the tip's width
 * from its middle as the brush's radius, so shapes reach about that far. Its edge is clean; the
 * engine tears it when the brush is rough.
 */
fun shapeTip(shape: String, softness: Float): ByteArray {
    val size = BRUSH_TIP_SIZE
    val edge = 0.04f + softness.coerceIn(0f, 1f) * 0.45f
    return ByteArray(size * size) { index ->
        val x = ((index % size) + 0.5f - size / 2f) / (0.42f * size)
        val y = ((index / size) + 0.5f - size / 2f) / (0.42f * size)
        val coverage = ((edge - shapeDistance(shape, x, y)) / (2f * edge)).coerceIn(0f, 1f)
        (coverage * coverage * (3f - 2f * coverage) * 255f).toInt().toByte()
    }
}

/** A tip turned a quarter, so one that follows the stroke paints with its wide side. */
private fun turnedTip(tip: ByteArray) = ByteArray(tip.size) { tip[it % BRUSH_TIP_SIZE * BRUSH_TIP_SIZE + it / BRUSH_TIP_SIZE] }

/** A number from 0 to 1 for a point, the same here and in web/tips.js. */
private fun tipHash(x: Int, y: Int, seed: Int): Float {
    var h = x * 374761393 + y * 668265263 + seed * 974634777
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

/** How far a point is outside a shape, negative inside, where 1 is the brush's radius. */
private fun shapeDistance(shape: String, x: Float, y: Float): Float {
    val ax = kotlin.math.abs(x)
    val ay = kotlin.math.abs(y)
    return when (shape) {
        "Square" -> max(ax, ay) - 0.82f
        "Flat" -> max(ax - 1f, ay - 0.2f)
        "Oval" -> (kotlin.math.hypot(x, y * 2f) - 1f) * 0.5f
        "Triangle" -> {
            // Points up; the engine's rows run down, so up is negative y.
            val k = kotlin.math.sqrt(3f)
            // Its corners are a little round, so they drag a clean edge.
            kotlin.math.ln(kotlin.math.exp(9f * (ax * k / 2f + y / 2f)) + kotlin.math.exp(-9f * y)) / 9f - 0.5f
        }
        "Star" -> {
            val turn = kotlin.math.atan2(y, x) + (Math.PI / 2).toFloat()
            val spoke = (2 * Math.PI / 5).toFloat()
            val within = kotlin.math.abs(((turn % spoke) + spoke) % spoke - spoke / 2f) / (spoke / 2f)
            (kotlin.math.hypot(x, y) - (0.42f + 0.58f * within * within)) * 0.6f
        }
        "Leaf" -> max(kotlin.math.hypot(x, y - 0.75f), kotlin.math.hypot(x, y + 0.75f)) - 1.25f
        "Bristles" -> BRISTLES.minOf { (bx, by, r) -> kotlin.math.hypot(y - bx, x - by) - r }
        else -> kotlin.math.hypot(x, y) - 1f
    }
}

/** Where the bristles of the bristle shape sit, and how thick each is: three uneven rows, across a stroke to the side. */
private val BRISTLES = List(27) {
    val row = it % 3 - 1
    val along = (it / 3 - 4) / 4.4f
    Triple(
        along + row * 0.07f + (tipHash(it, 0, 4) - 0.5f) * 0.12f,
        row * 0.24f * (1f - along * along * 0.5f) + (tipHash(it, 1, 4) - 0.5f) * 0.1f,
        0.03f + tipHash(it, 2, 4) * 0.06f,
    )
}
