package art.cappuccino.paint

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import kotlin.math.max

// Fills, selections, and the tools panel. Part of MainActivity, which holds the state.

// At full strength, a selection's edge fades over a twentieth of the canvas's longer side.
private const val FEATHER_SHARE = 4000

internal fun MainActivity.toolsPanel(): View = column().apply {
    addView(label(tr("Tools"), 16f))
    val selecting = canvas.selectionTool != SelectionTool.NONE
    val paintTools = listOf(
        Triple(BrushKind.SMUDGE, R.drawable.ic_smudge, tr("Blend colors")),
        Triple(BrushKind.CLONE, R.drawable.ic_clone, tr("Paint with another spot")),
        Triple(BrushKind.FILL, R.drawable.ic_fill, tr("Fill an area")),
        Triple(BrushKind.GRADIENT, R.drawable.ic_gradient, tr("Fade a color")),
        Triple(BrushKind.LASSO_FILL, R.drawable.ic_lasso_fill, tr("Fill a shape you draw")),
    )
    gapped(
        tileGrid(
            paintTools.map { (kind, icon, _) ->
                val chosen = canvas.brushKind === kind || (kind === BrushKind.SMUDGE && canvas.brushKind.mode == BrushMode.SMUDGE)
                iconTile(icon, tr(kind.label), !selecting && chosen) {
                    canvas.selectionTool = SelectionTool.NONE
                    selectTool(kind)
                    closePanel()
                }
            } + listOf(
                iconTile(R.drawable.ic_select, tr("Lasso"), canvas.selectionTool == SelectionTool.LASSO) {
                    startSelection(SelectionTool.LASSO)
                },
                iconTile(R.drawable.ic_wand, tr("Magic wand"), canvas.selectionTool == SelectionTool.WAND) {
                    startSelection(SelectionTool.WAND)
                },
            ),
            columns = 3,
        ),
    )
    gapped(
        wrapRow(
            listOf(
                smallChip(
                    if (canvas.brushKind.mode == BrushMode.SMUDGE && canvas.brushKind !== BrushKind.SMUDGE) {
                        tr("Smudging with %1", tr(canvas.brushKind.label))
                    } else {
                        tr("Smudge with a brush")
                    },
                ) {
                    closePanel()
                    showPanel("tools", brushPicker(tr("Smudge with a brush"), BrushKind::smudging))
                },
            ),
        ),
    )
    if (canvas.brushKind === BrushKind.CLONE) {
        gapped(label(tr("Drag the ring to where you want to copy from, then paint. It keeps the same distance from your brush."), 12f, MUTED_TEXT))
    }
    // The outline shape applies to the lasso and the lasso fill.
    gapped(label(tr("Lasso shape"), 12f, MUTED_TEXT))
    addView(
        segmented(LassoShape.entries.map { tr(it.label) }, canvas.lassoShape.ordinal) { index ->
            hideLasso()
            canvas.lassoShape = LassoShape.entries[index]
            preferences.edit().putString("lassoShape", canvas.lassoShape.name).apply()
            rerender("tools", ::toolsPanel)
        },
    )
    // One line on what the tool in use does, instead of a caption on every tile.
    val detail = when {
        canvas.selectionTool == SelectionTool.LASSO -> tr("Draw around an area")
        canvas.selectionTool == SelectionTool.WAND -> tr("Pick a color area")
        else -> paintTools.firstOrNull { it.first === canvas.brushKind }?.third
    }
    detail?.let { gapped(label(it, 12f, MUTED_TEXT)) }
}

internal fun MainActivity.startSelection(tool: SelectionTool, mode: Int = 0) {
    lastSelectionTool = tool
    selectionMode = mode
    canvas.selectionTool = tool
    markTools()
    closePanel()
    showSelectionBar()
    say(if (tool == SelectionTool.WAND) tr("Tap a color area with your pen") else lassoHint())
}

internal fun MainActivity.lassoHint() = when (canvas.lassoShape) {
    LassoShape.FREEHAND -> tr("Draw around an area with your pen")
    LassoShape.POLYGON -> tr("Tap each corner with your pen, then tap the first one again to close")
    else -> tr("Drag across an area with your pen")
}

/** Arms the last selection tool to grow or trim the selection, or puts it away on a second tap. */
internal fun MainActivity.armSelection(mode: Int) {
    if (canvas.selectionTool != SelectionTool.NONE && selectionMode == mode) {
        canvas.selectionTool = SelectionTool.NONE
        selectionMode = 0
        markTools()
        showSelectionBar()
    } else {
        startSelection(lastSelectionTool, mode)
    }
}

internal fun MainActivity.showSelectionBar() {
    selectionBar?.dismiss()
    selectionBar = null
    followLayer()
    if (!hasSelection || isDestroyed) return
    val armed = canvas.selectionTool != SelectionTool.NONE
    fun button(icon: Int, name: String, on: Boolean = false, action: () -> Unit) =
        iconButton(icon, name) { action() }.apply {
            tooltipText = name
            if (on) darkened().background = rounded(SELECTED, 18)
        }
    val bar = pill().apply {
        setPadding(dp(8), dp(2), dp(8), dp(2))
        addView(button(R.drawable.ic_add, tr("Add to selection"), armed && selectionMode == 1) { armSelection(1) })
        addView(button(R.drawable.ic_subtract, tr("Remove from selection"), armed && selectionMode == 2) { armSelection(2) })
        addView(label(tr("Soft edge"), 12f, MUTED_TEXT), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        addView(
            SeekBar(context).apply {
                max = 100
                progress = selectionFeather
                contentDescription = tr("Soft edge")
                progressTintList = ColorStateList.valueOf(SELECTED)
                thumbTintList = ColorStateList.valueOf(SELECTED)
                onChange { value ->
                    selectionFeather = value
                    featherSelection(value * max(document.width, document.height) / FEATHER_SHARE)
                }
            },
            LinearLayout.LayoutParams(dp(120), -2),
        )
        addView(button(R.drawable.ic_transform, tr("Transform")) { selectionToLayer(cut = true, transform = true) })
        addView(button(R.drawable.ic_copy, tr("Copy to layer")) { selectionToLayer(cut = false, transform = false) })
        addView(button(R.drawable.ic_cut, tr("Cut to layer")) { selectionToLayer(cut = true, transform = false) })
        addView(button(R.drawable.ic_invert, tr("Invert")) { canvas.act { NativeEngine.invertSelection(it) } })
        addView(button(R.drawable.ic_close, tr("Clear selection")) { clearSelection() })
    }
    selectionBar = PopupWindow(bar, -2, -2).apply {
        showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
    }
}

/** Fades the selection's edge over about twice [radius] canvas pixels. */
internal fun MainActivity.featherSelection(radius: Int) {
    featherRadius.set(radius)
    canvas.act { NativeEngine.setSelectionFeather(it, featherRadius.get()) }
}

internal fun MainActivity.markSelection(active: Boolean) {
    hasSelection = active
    selectionMode = 0
    markTools()
    showSelectionBar()
}

/** Selects everything drawn on [layer], so it can be moved, copied, or painted inside. */
internal fun MainActivity.selectWholeLayer(layer: LayerInfo) {
    setEditingMask(false)
    closePanel()
    canvas.selectionTool = SelectionTool.NONE
    val id = layer.id
    canvas.act { engine ->
        val selected = NativeEngine.selectLayer(engine, id, 0)
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (selected) markSelection(true) else say(tr("This layer is empty"))
        }
    }
}

internal fun MainActivity.clearSelection() {
    canvas.selectionTool = SelectionTool.NONE
    canvas.act { NativeEngine.clearSelection(it) }
    markSelection(false)
    closePanel()
}

internal fun MainActivity.hideLasso() {
    lassoWindow?.dismiss()
    lassoWindow = null
    lassoOverlay.clear()
}

internal fun MainActivity.finishLassoFill(path: FloatArray, erase: Boolean) {
    hideLasso()
    val color = canvas.brushColor
    val opacity = canvas.brushOpacity
    val lock = canvas.alphaLock
    val target = paintTarget()
    canvas.act { engine ->
        val changed = NativeEngine.fillPolygon(
            engine, path, Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f,
            opacity, erase, lock,
        )
        if (changed) {
            runOnUiThread {
                history.record(Edit.Stroke)
                writeJournal(JournalEntry.ShapeFill(target, color, opacity, erase, lock, path))
                markUnsaved()
            }
        }
    }
}

internal fun MainActivity.finishLasso(path: FloatArray) {
    canvas.selectionTool = SelectionTool.NONE
    hideLasso()
    val mode = selectionMode
    canvas.act { NativeEngine.setSelectionPolygon(it, path, mode) }
    markSelection(if (mode == 0) path.size >= 6 else hasSelection)
}

internal fun MainActivity.finishWand(x: Int, y: Int) {
    canvas.selectionTool = SelectionTool.NONE
    val mode = selectionMode
    canvas.act { NativeEngine.selectColorAt(it, x, y, 40, mode) }
    markSelection(true)
}

internal fun MainActivity.showLassoOverlay() {
    if (lassoWindow != null) return
    lassoWindow = PopupWindow(lassoOverlay, canvas.width, canvas.height).apply {
        isTouchable = false
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
    }
}

internal fun MainActivity.selectionToLayer(cut: Boolean, transform: Boolean) {
    if (onAdjustment(strokesToo = !cut)) return
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    setEditingMask(false)
    val id = document.nextLayerId++
    engineLayers.add(id)
    canvas.act { NativeEngine.copySelectionToLayer(it, id, cut) }
    editLayers(pixels = cut) {
        val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
        document.layers.add(index, LayerInfo(id, tr("Selection %1", id)))
        document.activeLayer = id
    }
    clearSelection()
    if (transform) startTransform()
}

internal fun MainActivity.previewGradient(points: FloatArray) {
    val color = canvas.brushColor
    val rgb = floatArrayOf(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f)
    canvas.act { NativeEngine.setGradientPreview(it, true, points, rgb) }
}

internal fun MainActivity.finishGradient() {
    canvas.act { NativeEngine.commitGradient(it) }
    history.record(Edit.Stroke)
    markUnsaved()
}
