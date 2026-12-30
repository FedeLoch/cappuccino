package art.cappuccino.paint

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Layers, groups, and masks. Part of MainActivity, which holds the state.

private const val LAYER_ROW = 56
private const val LAYER_GAP = 4
private const val RETIRED_LAYERS = 6
private const val TWO_FINGER_TAP_MS = 350L
private const val DELETE_COLOR = 0xFFA33A2C.toInt()
private const val BLEND_LIST_WIDTH = 180

internal fun MainActivity.refreshLayers() = rerender("layers", ::layersPanel)

internal fun MainActivity.openLayers() = togglePanel("layers", ::layersPanel)

internal fun MainActivity.barButtonForTest(key: String) = barButtons.getValue(key)

internal fun MainActivity.layerRowForTest(layer: LayerInfo) = layerRowIds.entries.first { it.value == layer.id }.key as LayerRowFrame

internal fun MainActivity.setClip(layer: LayerInfo, clip: Boolean) {
    editLayers(structural = false) { layer.clip = clip }
}

internal fun MainActivity.layerById(id: Int) = document.layers.firstOrNull { it.id == id }

internal fun MainActivity.captureLayers() = LayerState(document.layers, document.activeLayer, document.groups)

internal fun MainActivity.syncAlphaLock() {
    canvas.alphaLock = activeLayer()?.alphaLock == true && !editingMask
}

/** The engine layer that strokes land on: the layer itself, or its mask. */
internal fun MainActivity.paintTarget() = activeLayer()?.maskId?.takeIf { it != 0 && editingMask } ?: document.activeLayer

internal fun MainActivity.markMaskEditing() = markBars()

internal fun MainActivity.setEditingMask(editing: Boolean) {
    if (editingMask == editing) return
    editingMask = editing
    val target = paintTarget()
    canvas.act { NativeEngine.setActiveLayer(it, target) }
    syncAlphaLock()
    markMaskEditing()
    followLayer()
}

/** Adds a mask to the active layer. Any selection stays visible and the rest is hidden. */
internal fun MainActivity.addMask() {
    val layer = activeLayer() ?: return
    if (onAdjustment(strokesToo = true)) return
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    val id = document.nextLayerId++
    val owner = layer.id
    engineLayers.add(id)
    canvas.act {
        NativeEngine.createMask(it, owner, id)
        NativeEngine.clearSelection(it)
    }
    markSelection(false)
    editLayers(structural = false) {
        layer.maskId = id
        layer.maskEnabled = true
    }
    setEditingMask(true)
    say(tr("Paint to hide. Erase to bring it back."))
}

internal fun MainActivity.applyMask(layer: LayerInfo) {
    setEditingMask(false)
    val id = layer.id
    canvas.act { NativeEngine.applyMask(it, id) }
    editLayers(structural = false, pixels = true) { layer.maskId = 0 }
}

internal fun MainActivity.deleteMask(layer: LayerInfo) {
    setEditingMask(false)
    editLayers(structural = false) { layer.maskId = 0 }
}

internal fun MainActivity.setMaskEnabled(layer: LayerInfo, enabled: Boolean) {
    if (!enabled) setEditingMask(false)
    editLayers(structural = false) { layer.maskEnabled = enabled }
}

/** Sends the document's layers to the engine. Light edits skip the costly active layer copy. */
internal fun MainActivity.syncLayers(structural: Boolean) {
    val layers = document.layers.map { it.copy() }
    val active = paintTarget()
    val shares = animationShares()
    if (document.animation) refreshAnimationBar()
    val reference = layers.firstOrNull { it.reference }?.id ?: 0
    canvas.act { engine ->
        if (structural) NativeEngine.setLayerOrder(engine, layers.map { it.id }.toIntArray())
        layers.forEach { applyLayerProperties(engine, it, shares[it.id] ?: 1f) }
        if (structural) NativeEngine.setActiveLayer(engine, active)
        NativeEngine.setReferenceLayer(engine, reference)
    }
    syncAlphaLock()
    followLayer()
}

internal fun MainActivity.editLayers(
    mergeKey: String? = null,
    structural: Boolean = true,
    pixels: Boolean = false,
    change: () -> Unit,
) {
    val before = captureLayers()
    change()
    history.record(Edit.Layers(before, captureLayers(), pixels, mergeKey))
    syncLayers(structural)
    markUnsaved()
    releaseRetiredLayers()
}

/** Layers removed from the document stay in the engine for undo, within a memory limit. */
internal fun MainActivity.releaseRetiredLayers() {
    if (engineLayers.size <= maxLayers + RETIRED_LAYERS) return
    val current = document.layers.flatMap { listOf(it.id, it.maskId) }.toSet()
    val retired = engineLayers - current
    history.clear()
    engineLayers.removeAll(retired)
    canvas.act { engine -> retired.forEach { NativeEngine.deleteLayer(engine, it) } }
    say(tr("Older undo steps were cleared to free memory"), long = true)
}

internal fun MainActivity.restoreLayers(state: LayerState) {
    val previous = document.layers.flatMap { listOf(it.id, it.maskId) }.toSet()
    document.layers.clear()
    document.layers.addAll(state.layers.map { it.copy() })
    document.activeLayer = state.activeLayer
    document.groups.clear()
    document.groups.addAll(state.groups.map { it.copy() })
    // Only layers coming back need saving again. Their old files may already be gone.
    val returning = document.layers.flatMap { listOf(it.id, it.maskId) }.filter { it != 0 && it !in previous }
    if (activeLayer()?.maskId == 0) setEditingMask(false)
    canvas.act { engine -> returning.forEach { NativeEngine.markLayerDirty(engine, it) } }
    syncLayers(structural = true)
    refreshLayers()
    if (panelKey == "adjustment") {
        if (activeLayer()?.adjust != null) rerender("adjustment", ::adjustmentPanel) else closePanel()
    }
}

internal fun MainActivity.undoEdit() {
    if (canvas.liquifyTool >= 0) return
    when (val edit = history.undo()) {
        null -> return
        Edit.Stroke -> {
            canvas.undo()
            writeJournal(JournalEntry.Undo)
            warmupStrokes.removeLastOrNull()?.let(undoneWarmupStrokes::add)
        }
        Edit.Sketch -> canvas.undo()
        is Edit.Layers -> {
            if (edit.pixels) canvas.undo()
            restoreLayers(edit.before)
        }
    }
    markUnsaved()
}

internal fun MainActivity.redoEdit() {
    if (canvas.liquifyTool >= 0) return
    when (val edit = history.redo()) {
        null -> return
        Edit.Stroke -> {
            canvas.redo()
            writeJournal(JournalEntry.Redo)
            undoneWarmupStrokes.removeLastOrNull()?.let(warmupStrokes::add)
        }
        Edit.Sketch -> canvas.redo()
        is Edit.Layers -> {
            if (edit.pixels) canvas.redo()
            restoreLayers(edit.after)
        }
    }
    markUnsaved()
}

internal fun MainActivity.activeLayer() = document.layers.firstOrNull { it.id == document.activeLayer }

internal fun MainActivity.selectLayer(layer: LayerInfo) {
    editingMask = false
    markMaskEditing()
    document.activeLayer = layer.id
    syncAlphaLock()
    canvas.act { NativeEngine.setActiveLayer(it, layer.id) }
    followLayer()
    if (document.animation) syncLayers(structural = false)
    markUnsaved()
}

internal fun MainActivity.layersPanel(): View = column().apply {
    layerThumbnails.clear()
    layerRowIds.clear()
    val active = activeLayer()
    val header = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        if (pickingLayers) {
            minimumHeight = dp(40)
            addView(label(tr("Chosen layers: %1", pickedLayers.size), 16f), LinearLayout.LayoutParams(0, -2, 1f))
            addView(smallChip(tr("Done"), main = true) { stopPickingLayers() })
            return@apply
        }
        addView(label(tr("Layers"), 16f), LinearLayout.LayoutParams(0, -2, 1f))
        addView(iconButton(R.drawable.ic_check_layers, tr("Select layers")) { pickLayer(null) })
        // In an animation every layer is a frame, so there's nothing below for it to change.
        if (!document.animation) addView(iconButton(R.drawable.ic_adjust, tr("Add adjustment layer")) { addAdjustment() })
        if (!document.animation) addView(iconButton(R.drawable.ic_cube_add, tr("Add 3D layer")) { addSketchLayer() })
        addView(iconButton(R.drawable.ic_add, tr("Add layer")) { addLayer() })
    }
    addView(header)
    val rows = ArrayList<View>()
    val list = column()
    var shownGroup = 0
    document.layers.asReversed().forEach { layer ->
        val group = document.groups.firstOrNull { it.id == layer.groupId }
        if (group != null && group.id != shownGroup) {
            list.addView(
                groupRow(group, list).apply { tag = "g${group.id}" },
                LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(LAYER_GAP) },
            )
        }
        shownGroup = group?.id ?: 0
        if (group?.collapsed == true) return@forEach
        val row = layerRow(layer, rows, list)
        row.tag = if (group != null) "g${group.id}" else "l${layer.id}"
        layerRowIds[row] = layer.id
        rows.add(row)
        list.addView(
            row,
            LinearLayout.LayoutParams(-1, dp(LAYER_ROW)).apply {
                topMargin = dp(LAYER_GAP)
                marginStart = dp((if (group != null) 12 else 0) + (if (layer.clip) 20 else 0))
            },
        )
    }
    requestLayerThumbnails()
    val footer = when {
        pickingLayers -> layerPickActions()
        active != null -> layerTools(active)
        else -> null
    }
    // The list scrolls on its own, so the layer's tools stay in reach however many layers there are.
    val inner = dp(PANEL_WIDTH) - dp(28)
    fun heightOf(view: View): Int {
        view.measure(View.MeasureSpec.makeMeasureSpec(inner, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        return view.measuredHeight
    }
    val room = minOf(dp(520), canvas.height - dp(84)) - dp(28) - heightOf(header) - (footer?.let(::heightOf) ?: 0) - dp(24)
    val scroller = BoundedScrollView(context).apply {
        maxHeight = max(room, dp(LAYER_ROW * 2))
        isVerticalScrollBarEnabled = false
        addView(list)
        setOnScrollChangeListener { _, _, y, _, _ -> layerListScroll = y }
        post {
            scrollTo(0, layerListScroll)
            revealActiveLayer(this, list)
        }
    }
    gapped(scroller)
    footer?.let { gapped(it) }
}

/** Scrolls just enough to show the layer you're on, when it changed or the panel just opened. */
internal fun MainActivity.revealActiveLayer(scroller: ScrollView, list: LinearLayout) {
    if (revealedLayer == document.activeLayer) return
    revealedLayer = document.activeLayer
    val row = (0 until list.childCount).map(list::getChildAt).firstOrNull { layerRowIds[it] == document.activeLayer } ?: return
    val edge = dp(LAYER_ROW / 2)
    if (row.top - edge < scroller.scrollY) {
        scroller.scrollTo(0, max(0, row.top - edge))
    } else if (row.bottom + edge > scroller.scrollY + scroller.height) {
        scroller.scrollTo(0, row.bottom + edge - scroller.height)
    }
}

/** Starts choosing several layers, with [layer] already chosen, or chooses or drops one more. */
internal fun MainActivity.pickLayer(layer: LayerInfo?) {
    finishRename()
    pickingLayers = true
    layer?.let { if (!pickedLayers.remove(it.id)) pickedLayers.add(it.id) }
    refreshLayers()
}

internal fun MainActivity.stopPickingLayers() {
    pickingLayers = false
    pickedLayers.clear()
    refreshLayers()
}

/** The active layer's opacity, blend, and tools, kept below the list. */
internal fun MainActivity.layerTools(active: LayerInfo): View = column().apply {
    addView(View(context).apply { setBackgroundColor(SURFACE_RAISED) }, LinearLayout.LayoutParams(-1, dp(1)))
    gapped(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(tr("Opacity"), 12f, MUTED_TEXT))
            addView(
                SeekBar(context).apply {
                    max = 100
                    progress = (active.opacity * 100).roundToInt()
                    progressTintList = ColorStateList.valueOf(SELECTED)
                    thumbTintList = ColorStateList.valueOf(SELECTED)
                    contentDescription = tr("Layer opacity")
                    onChange {
                        val value = it / 100f
                        editLayers(mergeKey = "opacity${active.id}", structural = false) {
                            layerById(active.id)?.opacity = value
                        }
                    }
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            if (active.adjust == null) {
                addView(
                    smallChip("${tr(BLEND_MODES[active.blend])} ▾") { }.apply {
                        setOnClickListener { chooseBlend(this, active) }
                    },
                )
            }
        },
    )
    if (active.adjust != null) {
        gapped(
            tileGrid(
                listOf(
                    iconTile(R.drawable.ic_adjust, tr("Edit")) { openAdjustment() },
                    iconTile(R.drawable.ic_clip, tr("Clip"), active.clip) {
                        setClip(active, !active.clip)
                        refreshLayers()
                    },
                    iconTile(R.drawable.ic_duplicate, tr("Duplicate")) { duplicateLayer(active) },
                    iconTile(R.drawable.ic_merge, tr("Merge")) { mergeDown(active) },
                    iconTile(R.drawable.ic_group, if (active.groupId != 0) tr("Ungroup") else tr("Group")) { toggleGroup(active) },
                    iconTile(R.drawable.ic_trash, tr("Delete")) { deleteLayer(active) },
                ),
                columns = 6,
            ),
        )
        gapped(label(tr("Paint on it to hide the effect. Erase to bring it back."), 12f, MUTED_TEXT))
        return@apply
    }
    gapped(
        tileGrid(
            listOfNotNull(
                iconTile(R.drawable.ic_transform, tr("Transform")) { startTransform() }.takeUnless { active.sketch },
                iconTile(R.drawable.ic_select, tr("Select")) { selectWholeLayer(active) },
                iconTile(R.drawable.ic_liquify, tr("Liquify")) { startLiquify() }.takeUnless { active.sketch },
                iconTile(R.drawable.ic_filter, tr("Filters")) { openFilters() }.takeUnless { active.sketch },
                iconTile(R.drawable.ic_adjust, tr("Adjust")) {
                    setEditingMask(false)
                    closePanel()
                    showPanel("adjust", adjustPanel())
                }.takeUnless { active.sketch },
                iconTile(R.drawable.ic_mask, tr("Mask"), editingMask) {
                    if (active.maskId == 0) addMask() else setEditingMask(!editingMask)
                    refreshLayers()
                },
                iconTile(R.drawable.ic_clip, tr("Clip"), active.clip) {
                    setClip(active, !active.clip)
                    refreshLayers()
                },
                iconTile(R.drawable.ic_lock, tr("Lock"), active.alphaLock) { toggleAlphaLock(active) }.takeUnless { active.sketch },
                iconTile(R.drawable.ic_duplicate, tr("Duplicate")) { duplicateLayer(active) },
                iconTile(R.drawable.ic_merge, tr("Merge")) { mergeDown(active) },
                iconTile(R.drawable.ic_group, if (active.groupId != 0) tr("Ungroup") else tr("Group")) { toggleGroup(active) },
                iconTile(R.drawable.ic_trash, tr("Delete")) { deleteLayer(active) },
            ),
            columns = 6,
        ),
    )
    val extras = ArrayList<View>()
    if (active.maskId != 0) {
        extras += smallChip(if (active.maskEnabled) tr("Turn mask off") else tr("Turn mask on")) {
            setMaskEnabled(active, !active.maskEnabled)
            refreshLayers()
        }
        if (!active.sketch) extras += smallChip(tr("Apply mask")) {
            applyMask(active)
            refreshLayers()
        }
        extras += smallChip(tr("Delete mask")) {
            deleteMask(active)
            refreshLayers()
        }
    }
    if (active.sketch) extras += smallChip(tr("Convert to 2D")) { convertToPaint(active) }
    if (active.text != null) extras += smallChip(tr("Edit text")) { askForText(active) }
    if (document.layers.count { it.visible } >= 2) extras += smallChip(tr("Merge visible")) { mergeVisible() }
    extras += smallChip(tr("Reference"), active.reference) { toggleReference(active) }.explained(tr("Reference"))
    extras += smallChip(tr("Import")) {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
            PICK_LAYER_IMAGE,
        )
    }
    gapped(wrapRow(extras))
    if (editingMask) gapped(label(tr("Painting on the mask. Tap Mask to return to the layer."), 12f, ACCENT))
}

/** With transparency locked, paint only lands where the layer already has some. */
internal fun MainActivity.toggleAlphaLock(layer: LayerInfo) {
    editLayers(structural = false) { layer.alphaLock = !layer.alphaLock }
    syncAlphaLock()
    refreshLayers()
}

/**
 * Makes a layer the reference: fill and the magic wand find edges on it alone, so you can
 * fill on any layer using your line art. Only one layer is the reference at a time.
 */
internal fun MainActivity.toggleReference(layer: LayerInfo) {
    val on = !layer.reference
    editLayers(structural = false) { document.layers.forEach { it.reference = on && it.id == layer.id } }
    if (on) say(tr("Fill and the magic wand now follow this layer's lines."))
    refreshLayers()
}

internal fun MainActivity.layerPickActions(): View {
    val picked = document.layers.filter { it.id in pickedLayers }
    if (picked.isEmpty()) return label(tr("Tap the layers you want."), 12f, MUTED_TEXT)
    val hide = picked.any { it.visible }
    return tileGrid(
        listOf(
            iconTile(R.drawable.ic_group, tr("Group")) {
                val id = document.nextGroupId++
                editLayers {
                    document.groups.add(LayerGroup(id, tr("Group %1", id)))
                    picked.forEach { it.groupId = id }
                }
                stopPickingLayers()
            },
            iconTile(if (hide) R.drawable.ic_hidden else R.drawable.ic_visible, if (hide) tr("Hide") else tr("Show")) {
                editLayers(structural = false) { picked.forEach { it.visible = !hide } }
                refreshLayers()
            },
            iconTile(R.drawable.ic_merge, tr("Merge")) {
                val places = picked.map(document.layers::indexOf).sorted()
                if (places.last() - places.first() != places.size - 1) {
                    say(tr("Pick layers next to each other"))
                } else if (document.layers[places.first()].adjust != null) {
                    say(tr("The lowest layer only changes color, so there's nothing to merge into."))
                } else {
                    picked.drop(1).reversed().forEach(::mergeDown)
                    stopPickingLayers()
                }
            },
            iconTile(R.drawable.ic_trash, tr("Delete")) {
                if (picked.size >= document.layers.size) {
                    say(tr("An artwork needs at least one layer"))
                } else {
                    setEditingMask(false)
                    editLayers {
                        val first = document.layers.indexOf(picked.first())
                        document.layers.removeAll(picked.toSet())
                        document.activeLayer = document.layers[max(0, first - 1)].id
                    }
                    stopPickingLayers()
                }
            },
        ),
    )
}

@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.groupRow(group: LayerGroup, list: LinearLayout): View = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    background = rounded(ROAST, 10)
    setPadding(0, 0, dp(2), 0)
    // Dragging the handle carries the group header and all its layers together.
    val handle = ImageView(context).apply {
        setImageResource(R.drawable.ic_handle)
        contentDescription = tr("Reorder %1", group.name)
        setPadding(dp(6), dp(8), dp(6), dp(8))
    }
    val key = "g${group.id}"
    fun block() = (0 until list.childCount).map(list::getChildAt).filter { it.tag == key }
    var startY = 0f
    var scrolled = 0
    handle.setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = event.rawY
                scrolled = 0
                parent.requestDisallowInterceptTouchEvent(true)
                block().forEach { it.alpha = 0.8f; it.elevation = dp(4).toFloat() }
            }
            MotionEvent.ACTION_MOVE -> {
                scrolled += scrollWhileCarrying(list, event.rawY)
                val shift = event.rawY - startY + scrolled
                val carried = block()
                carried.forEach { it.translationY = shift }
                makeRoom(list, carried, shift)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val shift = event.rawY - startY + scrolled
                val dropped = event.actionMasked == MotionEvent.ACTION_UP
                // As with layers, the panel is rebuilt once this touch is delivered.
                handler.post {
                    if (dropped) dropBlock(list, key, shift)
                    refreshLayers()
                }
            }
        }
        true
    }
    addView(handle, LinearLayout.LayoutParams(dp(32), -1))
    setOnClickListener {
        group.collapsed = !group.collapsed
        markUnsaved()
        refreshLayers()
    }
    setOnLongClickListener {
        askForName(tr("Rename group"), group.name) { name ->
            editLayers(structural = false) { group.name = name }
            refreshLayers()
        }
        true
    }
    addView(
        label("${if (group.collapsed) "▸" else "▾"} ${group.name}"),
        LinearLayout.LayoutParams(0, -2, 1f),
    )
    addView(
        iconButton(if (group.visible) R.drawable.ic_visible else R.drawable.ic_hidden, tr("Show or hide %1", group.name)) {
            editLayers(structural = false) { group.visible = !group.visible }
            refreshLayers()
        },
    )
}

/**
 * Places the list block tagged [key] (a group with its layers, or one loose layer) wherever its
 * middle lands after moving [shift] pixels, among the other blocks.
 */
internal fun MainActivity.dropBlock(list: LinearLayout, key: String, shift: Float) {
    val spans = LinkedHashMap<String, Pair<Int, Int>>()
    for (index in 0 until list.childCount) {
        val view = list.getChildAt(index)
        val tag = view.tag as? String ?: continue
        val span = spans[tag]
        spans[tag] = if (span == null) view.top to view.bottom else min(span.first, view.top) to max(span.second, view.bottom)
    }
    val own = spans.remove(key) ?: return
    val middle = (own.first + own.second) / 2f + shift
    val order = spans.keys.toMutableList()
    order.add(spans.values.count { (it.first + it.second) / 2f < middle }, key)
    moveBlocks(order)
}

/** Puts the layers in the order of [order], blocks listed top first as the panel shows them. */
internal fun MainActivity.moveBlocks(order: List<String>) {
    val topFirst = order.flatMap { tag ->
        val id = tag.drop(1).toInt()
        if (tag[0] == 'g') document.layers.filter { it.groupId == id }.asReversed() else listOfNotNull(layerById(id))
    }
    val reordered = topFirst.asReversed()
    if (reordered.size != document.layers.size || reordered == document.layers) return
    editLayers {
        document.layers.clear()
        document.layers.addAll(reordered)
    }
    refreshLayers()
}

internal fun MainActivity.toggleGroup(layer: LayerInfo) {
    if (layer.groupId != 0) {
        val id = layer.groupId
        editLayers {
            document.layers.filter { it.groupId == id }.forEach { it.groupId = 0 }
            document.groups.removeAll { it.id == id }
        }
    } else {
        val index = document.layers.indexOf(layer)
        val below = document.layers.getOrNull(index - 1)
        val id = below?.groupId?.takeIf { it != 0 } ?: document.nextGroupId++
        editLayers {
            if (document.groups.none { it.id == id }) document.groups.add(LayerGroup(id, tr("Group %1", id)))
            layer.groupId = id
            below?.groupId = id
        }
    }
    refreshLayers()
}

internal fun MainActivity.setBlend(layer: LayerInfo, blend: Int) {
    editLayers(structural = false) { layerById(layer.id)?.blend = blend }
    refreshLayers()
}

/** Stays in the app's own window, so opening it never takes focus and flashes the screen. */
internal fun MainActivity.chooseBlend(anchor: View, layer: LayerInfo) {
    lateinit var list: PopupWindow
    val rows = column().apply {
        BLEND_GROUPS.forEachIndexed { group, indices ->
            if (group > 0) {
                addView(
                    View(context).apply { setBackgroundColor(SURFACE_RAISED) },
                    LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(8), dp(4), dp(8), dp(4)) },
                )
            }
            indices.forEach { index ->
                addView(
                    label(tr(BLEND_MODES[index]), 14f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minHeight = dp(40)
                        setPadding(dp(14), 0, dp(14), 0)
                        if (index == layer.blend) background = rounded(SURFACE_RAISED, 10)
                        setOnClickListener {
                            list.dismiss()
                            setBlend(layer, index)
                        }
                    },
                    LinearLayout.LayoutParams(-1, -2),
                )
            }
        }
    }
    val body = ScrollView(this).apply {
        background = rounded(SURFACE, 12)
        elevation = dp(8).toFloat()
        setPadding(dp(6), dp(6), dp(6), dp(6))
        addView(rows)
    }
    // Eighteen modes don't fit under the chip on every screen, so the list scrolls within what's left.
    val spot = IntArray(2).also(anchor::getLocationInWindow)
    // The chip sits low in the layers panel, so the list opens above it when that has more room.
    val room = max(window.decorView.height - spot[1] - anchor.height, spot[1]) - dp(16)
    body.measure(View.MeasureSpec.makeMeasureSpec(dp(BLEND_LIST_WIDTH), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
    list = PopupWindow(body, dp(BLEND_LIST_WIDTH), min(body.measuredHeight, max(room, dp(200)))).apply {
        isOutsideTouchable = true
        isClippingEnabled = true
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        elevation = dp(8).toFloat()
        showAsDropDown(anchor, 0, dp(4), Gravity.END)
    }
}

@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.layerRow(layer: LayerInfo, rows: List<View>, list: LinearLayout): View {
    val selected = layer.id == document.activeLayer
    val thumbnail = ImageView(this).apply {
        background = rounded(Color.WHITE, 4)
        scaleType = ImageView.ScaleType.CENTER_CROP
        contentDescription = tr("%1 preview", layer.name)
    }
    val adjust = layer.adjust
    if (adjust != null) {
        // An adjustment has no picture of its own: it shows what it does, and a tap opens it.
        thumbnail.background = rounded(SURFACE, 4)
        thumbnail.scaleType = ImageView.ScaleType.CENTER_INSIDE
        thumbnail.setImageResource(filterIcon(ADJUSTMENT_KINDS.first { it.id == adjust.kind }))
        thumbnail.contentDescription = tr("Edit %1", layer.name)
    } else {
        layerPreviews[layer.id]?.let(thumbnail::setImageBitmap)
        layerThumbnails[layer.id] = thumbnail
    }
    thumbnail.setOnClickListener {
        finishRename()
        if (adjust != null) {
            selectLayer(layer)
            openAdjustment()
        } else {
            toggleSolo(layer)
        }
    }
    val handle = ImageView(this).apply {
        setImageResource(R.drawable.ic_handle)
        contentDescription = tr("Reorder %1", layer.name)
        setPadding(dp(6), dp(10), dp(6), dp(10))
    }
    val content = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val highlighted = if (pickingLayers) layer.id in pickedLayers else selected
        background = rounded(if (highlighted) SELECTED else SURFACE_RAISED, 10)
        setPadding(dp(6), 0, dp(2), 0)
        setOnClickListener {
            finishRename()
            if (pickingLayers) {
                if (!pickedLayers.remove(layer.id)) pickedLayers.add(layer.id)
            } else {
                selectLayer(layer)
            }
            refreshLayers()
        }
        // A two-finger tap on the row changes its opacity by sliding on the canvas.
        var twoFingers = 0L
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) twoFingers = event.eventTime
                MotionEvent.ACTION_POINTER_UP -> if (twoFingers != 0L && event.eventTime - twoFingers < TWO_FINGER_TAP_MS) {
                    twoFingers = 0L
                    selectLayer(layer)
                    quickOpacity(layer)
                    return@setOnTouchListener true
                }
                MotionEvent.ACTION_DOWN -> twoFingers = 0L
            }
            false
        }
        addView(handle, LinearLayout.LayoutParams(dp(32), -1))
        addView(thumbnail, LinearLayout.LayoutParams(dp(THUMBNAIL_WIDTH), dp(THUMBNAIL_HEIGHT)))
        addView(
            if (renamingLayer == layer.id) renameField(layer) else layerName(layer, selected),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
        )
        if (layer.sketch) {
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_cube)
                    alpha = 0.7f
                    contentDescription = tr("3D layer")
                },
                LinearLayout.LayoutParams(dp(16), dp(16)).apply { setMargins(dp(4), 0, dp(4), 0) },
            )
        }
        // The lock sits with the layer's tools, and shows here only while it's on.
        if (layer.alphaLock) addView(iconButton(R.drawable.ic_lock, tr("Lock transparency")) { toggleAlphaLock(layer) })
        addView(
            iconButton(if (layer.visible) R.drawable.ic_visible else R.drawable.ic_hidden, tr("Show or hide %1", layer.name)) {
                editLayers(structural = false) { layer.visible = !layer.visible }
                refreshLayers()
            },
        )
        if (highlighted) {
            for (index in 0 until childCount) getChildAt(index).takeIf { it !== thumbnail && it !is EditText }?.darkened()
        }
    }
    val actions = LinearLayout(this).apply {
        fun action(icon: Int, name: String, color: Int, run: () -> Unit) = addView(
            iconButton(icon, name) { run() }.apply { background = rounded(color, 10) },
            LinearLayout.LayoutParams(dp(52), -1).apply { marginStart = dp(LAYER_GAP) },
        )
        action(R.drawable.ic_duplicate, tr("Duplicate"), COCOA) { duplicateLayer(layer) }
        action(R.drawable.ic_trash, tr("Delete"), DELETE_COLOR) { deleteLayer(layer) }
        layoutParams = FrameLayout.LayoutParams(-2, -1, Gravity.END)
    }
    val pickMark = ImageView(this).apply {
        setImageResource(R.drawable.ic_check_layers)
        scaleType = ImageView.ScaleType.CENTER
        layoutParams = FrameLayout.LayoutParams(dp(56), -1, Gravity.START)
    }
    val row = LayerRowFrame(this, content, actions, pickMark, dp(38))
    var startY = 0f
    var scrolled = 0
    fun lift(rawY: Float) {
        startY = rawY
        scrolled = 0
        row.parent?.requestDisallowInterceptTouchEvent(true)
        row.alpha = 0.8f
        row.elevation = dp(4).toFloat()
    }
    fun carry(rawY: Float) {
        scrolled += scrollWhileCarrying(list, rawY)
        row.translationY = rawY - startY + scrolled
        makeRoom(list, listOf(row), row.translationY)
    }
    fun drop(rawY: Float, dropped: Boolean) {
        val shift = rawY - startY + scrolled
        // The panel is rebuilt after this touch is delivered, not while the row being
        // dragged still holds it, which the scroll view can't take.
        handler.post { if (dropped) dropLayerRow(list, layer, row, shift) else refreshLayers() }
    }
    row.gestures = renamingLayer != layer.id
    row.canOpen = !pickingLayers
    row.onTouch = { openLayerRow?.takeIf { it !== row }?.close() }
    row.onOpen = { openLayerRow = row }
    row.onPick = { handler.post { pickLayer(layer) } }
    row.onHold = { handler.post { startRename(layer) } }
    row.onCarryStart = ::lift
    row.onCarry = ::carry
    row.onCarryEnd = ::drop
    handle.setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> lift(event.rawY)
            MotionEvent.ACTION_MOVE -> carry(event.rawY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drop(event.rawY, event.actionMasked == MotionEvent.ACTION_UP)
        }
        true
    }
    return row
}

/** While a row or a group is carried, the rows it passes slide aside to show where it will land. */
internal fun MainActivity.makeRoom(list: LinearLayout, carried: List<View>, shift: Float) {
    val first = carried.minOf { it.top }
    val last = carried.maxOf { it.bottom }
    val room = (last - first + dp(LAYER_GAP)).toFloat()
    val middle = (first + last) / 2f + shift
    for (index in 0 until list.childCount) {
        val row = list.getChildAt(index)
        if (row in carried) continue
        val center = (row.top + row.bottom) / 2f
        val target = when {
            row.top >= last && center < middle -> -room
            row.bottom <= first && center > middle -> room
            else -> 0f
        }
        if (row.translationY != target) row.animate().translationY(target).setDuration(120).start()
    }
}

/** Scrolls the list when a carried row nears its top or bottom, and returns how far it went. */
internal fun MainActivity.scrollWhileCarrying(list: LinearLayout, rawY: Float): Int {
    val scroller = list.parent as? ScrollView ?: return 0
    val at = IntArray(2).also(scroller::getLocationOnScreen)
    val edge = dp(36)
    val step = when {
        rawY < at[1] + edge -> -dp(10)
        rawY > at[1] + scroller.height - edge -> dp(10)
        else -> 0
    }
    val before = scroller.scrollY
    if (step != 0) scroller.scrollBy(0, step)
    return scroller.scrollY - before
}

/** Puts a carried layer where its middle landed, joining or leaving groups as dropLayer() decides. */
internal fun MainActivity.dropLayerRow(list: LinearLayout, layer: LayerInfo, row: View, shift: Float) {
    val middle = (row.top + row.bottom) / 2f + shift
    val others = (0 until list.childCount).map(list::getChildAt).filter { it !== row }
    val shown = others.mapNotNull { view ->
        layerRowIds[view]?.let { id -> ShownRow.Layer(id, layerById(id)?.groupId ?: 0) }
            ?: (view.tag as? String)?.takeIf { it.startsWith("g") }?.let { tag ->
                val id = tag.drop(1).toInt()
                ShownRow.Header(id, document.groups.firstOrNull { it.id == id }?.collapsed == true)
            }
    }
    val slot = others.count { (it.top + it.bottom) / 2f < middle }
    val before = document.layers.map { it.id }
    val (bottomFirst, group) = dropLayer(before, document.layers.associate { it.id to it.groupId }, layer.id, shown, slot)
    if (bottomFirst == before && group == layer.groupId) {
        refreshLayers()
        return
    }
    editLayers {
        val byId = document.layers.associateBy { it.id }
        document.layers.clear()
        document.layers.addAll(bottomFirst.mapNotNull(byId::get))
        layer.groupId = group
        // A group its last layer left goes too.
        document.groups.removeAll { candidate -> document.layers.none { it.groupId == candidate.id } }
    }
    refreshLayers()
}

/** Tapping the name of the layer you're on renames it right there; other taps pick the layer. */
internal fun MainActivity.layerName(layer: LayerInfo, selected: Boolean): View =
    label(if (layer.maskId != 0) "◐ ${layer.name}" else layer.name).let { name ->
        name.maxLines = 1
        name.ellipsize = android.text.TextUtils.TruncateAt.END
        val detail = listOfNotNull(
            BLEND_MODES[layer.blend].takeIf { layer.blend != 0 }?.let { tr(it) },
            "${(layer.opacity * 100).roundToInt()}%".takeIf { layer.opacity < 0.995f },
            tr("Reference").takeIf { layer.reference },
        )
        if (detail.isEmpty()) {
            name.setPadding(0, dp(12), 0, dp(12))
            return@let name
        }
        // A quiet second line sums up the layer, so you don't have to open it to know.
        column().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            addView(name)
            addView(
                label(detail.joinToString(" · "), 11f, name.currentTextColor).apply {
                    alpha = 0.7f
                    maxLines = 1
                },
            )
        }
    }.apply {
        setOnClickListener {
            when {
                pickingLayers -> {
                    if (!pickedLayers.remove(layer.id)) pickedLayers.add(layer.id)
                    refreshLayers()
                }
                selected -> startRename(layer)
                else -> {
                    finishRename()
                    selectLayer(layer)
                    refreshLayers()
                }
            }
        }
    }

internal fun MainActivity.renameField(layer: LayerInfo): EditText = EditText(this).apply {
    setText(layer.name)
    textSize = 14f
    setTextColor(TEXT_COLOR)
    setSingleLine()
    imeOptions = EditorInfo.IME_ACTION_DONE
    background = rounded(SURFACE, 6)
    setPadding(dp(6), dp(4), dp(6), dp(4))
    contentDescription = tr("Rename layer")
    renameInput = this
    setOnEditorActionListener { _, _, _ ->
        finishRename()
        true
    }
    post {
        requestFocus()
        selectAll()
        getSystemService(InputMethodManager::class.java)?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }
}

internal fun MainActivity.startRename(layer: LayerInfo) {
    if (pickingLayers) return
    finishRename()
    renamingLayer = layer.id
    // The panel takes keyboard focus only while a name is being typed.
    panel?.let {
        it.isFocusable = true
        it.update()
    }
    refreshLayers()
}

/** Keeps the typed name. Called on Done, on tapping elsewhere, and when the panel closes. */
internal fun MainActivity.finishRename() {
    val input = renameInput
    val id = renamingLayer
    renameInput = null
    renamingLayer = 0
    if (id == 0 || input == null) return
    getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
    panel?.let {
        it.isFocusable = false
        it.update()
    }
    val name = input.text.toString().trim()
    val layer = layerById(id)
    if (layer != null && name.isNotEmpty() && name != layer.name) {
        editLayers(structural = false) { layer.name = name }
    }
    refreshLayers()
}

internal fun MainActivity.requestLayerThumbnails() {
    val width = THUMBNAIL_WIDTH * 2
    val height = THUMBNAIL_HEIGHT * 2
    layerPreviews.keys.retainAll(document.layers.map { it.id }.toSet())
    document.layers.map { it.id }.forEach { id ->
        canvas.snapshot { engine ->
            val pixels = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readLayerThumbnail(engine, id, width, height, pixels)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            pixels.rewind()
            bitmap.copyPixelsFromBuffer(pixels)
            runOnUiThread {
                layerPreviews[id] = bitmap
                layerThumbnails[id]?.setImageBitmap(bitmap)
            }
        }
    }
}

internal fun MainActivity.addLayer(name: String? = null, sketch: Boolean = false) {
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    val id = document.nextLayerId++
    engineLayers.add(id)
    canvas.act {
        NativeEngine.createLayer(it, id)
        if (sketch) NativeEngine.makeSketch(it, id)
    }
    editLayers {
        val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
        document.layers.add(index, LayerInfo(id, name ?: tr("Layer %1", id), sketch = sketch))
        document.activeLayer = id
    }
    refreshLayers()
}

/** [change] adjusts the copy before it goes in, as one step. */
internal fun MainActivity.duplicateLayer(layer: LayerInfo, change: (LayerInfo) -> Unit = {}) {
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    setEditingMask(false)
    val id = document.nextLayerId++
    engineLayers.add(id)
    val mask = if (layer.maskId != 0) document.nextLayerId++ else 0
    if (mask != 0) engineLayers.add(mask)
    val sourceMask = layer.maskId
    canvas.act {
        NativeEngine.duplicateLayer(it, layer.id, id)
        if (mask != 0) NativeEngine.duplicateLayer(it, sourceMask, mask)
    }
    editLayers {
        val copy = layer.copy(id = id, name = tr("%1 copy", layer.name), file = null, maskId = mask, maskFile = null)
        change(copy)
        document.layers.add(document.layers.indexOf(layer) + 1, copy)
        document.activeLayer = id
    }
    refreshLayers()
}

internal fun MainActivity.mergeDown(layer: LayerInfo) {
    val index = document.layers.indexOf(layer)
    if (index == 0) {
        say(tr("There isn't a layer below this one"))
        return
    }
    val below = document.layers[index - 1]
    if (below.adjust != null) {
        say(tr("The layer below only changes color. Merge that one down first."))
        return
    }
    setEditingMask(false)
    canvas.act { NativeEngine.mergeLayerDown(it, layer.id, below.id) }
    editLayers(pixels = true) {
        document.layers.remove(layer)
        if (below.maskEnabled) below.maskId = 0
        below.sketch = false  // What's merged is paint.
        document.activeLayer = below.id
    }
    refreshLayers()
}

/** Merges every visible layer into the lowest one, in drawing order. Hidden layers stay as they are. */
internal fun MainActivity.mergeVisible() {
    val visible = document.layers.filter { it.visible }
    if (visible.size < 2) {
        say(tr("Show at least two layers to merge them"))
        return
    }
    if (visible.first().adjust != null) {
        say(tr("The lowest layer only changes color, so there's nothing to merge into."))
        return
    }
    // Hidden layers between them don't change the picture, so the visible ones gather together first.
    val base = document.layers.indexOf(visible.first())
    visible.drop(1).forEachIndexed { offset, layer -> moveLayerTo(layer.id, base + 1 + offset) }
    visible.drop(1).forEach { layer -> layerById(layer.id)?.let(::mergeDown) }
}

/** Shows only [layer], or brings the others back when it's already shown alone. */
internal fun MainActivity.toggleSolo(layer: LayerInfo) {
    val restore = soloRestore
    if (restore != null && soloLayer == layer.id) {
        soloRestore = null
        editLayers(structural = false) { document.layers.forEach { it.visible = it.id in restore } }
    } else {
        soloRestore = document.layers.filter { it.visible }.map { it.id }.toSet()
        soloLayer = layer.id
        editLayers(structural = false) { document.layers.forEach { it.visible = it.id == layer.id } }
        say(tr("Showing only this layer. Tap its picture again to bring the others back."))
    }
    refreshLayers()
}

internal fun MainActivity.moveLayerTo(id: Int, target: Int) {
    val layer = layerById(id) ?: return
    val to = target.coerceIn(0, document.layers.size - 1)
    if (to == document.layers.indexOf(layer)) return
    editLayers {
        document.layers.remove(layer)
        document.layers.add(to, layer)
    }
    refreshLayers()
}

internal fun MainActivity.deleteLayer(layer: LayerInfo) {
    if (document.layers.size == 1) {
        say(tr("An artwork needs at least one layer"))
        return
    }
    editingMask = false
    markMaskEditing()
    editLayers {
        val index = document.layers.indexOf(layer)
        document.layers.remove(layer)
        document.activeLayer = document.layers[max(0, index - 1)].id
    }
    refreshLayers()
}
