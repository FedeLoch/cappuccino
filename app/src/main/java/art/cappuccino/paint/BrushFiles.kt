package art.cappuccino.paint

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.zip.ZipInputStream

/** What a Cappuccino brush file says it is. */
const val BRUSH_FORMAT = "cappuccino-brush"
const val BRUSH_EXTENSION = "cappbrush"

/** A brush as a small JSON file you can share: its settings, and its tip and surface when it has them. */
fun brushJson(kind: BrushKind): String = JSONObject()
    .put("format", BRUSH_FORMAT)
    .put("version", 1)
    .put("label", kind.label)
    .put("minScale", kind.minScale.toDouble())
    .put("spacing", kind.spacing.toDouble())
    .put("flow", kind.flow.toDouble())
    .put("pressureFlow", kind.pressureFlow.toDouble())
    .put("hardness", kind.hardness.toDouble())
    .put("grain", kind.grain.toDouble())
    .put("size", kind.defaultSize.toDouble())
    .put("scatter", kind.scatter.toDouble())
    .put("sizeJitter", kind.sizeJitter.toDouble())
    .put("angleJitter", kind.angleJitter.toDouble())
    .put("shadeJitter", kind.shadeJitter.toDouble())
    .put("hueJitter", kind.hueJitter.toDouble())
    .put("strokeJitter", kind.strokeJitter.toDouble())
    .put("followStroke", kind.followStroke)
    .put("taper", kind.taper.toDouble())
    .put("wet", kind.surface.wet.toDouble())
    .put("paper", kind.surface.paper)
    .put("paperDepth", kind.surface.depth.toDouble())
    .put("paperScale", kind.surface.scale.toDouble())
    .put("rough", kind.surface.rough.toDouble())
    .apply { kind.tip?.let { put("tip", Base64.getEncoder().encodeToString(it)) } }
    .apply { kind.ownPaper?.let { put("ownPaper", Base64.getEncoder().encodeToString(it)) } }
    .toString()

/** Reads a brush file as a brush of your own with [id], or null when it isn't one. */
fun brushFromJson(text: String, id: String): BrushKind? = runCatching {
    val item = JSONObject(text)
    if (item.optString("format") != BRUSH_FORMAT) return null
    fun number(name: String, fallback: Double = 0.0) = item.optDouble(name, fallback).toFloat()
    fun bytes(name: String, size: Int) = item.optString(name).takeIf { it.isNotEmpty() }?.let { Base64.getDecoder().decode(it) }?.takeIf { it.size == size }
    val ownPaper = bytes("ownPaper", OWN_PAPER_SIZE * OWN_PAPER_SIZE)
    BrushKind(
        id, item.optString("label", "Brush"),
        number("minScale", 0.3), number("spacing", 0.1).coerceAtLeast(0.02f), number("flow", 1.0),
        number("pressureFlow"), number("hardness", 1.0), number("grain"), number("size", 40.0),
        tip = bytes("tip", BRUSH_TIP_SIZE * BRUSH_TIP_SIZE),
        custom = true,
        scatter = number("scatter"), sizeJitter = number("sizeJitter"), angleJitter = number("angleJitter"),
        shadeJitter = number("shadeJitter"), hueJitter = number("hueJitter"), strokeJitter = number("strokeJitter"),
        followStroke = item.optBoolean("followStroke"), taper = number("taper"),
        surface = BrushSurface(
            number("wet"), item.optInt("paper").coerceIn(0, if (ownPaper != null) OWN_PAPER else PAPERS.lastIndex),
            number("paperDepth", 0.8), number("paperScale", 1.0), number("rough"),
        ),
        ownPaper = ownPaper,
    )
}.getOrNull()

/** One brush found inside a Procreate file: its shape image, and whether it has a grain. */
class ProcreateBrush(val folder: String, val shape: ByteArray, val hasGrain: Boolean)

/**
 * The brushes in a Procreate .brush or .brushset file, which are zip files with a Shape.png for each
 * brush (white paints, black stays clear). Their other settings live in a format we don't read, so
 * they come in with plain settings around their shape.
 */
fun procreateBrushes(bytes: ByteArray): List<ProcreateBrush> {
    val shapes = LinkedHashMap<String, ByteArray>()
    val grains = HashSet<String>()
    runCatching {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                val folder = name.substringBeforeLast('/', "")
                when (name.substringAfterLast('/').lowercase()) {
                    "shape.png" -> shapes[folder] = zip.readBytes()
                    "grain.png" -> grains.add(folder)
                }
            }
        }
    }
    return shapes.map { (folder, shape) -> ProcreateBrush(folder, shape, folder in grains) }
}

/** A Procreate brush's shape, already a tip, as a brush of your own. */
fun procreateBrush(id: String, label: String, tip: ByteArray, hasGrain: Boolean) = BrushKind(
    id, label, 0.3f, 0.1f, 1f, 0.3f, 1f, if (hasGrain) 0.5f else 0f, 40f,
    tip = tip, custom = true,
)
