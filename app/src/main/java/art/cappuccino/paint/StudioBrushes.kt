package art.cappuccino.paint

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

// The brush panel and the brush editor. Part of MainActivity, which holds the state.

private const val PICK_FLASH_MS = 700L
// The color variety preview: a fixed seed, so the strip doesn't flicker as you slide.
private const val VARIETY_PREVIEW_SEED = 5L
private const val VARIETY_PREVIEW_TONES = 9

internal fun MainActivity.wrapRow(views: List<View>) = HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    addView(
        LinearLayout(context).apply {
            views.forEach {
                addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
        },
    )
}

internal fun MainActivity.toolGrid(
    kinds: List<BrushKind>,
    previewColor: Int,
    favorites: Set<String> = emptySet(),
) = GridLayout(this).apply {
    columnCount = 2
    kinds.forEach { kind ->
        val selected = canvas.brushKind == kind
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(SURFACE_RAISED, 12).apply { if (selected) setStroke(dp(2), SELECTED) }
                setPadding(dp(8), dp(4), dp(8), dp(8))
                setOnClickListener {
                    selectTool(kind)
                    closePanel()
                }
                if (!kind.isEraser && kind.sketch < 0) {
                    setOnLongClickListener {
                        toggleFavorite(kind)
                        true
                    }
                }
                addView(BrushPreview(context, kind, previewColor), LinearLayout.LayoutParams(-1, dp(48)))
                addView(label(if (kind.id in favorites) "★ ${tr(kind.label)}" else tr(kind.label), 13f))
            },
            GridLayout.LayoutParams().apply {
                width = dp(150)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            },
        )
    }
}

internal fun MainActivity.favoriteIds(): Set<String> = preferences.getStringSet("favorites", emptySet()).orEmpty()

internal fun MainActivity.toggleFavorite(kind: BrushKind) {
    val favorites = favoriteIds().toMutableSet()
    if (!favorites.remove(kind.id)) favorites.add(kind.id)
    preferences.edit().putStringSet("favorites", favorites).apply()
    rerender("brushes", ::brushPanel)
}

internal fun MainActivity.brushFamilies(): List<Pair<String, List<BrushKind>>> {
    val favorites = favoriteIds()
    val all = BrushKind.BRUSH_FAMILIES.flatMap { it.second } + customBrushes
    return buildList {
        if (favorites.isNotEmpty()) add("★" to all.filter { it.id in favorites })
        BrushKind.BRUSH_FAMILIES.forEach { (name, kinds) -> add(tr(name) to kinds) }
        if (customBrushes.isNotEmpty()) add(tr("Mine") to customBrushes.toList())
    }
}

internal fun MainActivity.brushPanel(): View = column().apply {
    val inSpace = onSketch
    if (inSpace && brushPage != 2) brushPage = 0
    addView(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(if (inSpace) tr("3D pencils") else tr("Brushes"), 16f), LinearLayout.LayoutParams(0, -2, 1f))
            minimumHeight = dp(40)
            if (!inSpace) addView(iconButton(R.drawable.ic_camera, tr("Brush from a photo")) { openPhotoSource() })
            if (!inSpace) addView(iconButton(R.drawable.ic_add, tr("New brush")) { openBrushEditor(null) })
        },
    )
    val active = canvas.brushKind
    // Picking a brush and tuning it are side by side, so neither waits at the bottom of a scroll.
    addView(
        segmented(
            if (inSpace) listOf(tr("Library"), tr("Texture")) else listOf(tr("Library"), tr("Shape"), tr("Texture"), tr("Feel")),
            if (inSpace) brushPage / 2 else brushPage,
        ) {
            brushPage = if (inSpace) it * 2 else it
            rerender("brushes", ::brushPanel)
        },
    )
    if (brushPage > 0) {
        when (brushPage) {
            1 -> brushShape(active)
            2 -> brushTexture(active)
            else -> brushFeel(active)
        }
        return@apply
    }
    val color = if (Color.luminance(canvas.brushColor) < 0.08f) TEXT_COLOR else canvas.brushColor
    if (inSpace) {
        gapped(toolGrid(BrushKind.SKETCH_PENCILS, color))
        return@apply
    }
    val recent = recentBrushes()
    if (recent.size > 1) {
        gapped(
            wrapRow(
                recent.map { kind ->
                    smallChip(tr(kind.label), kind === active) {
                        selectTool(kind)
                        rerender("brushes", ::brushPanel)
                    }
                },
            ),
        )
    }
    val families = brushFamilies()
    val family = families.firstOrNull { it.first == brushTab }
        ?: families.firstOrNull { active in it.second }
        ?: families.first()
    gapped(
        segmented(families.map { it.first }, families.indexOf(family)) {
            brushTab = families[it].first
            rerender("brushes", ::brushPanel)
        },
    )
    gapped(toolGrid(family.second, color, favoriteIds()))
    gapped(label(tr("Hold a brush to add it to ★."), 12f, MUTED_TEXT))
}

internal fun MainActivity.toolSlider(name: String, value: Int, change: (Int) -> Unit): View = column().apply {
    gapped(label(name, 12f, MUTED_TEXT))
    addView(
        SeekBar(context).apply {
            max = 100
            progress = value
            contentDescription = name
            progressTintList = ColorStateList.valueOf(SELECTED)
            thumbTintList = ColorStateList.valueOf(SELECTED)
            onChange(change)
        },
    )
}

/**
 * Color variety: how far each stroke and dab of this brush strays into close tones of your
 * color, with a strip of the tones it can reach.
 */
internal fun MainActivity.varietyRow(kind: BrushKind): View = column().apply {
    val value = label("${(canvas.colorVariety * 100).roundToInt()}%", 12f)
    val strip = LinearLayout(context)
    fun showTones() {
        strip.removeAllViews()
        val random = java.util.Random(VARIETY_PREVIEW_SEED)
        repeat(VARIETY_PREVIEW_TONES) {
            strip.addView(
                View(context).apply { background = rounded(kind.strokeColor(canvas.brushColor, random, canvas.colorVariety), 6) },
                LinearLayout.LayoutParams(0, dp(14), 1f).apply { if (it > 0) marginStart = dp(3) },
            )
        }
    }
    addView(
        LinearLayout(context).apply {
            addView(label(tr("Color variety"), 12f, MUTED_TEXT), LinearLayout.LayoutParams(0, -2, 1f))
            addView(value)
        },
    )
    addView(
        SeekBar(context).apply {
            max = 100
            progress = (canvas.colorVariety * 100).roundToInt()
            contentDescription = tr("Color variety")
            progressTintList = ColorStateList.valueOf(SELECTED)
            thumbTintList = ColorStateList.valueOf(SELECTED)
            onChange {
                canvas.colorVariety = it / 100f
                value.text = "$it%"
                preferences.edit().putFloat("variety-${kind.id}", canvas.colorVariety).apply()
                showTones()
            }
        },
    )
    showTones()
    addView(strip, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(4), dp(2), dp(4), 0) })
}

internal fun MainActivity.exportBrush(brush: BrushKind) {
    exportingBrush = brush
    startActivityForResult(
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "${tr(brush.label)}.$BRUSH_EXTENSION"),
        SAVE_BRUSH,
    )
}

internal fun MainActivity.importBrush() {
    startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
        PICK_BRUSH_FILE,
    )
}

/** Adds the brushes in a Cappuccino brush file, or a Procreate .brush or .brushset. */
internal fun MainActivity.importBrushFile(uri: android.net.Uri) {
    val bytes = runCatching { contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull()
    val fileName = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull().orEmpty().substringBeforeLast('.').ifBlank { tr("Imported brush") }
    val found = ArrayList<BrushKind>()
    if (bytes != null) {
        brushFromJson(String(bytes), UUID.randomUUID().toString())?.let(found::add)
        if (found.isEmpty()) {
            val shapes = procreateBrushes(bytes)
            shapes.forEachIndexed { index, brush ->
                val bitmap = BitmapFactory.decodeByteArray(brush.shape, 0, brush.shape.size) ?: return@forEachIndexed
                val label = if (shapes.size == 1) fileName else "$fileName ${index + 1}"
                found.add(procreateBrush(UUID.randomUUID().toString(), label, tipFrom(bitmap, whitePaints = true), brush.hasGrain))
            }
        }
    }
    if (found.isEmpty()) {
        say(tr("Couldn't read this brush. Pick a .cappbrush, .brush, or .brushset file."), long = true)
        return
    }
    found.forEach {
        store.saveBrush(it)
        customBrushes.add(it)
    }
    selectTool(found.first())
    brushTab = tr("Mine")
    brushPage = 0
    say(if (found.size == 1) tr("Added %1 to Mine", found.first().label) else tr("Added %1 brushes to Mine", found.size))
    rerender("brushes", ::brushPanel)
}

internal fun MainActivity.deleteBrush(brush: BrushKind) {
    store.deleteBrush(brush.id)
    customBrushes.removeAll { it.id == brush.id }
    selectTool(BrushKind.INK)
    rerender("brushes", ::brushPanel)
}

internal fun MainActivity.openBrushEditor(base: BrushKind?) {
    editingBrush = base
    draftTip = base?.tip
    closePanel()
    showPanel("brushEditor", brushEditor(base ?: BrushKind.INK, base != null))
}

internal fun MainActivity.draftBrush(source: BrushKind, name: String, shape: FloatArray) = BrushKind(
    editingBrush?.id ?: UUID.randomUUID().toString(), name.ifBlank { tr("My brush") },
    shape[0], shape[1], shape[2], shape[3], shape[4], shape[5], source.defaultSize,
    tip = draftTip, custom = true,
    scatter = shape.getOrElse(6) { 0f }, sizeJitter = shape.getOrElse(7) { 0f },
    angleJitter = shape.getOrElse(8) { 0f }, shadeJitter = shape.getOrElse(9) { 0f },
    hueJitter = shape.getOrElse(10) { 0f }, strokeJitter = shape.getOrElse(11) { 0f },
    followStroke = canvas.followChoices[source.id] ?: source.followStroke, taper = taperFor(source),
    surface = canvas.surfaces[source.id] ?: source.surface, ownPaper = source.ownPaper,
)

internal fun MainActivity.brushEditor(source: BrushKind, editing: Boolean): View = column().apply {
    addView(label(if (editing) tr("Edit brush") else tr("New brush"), 16f))
    val shape = floatArrayOf(
        source.minScale, source.spacing, source.flow, source.pressureFlow, source.hardness, source.grain,
        source.scatter, source.sizeJitter, source.angleJitter, source.shadeJitter,
        source.hueJitter, source.strokeJitter,
    )
    val name = EditText(context).apply {
        setText(if (editing) source.label else "")
        hint = tr("Brush name")
        setTextColor(TEXT_COLOR)
        setHintTextColor(MUTED_TEXT)
        isSingleLine = true
    }
    gapped(name)
    val preview = FrameLayout(context)
    fun refresh() {
        preview.removeAllViews()
        preview.addView(BrushPreview(context, draftBrush(source, name.text.toString(), shape), TEXT_COLOR))
    }
    refresh()
    gapped(preview.apply { minimumHeight = dp(64) })
    preview.layoutParams.height = dp(64)
    listOf(
        Triple(tr("Size taper"), 0, 1f),
        Triple(tr("Spacing"), 1, 0.5f),
        Triple(tr("Flow"), 2, 1f),
        Triple(tr("Pressure fade"), 3, 1f),
        Triple(tr("Hardness"), 4, 1f),
        Triple(tr("Grain"), 5, 1f),
        Triple(tr("Scatter"), 6, 2f),
        Triple(tr("Size variation"), 7, 1f),
        Triple(tr("Angle variation"), 8, 1f),
        Triple(tr("Shade variation"), 9, 1f),
        Triple(tr("Hue variation"), 10, 1f),
        Triple(tr("Color per stroke"), 11, 1f),
    ).forEach { (title, index, range) ->
        addView(toolSlider(title, (shape[index] / range * 100).roundToInt()) {
            shape[index] = maxOf(if (index >= 6) 0f else 0.02f, it / 100f * range)
            refresh()
        })
    }
    gapped(
        wrapRow(
            listOf(
                smallChip(if (draftTip == null) tr("Import tip") else tr("Replace tip")) {
                    pendingBrushName = name.text.toString()
                    pendingBrushShape = shape
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
                        PICK_TIP,
                    )
                },
                smallChip(tr("Save"), main = true) {
                    val brush = draftBrush(source, name.text.toString(), shape)
                    store.saveBrush(brush)
                    customBrushes.removeAll { it.id == brush.id }
                    customBrushes.add(brush)
                    closePanel()
                    selectTool(brush)
                },
            ),
        ),
    )
}

/** A tip from an image: dark paints, or with [whitePaints], light paints, as Procreate shapes do. */
internal fun MainActivity.tipFrom(bitmap: Bitmap, whitePaints: Boolean = false): ByteArray {
    val size = BRUSH_TIP_SIZE
    val scaled = Bitmap.createScaledBitmap(bitmap, size, size, true)
    val pixels = IntArray(size * size)
    scaled.getPixels(pixels, 0, size, 0, 0, size, size)
    return ByteArray(size * size) { index ->
        val pixel = pixels[index]
        val light = Color.luminance(pixel or Color.BLACK)
        ((if (whitePaints) light else 1f - light) * Color.alpha(pixel)).toInt().toByte()
    }
}

internal fun MainActivity.showPickRing(color: Int, x: Float, y: Float) {
    val size = dp(112)
    val ring = pickView ?: PickRing(this, canvas.brushColor).also { view ->
        pickView = view
        pickRing = PopupWindow(view, size, size).apply {
            isClippingEnabled = false
            isTouchable = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, x.toInt() - size / 2, max(0, y.toInt() - size - dp(24)))
        }
    }
    ring.picked = color
    pickRing?.update(x.toInt() - size / 2, max(0, y.toInt() - size - dp(24)), -1, -1)
}

/** Shows the ring for a moment when a color comes from a tap, not a held pick. */
internal fun MainActivity.flashPickRing(color: Int, x: Float, y: Float) {
    showPickRing(color, x, y)
    setColor(color)
    handler.removeCallbacks(endPickFlash)
    handler.postDelayed(endPickFlash, PICK_FLASH_MS)
}

internal fun MainActivity.topLayer() = document.layers.lastOrNull()

internal fun MainActivity.deleteLayerBelowForTest() {
    document.layers.firstOrNull { !it.sticker }?.let {
        editLayers(structural = false) { it.visible = false }
    }
}

internal fun MainActivity.hidePickRing() {
    handler.removeCallbacks(endPickFlash)
    pickView?.let {
        setColor(it.picked)
        rememberColor()
    }
    pickRing?.dismiss()
    pickRing = null
    pickView = null
}
