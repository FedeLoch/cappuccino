package art.cappuccino.paint

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.InflaterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

class ArtworkDocument(
    val id: String,
    var name: String,
    var projectId: String,
    var activeLayer: Int,
    var nextLayerId: Int,
    val layers: MutableList<LayerInfo>,
    var perspective: List<Float> = emptyList(),
    var references: List<ReferenceState> = emptyList(),
    val width: Int = DEFAULT_CANVAS_WIDTH,
    val height: Int = DEFAULT_CANVAS_HEIGHT,
    val groups: MutableList<LayerGroup> = mutableListOf(),
    var nextGroupId: Int = 1,
    var light: Light = Light.OFF,
    var figure: List<Float> = emptyList(),
    var symmetry: Int = 0,
    var symmetryCenter: List<Float> = emptyList(),
    var variationOf: String = "",
    var journalSequence: Int = 0,
    /** Saved tiles for each engine layer. A layer without an entry still uses its old file. */
    @Volatile var tiles: Map<Int, Map<Int, TileRef>> = emptyMap(),
    /** The reference boards this artwork follows. Empty means all of them. */
    var followedBoards: List<String> = emptyList(),
    /** Every layer is a frame of an animation, played at [fps] frames a second. */
    var animation: Boolean = false,
    var fps: Int = DEFAULT_FPS,
    var playMode: PlayMode = PlayMode.LOOP,
    /** Set for a book cover: its trim, bleed, and spine, for guides and print-ready files. */
    var print: PrintSetup? = null,
    /** The figure guide's body joints and face points, in canvas pixels. Empty when not placed. */
    var body: List<Float> = emptyList(),
    var face: List<Float> = emptyList(),
    /** What you marked to fix, in the order you marked it. */
    var corrections: List<Correction> = emptyList(),
    /** What each 3D layer holds, as text, by the layer's id, and how they're all turned: yaw and pitch. */
    val sketches: Map<Int, String> = emptyMap(),
    @Volatile var sketchView: List<Float> = emptyList(),
) {
    val thumbnailHeight get() = ArtworkStore.thumbnailHeight(width, height)
}

/** Layer pixels that are read one at a time while saving, for artworks too big to hold at once. */
class RegionsOnDemand(private val ids: List<Int>, private val read: (Int) -> LayerRegion) : AbstractMap<Int, LayerRegion>() {
    override val entries: Set<Map.Entry<Int, LayerRegion>> = object : AbstractSet<Map.Entry<Int, LayerRegion>>() {
        override val size get() = ids.size
        override fun iterator() = ids.asSequence().map { id -> java.util.AbstractMap.SimpleImmutableEntry(id, read(id)) }.iterator()
    }
}

class ArtworkSnapshot(
    val layers: List<LayerInfo>,
    val activeLayer: Int,
    val nextLayerId: Int,
    val pixels: Map<Int, LayerRegion>,
    val thumbnail: ByteBuffer,
    val groups: List<LayerGroup> = emptyList(),
    val nextGroupId: Int = 1,
    val preview: ByteBuffer? = null,
    val journalSequence: Int = 0,
    /** The saved strokes of each 3D layer, by the layer's id. */
    val sketches: Map<Int, ByteArray> = emptyMap(),
)

/**
 * Keeps artwork on app storage. Saves write new files first and swap the manifest last, and
 * the previous manifest is kept, so a crash during a save leaves the last good version.
 */
class ArtworkStore(context: Context) {
    private val root = context.filesDir
    private val resolver = context.contentResolver
    private val artworks = File(root, "artworks").apply { mkdirs() }
    private val references = File(root, "references").apply { mkdirs() }
    private val projectsFile = File(root, "projects.json")
    private val palettesFile = File(root, "palettes.json")

    private fun artworkDir(id: String) = File(artworks, id)

    fun thumbnail(id: String) = File(artworkDir(id), THUMBNAIL)

    fun snapshot(id: String): ArtSnapshot? = readSnapshot(File(artworkDir(id), SNAPSHOT))

    private fun readSnapshot(file: File): ArtSnapshot? {
        if (!file.exists()) return null
        return runCatching {
            val item = JSONObject(file.readText())
            ArtSnapshot(
                item.getLong("time"), item.getDouble("contrast").toFloat(),
                item.getDouble("coverage").toFloat(), item.getDouble("colored").toFloat(),
            )
        }.getOrNull()
    }

    /** Where an artwork stood the first time the companion looked at it. */
    fun firstSnapshot(id: String): ArtSnapshot? = readSnapshot(File(artworkDir(id), FIRST_SNAPSHOT))

    fun saveFirstSnapshot(id: String, snapshot: ArtSnapshot) {
        val file = File(artworkDir(id), FIRST_SNAPSHOT)
        if (!file.exists()) writeSnapshot(file, snapshot)
    }

    fun saveSnapshot(id: String, snapshot: ArtSnapshot) = writeSnapshot(File(artworkDir(id), SNAPSHOT), snapshot)

    private fun writeSnapshot(file: File, snapshot: ArtSnapshot) {
        file.writeText(
            JSONObject()
                .put("time", snapshot.time)
                .put("contrast", snapshot.contrast.toDouble())
                .put("coverage", snapshot.coverage.toDouble())
                .put("colored", snapshot.colored.toDouble())
                .toString(),
        )
    }

    fun journal(id: String) = StrokeJournal(artworkDir(id))

    fun palettes(): List<Palette> = readPalettes(palettesFile)

    private fun readPalettes(file: File): List<Palette> {
        if (!file.exists()) return emptyList()
        val array = JSONArray(file.readText())
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val colors = item.getJSONArray("colors")
            Palette(
                item.getString("id"),
                item.getString("name"),
                (0 until colors.length()).map { colors.getInt(it) },
            )
        }
    }

    private fun writePalettes(palettes: List<Palette>) {
        val array = JSONArray()
        palettes.forEach { palette ->
            array.put(
                JSONObject()
                    .put("id", palette.id)
                    .put("name", palette.name)
                    .put("colors", JSONArray(palette.colors)),
            )
        }
        writeAtomically(palettesFile, array.toString().toByteArray())
    }

    fun addPalette(name: String, colors: List<Int>) {
        writePalettes(listOf(Palette(UUID.randomUUID().toString(), name, colors)) + palettes())
    }

    fun deletePalette(id: String) = writePalettes(palettes().filter { it.id != id })

    fun projects(): List<Project> = readProjects(projectsFile)

    private fun readProjects(file: File): List<Project> {
        if (!file.exists()) return emptyList()
        val array = JSONArray(file.readText())
        return (0 until array.length()).map {
            val item = array.getJSONObject(it)
            Project(item.getString("id"), item.getString("name"), item.optInt("color"), item.optString("cover"))
        }
    }

    private fun writeProjects(projects: List<Project>) {
        val array = JSONArray()
        projects.forEach {
            array.put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("cover", it.cover))
        }
        writeAtomically(projectsFile, array.toString().toByteArray())
    }

    fun createProject(name: String, color: Int = projects().size % SKETCHBOOK_COLORS.size): Project {
        val existing = projects()
        val project = Project(UUID.randomUUID().toString(), name, color)
        writeProjects(existing + project)
        return project
    }

    fun renameProject(id: String, name: String) {
        writeProjects(projects().map { if (it.id == id) it.copy(name = name) else it })
    }

    fun recolorProject(id: String, color: Int) {
        writeProjects(projects().map { if (it.id == id) it.copy(color = color) else it })
    }

    /** Puts one of its artworks on a sketchbook's cover. Until then it's the latest. */
    fun chooseCover(id: String, artwork: String) {
        writeProjects(projects().map { if (it.id == id) it.copy(cover = artwork) else it })
    }

    private val brushesFile = File(root, "brushes.json")

    fun customBrushes(): List<BrushKind> = readBrushes(root)

    /** The brushes in [folder], this app's or one unpacked from a backup. */
    private fun readBrushes(folder: File): List<BrushKind> {
        val list = File(folder, brushesFile.name)
        if (!list.exists()) return emptyList()
        val array = JSONArray(list.readText())
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val id = item.getString("id")
            val ownPaper = File(folder, "brush-$id.paper").takeIf { it.exists() }?.readBytes()
            BrushKind(
                id,
                item.getString("label"),
                item.getDouble("minScale").toFloat(),
                item.getDouble("spacing").toFloat(),
                item.getDouble("flow").toFloat(),
                item.getDouble("pressureFlow").toFloat(),
                item.getDouble("hardness").toFloat(),
                item.getDouble("grain").toFloat(),
                item.getDouble("size").toFloat(),
                tip = File(folder, "brush-$id.tip").takeIf { it.exists() }?.readBytes(),
                custom = true,
                scatter = item.optDouble("scatter", 0.0).toFloat(),
                sizeJitter = item.optDouble("sizeJitter", 0.0).toFloat(),
                angleJitter = item.optDouble("angleJitter", 0.0).toFloat(),
                shadeJitter = item.optDouble("shadeJitter", 0.0).toFloat(),
                hueJitter = item.optDouble("hueJitter", 0.0).toFloat(),
                strokeJitter = item.optDouble("strokeJitter", 0.0).toFloat(),
                surface = BrushSurface(
                    item.optDouble("wet", 0.0).toFloat(), item.optInt("paper").coerceIn(0, if (ownPaper != null) OWN_PAPER else PAPERS.lastIndex), item.optDouble("paperDepth", 0.8).toFloat(),
                    item.optDouble("paperScale", 1.0).toFloat(), item.optDouble("rough", 0.0).toFloat(),
                ),
                followStroke = item.optBoolean("followStroke"),
                taper = item.optDouble("taper", 0.0).toFloat(),
                ownPaper = ownPaper,
            )
        }
    }

    fun saveBrush(brush: BrushKind) {
        val all = customBrushes().filter { it.id != brush.id } + brush
        val array = JSONArray()
        all.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("label", it.label)
                    .put("minScale", it.minScale.toDouble())
                    .put("spacing", it.spacing.toDouble())
                    .put("flow", it.flow.toDouble())
                    .put("pressureFlow", it.pressureFlow.toDouble())
                    .put("hardness", it.hardness.toDouble())
                    .put("grain", it.grain.toDouble())
                    .put("size", it.defaultSize.toDouble())
                    .put("scatter", it.scatter.toDouble())
                    .put("sizeJitter", it.sizeJitter.toDouble())
                    .put("angleJitter", it.angleJitter.toDouble())
                    .put("shadeJitter", it.shadeJitter.toDouble())
                    .put("hueJitter", it.hueJitter.toDouble())
                    .put("strokeJitter", it.strokeJitter.toDouble())
                    .put("wet", it.surface.wet.toDouble())
                    .put("paper", it.surface.paper)
                    .put("paperDepth", it.surface.depth.toDouble())
                    .put("paperScale", it.surface.scale.toDouble())
                    .put("rough", it.surface.rough.toDouble())
                    .put("followStroke", it.followStroke)
                    .put("taper", it.taper.toDouble()),
            )
        }
        writeAtomically(brushesFile, array.toString().toByteArray())
        brush.tip?.let { File(root, "brush-${brush.id}.tip").writeBytes(it) }
        brush.ownPaper?.let { File(root, "brush-${brush.id}.paper").writeBytes(it) }
    }

    fun deleteBrush(id: String) {
        val remaining = customBrushes().filter { it.id != id }
        brushesFile.delete()
        File(root, "brush-$id.tip").delete()
        File(root, "brush-$id.paper").delete()
        remaining.forEach(::saveBrush)
    }

    private fun timelapseDir(id: String) = File(artworkDir(id), "timelapse")

    fun addTimelapseFrame(id: String, frame: ByteBuffer, height: Int) {
        val dir = timelapseDir(id).apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(THUMBNAIL_WIDTH, height, Bitmap.Config.ARGB_8888)
        frame.rewind()
        bitmap.copyPixelsFromBuffer(frame)
        val index = dir.list().orEmpty().size
        File(dir, "%06d.jpg".format(index)).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)
        }
        bitmap.recycle()
    }

    fun timelapseFrames(id: String): List<File> =
        timelapseDir(id).listFiles().orEmpty().sortedBy { it.name }

    fun exportTimelapseTarget(name: String) = exportVideoTarget("$name time-lapse")

    fun exportVideoTarget(title: String): android.net.Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$title.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Cappuccino")
        }
        return resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
    }

    /** A new picture in Pictures/Cappuccino to write a file of [mime] type into. */
    fun exportImageTarget(title: String, mime: String, extension: String): android.net.Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$title.$extension")
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Cappuccino")
        }
        return resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    }

    /** Removes the project and its references. Its artworks become unsorted. */
    fun deleteProject(id: String) {
        artworks().filter { it.projectId == id }.forEach { moveArtwork(it.id, "") }
        writeProjects(projects().filter { it.id != id })
        referenceDir(id).deleteRecursively()
    }

    fun artworks(): List<ArtworkInfo> =
        artworks.listFiles().orEmpty().mapNotNull { dir ->
            readManifest(dir.name)?.let {
                ArtworkInfo(
                    dir.name,
                    it.optString("name", "Untitled"),
                    it.optString("project", ""),
                    it.optLong("updated"),
                    it.optString("variationOf"),
                    it.optInt("width", DEFAULT_CANVAS_WIDTH),
                    it.optInt("height", DEFAULT_CANVAS_HEIGHT),
                    it.optJSONArray("layers")?.length() ?: 0,
                )
            }
        }.sortedByDescending { it.updated }

    private fun readManifest(id: String): JSONObject? {
        val dir = artworkDir(id)
        for (name in listOf(MANIFEST, PREVIOUS_MANIFEST)) {
            val parsed = runCatching { JSONObject(File(dir, name).readText()) }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun updateManifest(id: String, change: (JSONObject) -> Unit) {
        val manifest = readManifest(id) ?: return
        change(manifest)
        writeAtomically(File(artworkDir(id), MANIFEST), manifest.toString().toByteArray())
    }

    fun renameArtwork(id: String, name: String) = updateManifest(id) { it.put("name", name) }

    fun moveArtwork(id: String, projectId: String) =
        updateManifest(id) { it.put("project", projectId) }

    fun deleteArtwork(id: String) {
        artworkDir(id).deleteRecursively()
        File(versionsDir, id).deleteRecursively()
    }

    private val versionsDir = File(root, "versions")

    /**
     * Keeps a copy of the artwork as it is on disk, so an earlier sitting can be brought back.
     * At most one an hour, and only the newest few.
     */
    fun saveVersionIfDue(id: String) {
        val source = artworkDir(id)
        if (!File(source, MANIFEST).exists()) return
        val folder = File(versionsDir, id).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val newest = versions(id).filter { it.name.isEmpty() }.maxOfOrNull { it.time }
        if (newest != null && now - newest < VERSION_EVERY_MS) return
        if (!keepVersion(id, now, "")) return
        versionsToDrop(versions(id).map { it.time to it.name.isNotEmpty() }, KEPT_VERSIONS)
            .forEach { File(folder, it.toString()).deleteRecursively() }
    }

    /** Keeps the artwork as it is on disk under a [name], for good. */
    fun keepMilestone(id: String, name: String): Boolean = keepVersion(id, System.currentTimeMillis(), name)

    private fun keepVersion(id: String, now: Long, name: String): Boolean {
        val source = artworkDir(id)
        val folder = File(versionsDir, id).apply { mkdirs() }
        val target = File(folder, now.toString())
        val copied = runCatching { source.copyRecursively(File(folder, "$now.tmp"), overwrite = true) }.getOrDefault(false)
        if (!copied || !File(folder, "$now.tmp").renameTo(target)) {
            File(folder, "$now.tmp").deleteRecursively()
            return false
        }
        if (name.isNotEmpty()) File(target, MILESTONE).writeText(name)
        return true
    }

    /** Naming a version the app kept makes it a milestone. */
    fun nameVersion(id: String, time: Long, name: String) {
        val folder = File(File(versionsDir, id), time.toString())
        if (folder.exists()) writeAtomically(File(folder, MILESTONE), name.toByteArray())
    }

    fun deleteVersion(id: String, time: Long) {
        File(File(versionsDir, id), time.toString()).deleteRecursively()
    }

    /** Earlier versions, newest first. */
    fun versions(id: String): List<ArtworkVersion> =
        File(versionsDir, id).listFiles().orEmpty().mapNotNull { folder ->
            val time = folder.name.toLongOrNull() ?: return@mapNotNull null
            val name = File(folder, MILESTONE).takeIf { it.exists() }?.readText().orEmpty()
            ArtworkVersion(time, File(folder, PREVIEW).takeIf { it.exists() } ?: File(folder, THUMBNAIL), name)
        }.sortedByDescending { it.time }

    /** Opens an earlier version as a new variation, so nothing is overwritten. Returns its id. */
    fun restoreVersion(id: String, time: Long, label: String): String? {
        val source = File(File(versionsDir, id), time.toString())
        if (!source.exists()) return null
        val family = variations(id)
        val root = family.firstOrNull { it.variationOf.isEmpty() } ?: family.firstOrNull()
        val copy = UUID.randomUUID().toString()
        source.copyRecursively(artworkDir(copy))
        File(artworkDir(copy), MILESTONE).delete()
        updateManifest(copy) {
            it.put("name", "${it.optString("name", "Untitled")} · $label")
            it.put("variationOf", root?.id ?: id)
            it.put("updated", System.currentTimeMillis())
        }
        return copy
    }

    fun duplicateArtwork(id: String) {
        val copy = UUID.randomUUID().toString()
        artworkDir(id).copyRecursively(artworkDir(copy))
        updateManifest(copy) {
            it.put("name", it.optString("name", "Untitled") + " copy")
            it.put("updated", System.currentTimeMillis())
        }
    }

    /** The artwork and every variation of it, oldest name first. */
    fun variations(id: String): List<ArtworkInfo> {
        val all = artworks()
        val root = all.firstOrNull { it.id == id }?.variationOf?.ifEmpty { id } ?: id
        return all.filter { it.id == root || it.variationOf == root }.sortedBy { it.name.lowercase() }
    }

    /** Copies an artwork as the next lettered variation and returns the copy's id. */
    fun makeVariation(id: String): String {
        val family = variations(id)
        val root = family.firstOrNull { it.variationOf.isEmpty() } ?: family.first()
        val copy = UUID.randomUUID().toString()
        artworkDir(id).copyRecursively(artworkDir(copy))
        updateManifest(copy) {
            it.put("name", "${root.name} ${variationLetter(family.size)}")
            it.put("variationOf", root.id)
            it.put("updated", System.currentTimeMillis())
        }
        return copy
    }

    /** The sharpest saved image of an artwork. */
    fun previewFile(id: String) = File(artworkDir(id), PREVIEW).takeIf { it.exists() } ?: thumbnail(id)

    private fun writePreview(file: File, pixels: ByteBuffer, width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        val temporary = File(file.path + ".tmp")
        temporary.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        temporary.renameTo(file)
        bitmap.recycle()
    }

    fun load(id: String): ArtworkDocument? {
        val manifest = readManifest(id) ?: return null
        val array = manifest.getJSONArray("layers")
        val layers = (0 until array.length()).map {
            val item = array.getJSONObject(it)
            LayerInfo(
                item.getInt("id"),
                item.getString("name"),
                item.getDouble("opacity").toFloat(),
                item.getBoolean("visible"),
                item.getInt("blend"),
                item.optBoolean("alphaLock"),
                item.optString("file").ifEmpty { null },
                item.optBoolean("clip"),
                item.optInt("group"),
                item.optInt("mask"),
                item.optBoolean("maskEnabled", true),
                item.optString("maskFile").ifEmpty { null },
                item.optString("text").ifEmpty { null },
                item.optDouble("textSize", 0.0).toFloat(),
                item.optInt("textColor"),
                item.optBoolean("sticker"),
                TextStyle.fromJson(item.optJSONObject("textStyle")),
                item.optBoolean("reference"),
                item.optInt("hold", 1),
                Adjustment.fromJson(item.optJSONObject("adjust")),
                item.optBoolean("sketch"),
            )
        }.toMutableList()
        return ArtworkDocument(
            id,
            manifest.optString("name", "Untitled"),
            manifest.optString("project", ""),
            manifest.getInt("activeLayer"),
            manifest.getInt("nextLayerId"),
            layers,
            manifest.optJSONArray("perspective")?.let { points ->
                (0 until points.length()).map { points.getDouble(it).toFloat() }
            }.orEmpty(),
            manifest.optJSONArray("references")?.let { items ->
                (0 until items.length()).map { parseReference(items.getJSONObject(it)) }
            }.orEmpty(),
            manifest.optInt("width", DEFAULT_CANVAS_WIDTH),
            manifest.optInt("height", DEFAULT_CANVAS_HEIGHT),
            manifest.optJSONArray("groups")?.let { items ->
                (0 until items.length()).map {
                    val item = items.getJSONObject(it)
                    LayerGroup(
                        item.getInt("id"),
                        item.getString("name"),
                        item.getBoolean("visible"),
                        item.getDouble("opacity").toFloat(),
                        item.getBoolean("collapsed"),
                    )
                }
            }.orEmpty().toMutableList(),
            manifest.optInt("nextGroupId", 1),
            Light.valueOf(manifest.optString("light", Light.OFF.name)),
            manifest.optJSONArray("figure")?.let { points ->
                (0 until points.length()).map { points.getDouble(it).toFloat() }
            }.orEmpty(),
            manifest.optInt("symmetry"),
            manifest.optJSONArray("symmetryCenter")?.let { points ->
                (0 until points.length()).map { points.getDouble(it).toFloat() }
            }.orEmpty(),
            manifest.optString("variationOf"),
            manifest.optInt("journalSequence"),
            readTileMaps(manifest),
            manifest.optJSONArray("followedBoards")?.let { boards ->
                (0 until boards.length()).map(boards::getString)
            }.orEmpty(),
            manifest.optBoolean("animation"),
            manifest.optInt("fps", DEFAULT_FPS),
            runCatching { PlayMode.valueOf(manifest.optString("playMode")) }.getOrDefault(PlayMode.LOOP),
            PrintSetup.fromJson(manifest.optJSONObject("print")),
            floats(manifest.optJSONArray("body")),
            floats(manifest.optJSONArray("face")),
            correctionsFromJson(manifest.optJSONArray("corrections")),
            manifest.optJSONObject("sketches")?.let { held -> held.keys().asSequence().associate { it.toInt() to held.getString(it) } }.orEmpty(),
            floats(manifest.optJSONArray("sketchView")),
        )
    }

    private fun floats(values: JSONArray?) = values?.let { (0 until it.length()).map { index -> it.getDouble(index).toFloat() } }.orEmpty()

    private fun readTileMaps(manifest: JSONObject): Map<Int, Map<Int, TileRef>> {
        val packs = manifest.optJSONArray("packs") ?: return emptyMap()
        val layers = manifest.getJSONArray("layers")
        val maps = HashMap<Int, Map<Int, TileRef>>()
        fun read(id: Int, values: JSONArray?) {
            if (values == null) return
            maps[id] = (0 until values.length() step 4).associate { index ->
                values.getInt(index) to TileRef(
                    packs.getLong(values.getInt(index + 1)), values.getLong(index + 2), values.getInt(index + 3),
                )
            }
        }
        for (index in 0 until layers.length()) {
            val layer = layers.getJSONObject(index)
            read(layer.getInt("id"), layer.optJSONArray("tiles"))
            read(layer.optInt("mask"), layer.optJSONArray("maskTiles"))
        }
        return maps
    }

    private fun tileJson(tiles: Map<Int, TileRef>, packs: List<Long>) = JSONArray().also { values ->
        tiles.forEach { (number, ref) ->
            values.put(number).put(packs.indexOf(ref.pack)).put(ref.offset).put(ref.length)
        }
    }

    /** Reads a layer from its tiles, or from the single file older artworks used. */
    fun readLayerPixels(document: ArtworkDocument, id: Int, file: String?): ByteBuffer? {
        val tiles = document.tiles[id]
        if (tiles != null) {
            return pixelBuffer(document.width, document.height).also {
                readTiles(artworkDir(document.id), tiles, document.width, document.height, it)
            }
        }
        return file?.let { readLayer(document.id, it, document.width, document.height) }
    }

    private fun parseReference(item: JSONObject) = ReferenceState(
        item.getString("file"),
        item.getInt("x"),
        item.getInt("y"),
        item.getInt("width"),
        item.getDouble("zoom").toFloat(),
        item.getDouble("panX").toFloat(),
        item.getDouble("panY").toFloat(),
        item.getBoolean("grayscale"),
        item.getBoolean("flipped"),
        item.getDouble("opacity").toFloat(),
        item.getBoolean("pinned"),
        item.optDouble("rotation", 0.0).toFloat(),
    )

    private fun referenceJson(state: ReferenceState) = JSONObject()
        .put("file", state.file)
        .put("x", state.x)
        .put("y", state.y)
        .put("width", state.width)
        .put("zoom", state.zoom.toDouble())
        .put("panX", state.panX.toDouble())
        .put("panY", state.panY.toDouble())
        .put("grayscale", state.grayscale)
        .put("flipped", state.flipped)
        .put("opacity", state.opacity.toDouble())
        .put("pinned", state.pinned)
        .put("rotation", state.rotation.toDouble())

    fun readLayer(artworkId: String, file: String, width: Int, height: Int): ByteBuffer {
        val buffer = pixelBuffer(width, height)
        InflaterInputStream(File(artworkDir(artworkId), file).inputStream()).use { input ->
            val chunk = ByteArray(1 shl 16)
            while (buffer.hasRemaining()) {
                val count = input.read(chunk, 0, minOf(chunk.size, buffer.remaining()))
                if (count < 0) break
                buffer.put(chunk, 0, count)
            }
        }
        buffer.rewind()
        return buffer
    }

    fun save(document: ArtworkDocument, snapshot: ArtworkSnapshot) {
        val dir = artworkDir(document.id).apply { mkdirs() }
        val generation = System.currentTimeMillis()
        // Only changed tiles are written. The maps change only after the manifest is safe.
        val tiles = HashMap(document.tiles)
        val pack = PackWriter(dir, generation)
        snapshot.pixels.forEach { (id, region) ->
            val map = HashMap(tiles[id].orEmpty())
            writeRegion(region, document.width, document.height, map, pack)
            tiles[id] = map
        }
        pack.finish()
        val current = snapshot.layers.flatMap { listOf(it.id, it.maskId) }
        val packs = tiles.filterKeys { it in current }.values.flatMap { it.values }.map { it.pack }.distinct()
        val layers = JSONArray()
        for (layer in snapshot.layers) {
            layers.put(
                JSONObject()
                    .put("id", layer.id)
                    .put("name", layer.name)
                    .put("opacity", layer.opacity.toDouble())
                    .put("visible", layer.visible)
                    .put("blend", layer.blend)
                    .put("alphaLock", layer.alphaLock)
                    .put("clip", layer.clip)
                    .put("group", layer.groupId)
                    .put("file", (if (layer.id in tiles) null else layer.file) ?: "")
                    .put("tiles", tiles[layer.id]?.let { tileJson(it, packs) } ?: JSONObject.NULL)
                    .put("mask", layer.maskId)
                    .put("maskEnabled", layer.maskEnabled)
                    .put("maskFile", (if (layer.maskId in tiles) null else layer.maskFile) ?: "")
                    .put("text", layer.text ?: "")
                    .put("textSize", layer.textSize.toDouble())
                    .put("textColor", layer.textColor)
                    .put("sticker", layer.sticker)
                    .put("textStyle", layer.textStyle.toJson())
                    .put("reference", layer.reference)
                    .put("hold", layer.hold)
                    .put("adjust", layer.adjust?.toJson())
                    .put("sketch", layer.sketch)
                    .put("maskTiles", tiles[layer.maskId]?.let { tileJson(it, packs) } ?: JSONObject.NULL),
            )
        }
        writeThumbnail(thumbnail(document.id), snapshot.thumbnail, document.thumbnailHeight)
        snapshot.preview?.let {
            writePreview(File(dir, PREVIEW), it, PREVIEW_WIDTH, previewHeight(document.width, document.height))
        }
        val groups = JSONArray()
        snapshot.groups.forEach {
            groups.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("visible", it.visible)
                    .put("opacity", it.opacity.toDouble())
                    .put("collapsed", it.collapsed),
            )
        }

        val manifest = JSONObject()
            .put("version", 1)
            .put("name", document.name)
            .put("project", document.projectId)
            .put("width", document.width)
            .put("height", document.height)
            .put("groups", groups)
            .put("nextGroupId", snapshot.nextGroupId)
            .put("light", document.light.name)
            .put("figure", JSONArray(document.figure.map { it.toDouble() }))
            .put("body", JSONArray(document.body.map { it.toDouble() }))
            .put("face", JSONArray(document.face.map { it.toDouble() }))
            .put("corrections", correctionsToJson(document.corrections))
            .put(
                "sketches",
                JSONObject().apply {
                    snapshot.sketches.forEach { (id, bytes) -> put("$id", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)) }
                },
            )
            .put("sketchView", if (document.sketchView.size == 2) JSONArray(document.sketchView.map { it.toDouble() }) else null)
            .put("variationOf", document.variationOf)
            .put("journalSequence", snapshot.journalSequence)
            .put("symmetry", document.symmetry)
            .put("followedBoards", JSONArray(document.followedBoards))
            .put("animation", document.animation)
            .put("fps", document.fps)
            .put("playMode", document.playMode.name)
            .put("print", document.print?.toJson())
            .put("symmetryCenter", JSONArray(document.symmetryCenter.map { it.toDouble() }))
            .put("activeLayer", snapshot.activeLayer)
            .put("nextLayerId", snapshot.nextLayerId)
            .put("updated", generation)
            .put("layers", layers)
            .put("packs", JSONArray(packs))
            .put("perspective", JSONArray(document.perspective.map { it.toDouble() }))
            .put("references", JSONArray(document.references.map(::referenceJson)))
        val manifestFile = File(dir, MANIFEST)
        if (manifestFile.exists()) manifestFile.renameTo(File(dir, PREVIOUS_MANIFEST))
        writeAtomically(manifestFile, manifest.toString().toByteArray())
        document.tiles = tiles
        removeUnusedFiles(dir)
    }

    private fun removeUnusedFiles(dir: File) {
        val used = listOf(MANIFEST, PREVIOUS_MANIFEST).flatMap { name ->
            val manifest = runCatching { JSONObject(File(dir, name).readText()) }.getOrNull()
                ?: return@flatMap emptyList()
            val layers = manifest.getJSONArray("layers")
            val packs = manifest.optJSONArray("packs")
            (0 until layers.length()).flatMap {
                val layer = layers.getJSONObject(it)
                listOf(layer.optString("file"), layer.optString("maskFile"))
            } + (0 until (packs?.length() ?: 0)).map { packName(packs!!.getLong(it)) }
        }.toSet()
        dir.listFiles().orEmpty()
            .filter { (it.name.startsWith("layer-") || it.name.startsWith("pack-")) && it.name !in used }
            .forEach { it.delete() }
    }

    private fun writeThumbnail(file: File, pixels: ByteBuffer, height: Int) {
        val bitmap = Bitmap.createBitmap(THUMBNAIL_WIDTH, height, Bitmap.Config.ARGB_8888)
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        val temporary = File(file.path + ".tmp")
        temporary.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        temporary.renameTo(file)
        bitmap.recycle()
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val temporary = File(file.path + ".tmp")
        FileOutputStream(temporary).use {
            it.write(bytes)
            it.fd.sync()
        }
        temporary.renameTo(file)
    }

    private fun referenceDir(projectId: String) =
        File(references, projectId.ifEmpty { "unsorted" }).apply { mkdirs() }

    fun references(projectId: String): List<File> =
        referenceDir(projectId).listFiles().orEmpty()
            .filter { it.name != REFERENCE_NOTES && it.name != BOARD_PURPOSES && !it.name.endsWith(".tmp") }
            .sortedByDescending { it.lastModified() }

    fun boardPurposes(projectId: String) = withBlockPurposes(savedBoardPurposes(projectId))

    private fun savedBoardPurposes(projectId: String): Map<String, Set<BoardPurpose>> {
        val file = File(referenceDir(projectId), BOARD_PURPOSES)
        if (!file.exists()) return emptyMap()
        val items = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return emptyMap()
        return items.keys().asSequence().associateWith { board ->
            val uses = items.getJSONArray(board)
            (0 until uses.length()).mapNotNull { index ->
                BoardPurpose.entries.firstOrNull { it.name == uses.getString(index) }
            }.toSet()
        }
    }

    fun setBoardPurposes(projectId: String, board: String, uses: Set<BoardPurpose>) {
        val items = JSONObject()
        (savedBoardPurposes(projectId) + (board to uses)).forEach { (name, set) ->
            items.put(name, JSONArray(set.map { it.name }))
        }
        writeAtomically(File(referenceDir(projectId), BOARD_PURPOSES), items.toString().toByteArray())
    }

    fun referenceNotes(projectId: String): Map<String, ReferenceNote> {
        val file = File(referenceDir(projectId), REFERENCE_NOTES)
        if (!file.exists()) return emptyMap()
        val items = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return emptyMap()
        return items.keys().asSequence().associateWith { name ->
            val item = items.getJSONObject(name)
            ReferenceNote(item.optBoolean("starred"), item.optString("board"))
        }
    }

    private fun writeReferenceNotes(projectId: String, notes: Map<String, ReferenceNote>) {
        val items = JSONObject()
        notes.filterValues { it != ReferenceNote() }.forEach { (name, note) ->
            items.put(name, JSONObject().put("starred", note.starred).put("board", note.board))
        }
        writeAtomically(File(referenceDir(projectId), REFERENCE_NOTES), items.toString().toByteArray())
    }

    fun updateReferenceNote(projectId: String, name: String, change: (ReferenceNote) -> ReferenceNote) {
        val notes = referenceNotes(projectId).toMutableMap()
        notes[name] = change(notes[name] ?: ReferenceNote())
        writeReferenceNotes(projectId, notes)
    }

    fun deleteReference(projectId: String, file: File) {
        file.delete()
        writeReferenceNotes(projectId, referenceNotes(projectId) - file.name)
    }

    /** Moves a reference and its star to another sketchbook. Its board stays behind. */
    fun moveReference(file: File, fromProject: String, toProject: String): Boolean {
        val note = referenceNotes(fromProject)[file.name] ?: ReferenceNote()
        if (!file.renameTo(File(referenceDir(toProject), file.name))) return false
        writeReferenceNotes(fromProject, referenceNotes(fromProject) - file.name)
        updateReferenceNote(toProject, file.name) { note.copy(board = "") }
        return true
    }

    fun addReference(projectId: String, uri: Uri): File? {
        val target = File(referenceDir(projectId), UUID.randomUUID().toString())
        val input = resolver.openInputStream(uri) ?: return null
        input.use { source -> target.outputStream().use(source::copyTo) }
        return target
    }

    /** Creates a new artwork from a PSD file and returns its id. */
    fun importPsd(image: PsdImage, name: String, projectId: String): String {
        val id = UUID.randomUUID().toString()
        val infos = image.layers.mapIndexed { index, layer ->
            LayerInfo(
                index + 1, layer.name, layer.opacity, layer.visible, layer.blend,
                clip = layer.clipped, groupId = layer.group,
            )
        }
        val groups = image.groups.mapIndexed { index, group -> LayerGroup(index + 1, group) }
        val document = ArtworkDocument(
            id, name, projectId, infos.last().id, infos.size + 1, infos.toMutableList(),
            width = image.width, height = image.height,
            groups = groups.toMutableList(), nextGroupId = groups.size + 1,
        )
        val thumbnailHeight = document.thumbnailHeight
        val thumbnail = Bitmap.createBitmap(THUMBNAIL_WIDTH, thumbnailHeight, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(thumbnail)
        canvas.drawColor(android.graphics.Color.WHITE)
        val target = android.graphics.RectF(0f, 0f, THUMBNAIL_WIDTH.toFloat(), thumbnailHeight.toFloat())
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        val buffer = pixelBuffer(THUMBNAIL_WIDTH, thumbnailHeight)
        // Each layer is read only when it's written, and joins the thumbnail on its way.
        val pixels = RegionsOnDemand(infos.map { it.id }) { id ->
            val layer = image.layers[id - 1]
            val rgba = layer.rgba
            if (layer.visible) {
                val bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
                paint.alpha = (layer.opacity * 255).toInt()
                canvas.drawBitmap(bitmap, null, target, paint)
                bitmap.recycle()
                buffer.rewind()
                thumbnail.copyPixelsToBuffer(buffer)
            }
            LayerRegion(0, 0, image.width, image.height, ByteBuffer.wrap(rgba))
        }
        save(
            document,
            ArtworkSnapshot(
                infos, document.activeLayer, document.nextLayerId, pixels, buffer, groups, groups.size + 1,
            ),
        )
        thumbnail.recycle()
        return id
    }

    /** Starts an artwork over a faint sketch of it, on a clean layer. Returns its id. */
    fun startOverSketch(source: ArtworkDocument, name: String, width: Int, height: Int, sketch: ByteBuffer, thumbnail: ByteBuffer): String {
        val layers = mutableListOf(LayerInfo(1, tr("Sketch"), opacity = SKETCH_OPACITY), LayerInfo(2, tr("Layer %1", 2)))
        val art = ArtworkDocument(
            UUID.randomUUID().toString(), name, source.projectId, 2, 3, layers,
            width = width, height = height, followedBoards = source.followedBoards,
        )
        save(art, ArtworkSnapshot(layers, 2, 3, mapOf(1 to LayerRegion(0, 0, width, height, sketch)), thumbnail, emptyList(), 1))
        return art.id
    }

    /**
     * Saves [document]'s layers at a new size as a new variation and returns its id. [pixels] holds
     * every engine layer, masks included, already at [width] by [height].
     */
    fun saveResized(
        document: ArtworkDocument,
        name: String,
        width: Int,
        height: Int,
        pixels: Map<Int, ByteBuffer>,
        thumbnail: ByteBuffer,
    ): String {
        val family = variations(document.id)
        val root = family.firstOrNull { it.variationOf.isEmpty() }?.id ?: document.id
        val layers = document.layers.map { it.copy(file = null, maskFile = null, sketch = false) }.toMutableList()
        val copy = ArtworkDocument(
            UUID.randomUUID().toString(), name, document.projectId, document.activeLayer, document.nextLayerId, layers,
            width = width, height = height,
            groups = document.groups.map { it.copy() }.toMutableList(), nextGroupId = document.nextGroupId,
            light = document.light, variationOf = root, followedBoards = document.followedBoards,
            animation = document.animation, fps = document.fps, playMode = document.playMode,
        )
        save(
            copy,
            ArtworkSnapshot(
                layers, copy.activeLayer, copy.nextLayerId,
                pixels.mapValues { (_, buffer) -> LayerRegion(0, 0, width, height, buffer) },
                thumbnail, copy.groups, copy.nextGroupId,
            ),
        )
        return copy.id
    }

    fun exportPsd(name: String, width: Int, height: Int, layers: List<PsdLayer>, merged: ByteArray): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$name.psd")
            put(MediaStore.Downloads.MIME_TYPE, "image/vnd.adobe.photoshop")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/Cappuccino")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        val output = resolver.openOutputStream(uri) ?: return false
        output.use { PsdWriter(width, height).write(it, layers, merged) }
        return true
    }

    /**
     * Writes one page the size of the art in inches, for printers that ask for a PDF.
     * The image is kept losslessly and lies on white, since paper has no transparency.
     */
    fun exportPdf(name: String, image: Bitmap, widthInches: Float, heightInches: Float): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$name.pdf")
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/Cappuccino")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        val output = resolver.openOutputStream(uri) ?: return false
        output.use { writePdf(it, image, widthInches, heightInches) }
        return true
    }

    /** Writes the one-page PDF to [output]; its page is [widthInches] by [heightInches]. */
    fun writePdf(output: OutputStream, image: Bitmap, widthInches: Float, heightInches: Float) {
        val pageWidth = (widthInches * POINTS_PER_INCH).roundToInt()
        val pageHeight = (heightInches * POINTS_PER_INCH).roundToInt()
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
            page.canvas.drawColor(android.graphics.Color.WHITE)
            page.canvas.drawBitmap(
                image, null, android.graphics.RectF(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat()),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
            )
            pdf.finishPage(page)
            pdf.writeTo(output)
        } finally {
            pdf.close()
        }
    }

    /** Saves a JPEG to Pictures, the format online book stores ask for. */
    fun exportJpeg(name: String, image: Bitmap): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Cappuccino")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        val output = resolver.openOutputStream(uri) ?: return false
        // JPEG has no transparency, so the art goes on white first.
        val flat = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(flat).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(image, 0f, 0f, null)
        }
        val written = output.use { flat.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        flat.recycle()
        return written
    }

    /** Packs all artworks, references, projects, palettes, and brushes of your own into one zip file. */
    fun backup(output: OutputStream) {
        ZipOutputStream(output.buffered()).use { zip ->
            // Milestones go along. The versions kept automatically stay on this device.
            val milestones = versionsDir.listFiles().orEmpty().flatMap { it.listFiles().orEmpty().toList() }
                .filter { File(it, MILESTONE).exists() }
            val brushParts = root.listFiles { file -> file.name.startsWith("brush-") }.orEmpty()
            (listOf(artworks, references, projectsFile, palettesFile, brushesFile, File(root, "fonts")) + brushParts + milestones).forEach { item ->
                item.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.forEach { file ->
                    zip.putNextEntry(ZipEntry(file.relativeTo(root).path))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    /** Adds a backup's contents. Existing files are kept, and projects, palettes, and brushes are combined. */
    fun restore(input: InputStream) {
        val incoming = File(root, "restore.tmp").apply {
            deleteRecursively()
            mkdirs()
        }
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val target = File(incoming, entry.name)
                check(target.canonicalPath.startsWith(incoming.canonicalPath + File.separator)) {
                    "Invalid backup"
                }
                target.parentFile?.mkdirs()
                if (!entry.isDirectory) target.outputStream().use(zip::copyTo)
                zip.closeEntry()
            }
        }
        val existing = projects()
        val added = readProjects(File(incoming, projectsFile.name))
            .filter { project -> existing.none { it.id == project.id } }
        val savedPalettes = palettes()
        val addedPalettes = readPalettes(File(incoming, palettesFile.name))
            .filter { palette -> savedPalettes.none { it.id == palette.id } }
        listOf("artworks", "references", "fonts", "versions").forEach { name ->
            File(incoming, name).takeIf { it.exists() }?.copyRecursively(File(root, name), overwrite = false) { _, error ->
                if (error is FileAlreadyExistsException) OnErrorAction.SKIP else throw error
            }
        }
        writeProjects(existing + added)
        writePalettes(savedPalettes + addedPalettes)
        val ownBrushes = customBrushes()
        readBrushes(incoming).filter { brush -> ownBrushes.none { it.id == brush.id } }.forEach(::saveBrush)
        incoming.deleteRecursively()
    }

    fun exportPng(name: String, width: Int, height: Int, pixels: ByteBuffer): Boolean {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Cappuccino")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        val written = uri?.let { target ->
            resolver.openOutputStream(target)?.use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } ?: false
        bitmap.recycle()
        return written
    }

    companion object {
        const val THUMBNAIL_WIDTH = 480
        private const val POINTS_PER_INCH = 72f
        private const val VERSION_EVERY_MS = 60 * 60 * 1000L
        private const val KEPT_VERSIONS = 12
        private const val SKETCH_OPACITY = 0.3f
        private const val JPEG_QUALITY = 95
        private const val MANIFEST = "manifest.json"
        private const val PREVIOUS_MANIFEST = "manifest.prev.json"
        private const val THUMBNAIL = "thumbnail.png"
        private const val MILESTONE = "milestone.txt"
        private const val SNAPSHOT = "snapshot.json"
        private const val FIRST_SNAPSHOT = "first-snapshot.json"
        private const val REFERENCE_NOTES = "library.json"
        private const val BOARD_PURPOSES = "boards.json"
        private const val PREVIEW = "preview.jpg"
        const val PREVIEW_WIDTH = 1600

        fun previewHeight(width: Int, height: Int) = maxOf(1, PREVIEW_WIDTH * height / width)

        fun thumbnailHeight(width: Int, height: Int) = maxOf(1, THUMBNAIL_WIDTH * height / width)

        fun pixelBuffer(width: Int, height: Int): ByteBuffer =
            ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
    }
}
