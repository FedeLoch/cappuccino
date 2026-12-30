package art.cappuccino.paint

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Transform, warp, liquify, clone, and copy. Part of MainActivity, which holds the state.

private const val CLONE_START_DP = 140

/** Bends the active layer with a 4 by 4 grid over its drawing. */
internal fun MainActivity.startWarp() {
    val layer = activeLayer() ?: return
    if (onAdjustment()) return
    closePanel()
    setEditingMask(false)
    canvas.act { engine ->
        val box = NativeEngine.layerBounds(engine, layer.id)
        runOnUiThread { if (box == null) say(tr("This layer is empty")) else beginWarp(layer, box) }
    }
}

internal fun MainActivity.beginWarp(layer: LayerInfo, drawn: IntArray) {
    // A little room around the drawing, so its edges bend too.
    val margin = max(16, max(drawn[2] - drawn[0], drawn[3] - drawn[1]) / 25)
    val left = max(0, drawn[0] - margin).toFloat()
    val top = max(0, drawn[1] - margin).toFloat()
    val right = min(document.width, drawn[2] + margin).toFloat()
    val bottom = min(document.height, drawn[3] + margin).toFloat()
    warpValues[0] = left
    warpValues[1] = top
    warpValues[2] = right
    warpValues[3] = bottom
    for (row in 0 until 4) {
        for (column in 0 until 4) {
            warpValues[4 + (row * 4 + column) * 2] = left + (right - left) * column / 3f
            warpValues[4 + (row * 4 + column) * 2 + 1] = top + (bottom - top) * row / 3f
        }
    }
    val values = warpValues.copyOf()
    canvas.act {
        NativeEngine.beginLiquify(it, layer.id)
        NativeEngine.warp(it, values)
    }
    val controls = FloatArray(32)
    val overlay = WarpOverlay(this, canvas::canvasToScreen, controls)
    warpValues.copyInto(controls, 0, 4, 36)
    warpOverlay = overlay
    warpWindow = PopupWindow(overlay, canvas.width, canvas.height).apply {
        isTouchable = false
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
    }
    val bar = pill().apply {
        setPadding(dp(14), dp(4), dp(6), dp(4))
        addView(label(tr("Drag the points to bend the layer"), 13f))
        addView(chip(tr("Cancel")) { finishWarp(keep = false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        addView(chip(tr("Done"), main = true) { finishWarp(keep = true) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
    }
    warpBar = PopupWindow(bar, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
    }
    var dragged = -1
    canvas.guideTouch = { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> dragged = overlay.pointAt(event.x, event.y)
            MotionEvent.ACTION_MOVE -> if (dragged >= 0 && event.pointerCount == 1) {
                val spot = canvas.screenToCanvas(event.x, event.y)
                controls[dragged * 2] = spot[0]
                controls[dragged * 2 + 1] = spot[1]
                controls.copyInto(warpValues, 4)
                val bent = warpValues.copyOf()
                canvas.act { NativeEngine.warp(it, bent) }
                overlay.invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragged = -1
        }
        // A pen only moves points while warping; fingers away from the points pan and zoom as usual.
        dragged >= 0 || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER
    }
}

internal fun MainActivity.finishWarp(keep: Boolean) {
    canvas.guideTouch = null
    canvas.act { if (keep) NativeEngine.commitLiquify(it) else NativeEngine.cancelLiquify(it) }
    if (keep) {
        history.record(Edit.Stroke)
        markUnsaved()
    }
    warpWindow?.dismiss()
    warpBar?.dismiss()
    warpWindow = null
    warpBar = null
    warpOverlay = null
}

/** Cut, copy, and paste, opened by swiping three fingers down. */
internal fun MainActivity.showCopyMenu(x: Float, y: Float) {
    copyWindow?.dismiss()
    val layer = activeLayer() ?: return
    fun act(name: String, work: () -> Unit) = chip(tr(name)) {
        copyWindow?.dismiss()
        copyWindow = null
        work()
    }
    val bar = pill().apply {
        setPadding(dp(8), dp(6), dp(8), dp(6))
        val actions = buildList {
            add(act("Cut") { copyPixels(cut = true, merged = false) })
            add(act("Copy") { copyPixels(cut = false, merged = false) })
            add(act("Copy all") { copyPixels(cut = false, merged = true) })
            add(act("Duplicate") { duplicateLayer(layer) })
            add(act("Cut & paste") { copyPixels(cut = true, merged = false) { pastePixels() } })
            if (clipboardFull) add(act("Paste") { pastePixels() })
        }
        actions.forEachIndexed { index, view ->
            addView(view, LinearLayout.LayoutParams(-2, -2).apply { if (index > 0) marginStart = dp(6) })
        }
    }
    val holder = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(bar)
    }
    holder.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    val width = min(holder.measuredWidth, canvas.width - dp(16))
    copyWindow = PopupWindow(holder, width, holder.measuredHeight, true).apply {
        isOutsideTouchable = true
        val left = (x - width / 2f).toInt().coerceIn(dp(8), max(dp(8), canvas.width - width - dp(8)))
        val top = (y - holder.measuredHeight - dp(24)).toInt().coerceAtLeast(dp(8))
        showAtLocation(canvas, Gravity.NO_GRAVITY, left, top)
    }
}

/** Copies the selection, or the whole layer, into the clipboard, then runs [then] if it held anything. */
internal fun MainActivity.copyPixels(cut: Boolean, merged: Boolean, then: () -> Unit = {}) {
    if (!merged && onAdjustment(strokesToo = !cut)) return
    canvas.act { engine ->
        val copied = NativeEngine.copyToClipboard(engine, cut, merged)
        runOnUiThread {
            if (!copied) {
                say(tr("There's nothing here to copy"))
                return@runOnUiThread
            }
            clipboardFull = true
            if (cut) {
                history.record(Edit.Stroke)
                markUnsaved()
            }
            say(tr(if (cut) "Cut" else "Copied"))
            then()
        }
    }
}

/** Puts what was copied on a new layer above this one, where it was. */
internal fun MainActivity.pastePixels() {
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    setEditingMask(false)
    val id = document.nextLayerId++
    engineLayers.add(id)
    canvas.act { NativeEngine.pasteClipboard(it, id) }
    editLayers {
        val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
        document.layers.add(index, LayerInfo(id, tr("Pasted %1", id)))
        document.activeLayer = id
    }
    refreshLayers()
}

/** Shows where the clone tool copies from; drag the ring to move it. */
internal fun MainActivity.showCloneRing() {
    if (cloneWindow != null) return
    if (canvas.width == 0 || canvas.windowToken == null) {
        canvas.post { if (canvas.brushKind.mode == BrushMode.CLONE) showCloneRing() }
        return
    }
    if (canvas.cloneSource == null) {
        val middle = canvas.screenToCanvas(canvas.width / 2f - dp(CLONE_START_DP), canvas.height / 2f)
        canvas.cloneSource = middle
    }
    val ring = CloneRing(this, canvas::canvasToScreen) { canvas.cloneSource }
    cloneRing = ring
    cloneWindow = PopupWindow(ring, canvas.width, canvas.height).apply {
        isTouchable = false
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
    }
    canvas.onCloneMoved = { x, y ->
        runOnUiThread {
            // The source keeps its distance from the brush, so it travels with each stroke.
            val offsetKept = canvas.cloneSource
            if (offsetKept != null) {
                offsetKept[0] = x
                offsetKept[1] = y
            }
            ring.invalidate()
        }
    }
    var dragging = false
    canvas.guideTouch = { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> dragging = ring.near(event.x, event.y)
            MotionEvent.ACTION_MOVE -> if (dragging) {
                canvas.cloneSource = canvas.screenToCanvas(event.x, event.y)
                ring.invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        dragging
    }
}

internal fun MainActivity.hideCloneRing() {
    val window = cloneWindow ?: return
    window.dismiss()
    cloneWindow = null
    cloneRing = null
    canvas.onCloneMoved = null
    canvas.guideTouch = null
}

internal fun MainActivity.finishTransform(keep: Boolean) {
    hideTransformHandles()
    canvas.endTransform(keep)
    if (keep) {
        history.record(Edit.Stroke)
        markUnsaved()
    }
    transformControls?.dismiss()
}

internal fun MainActivity.startLiquify() {
    val layer = activeLayer() ?: return
    if (onAdjustment()) return
    closePanel()
    setEditingMask(false)
    canvas.liquifyTool = 0
    canvas.act { NativeEngine.beginLiquify(it, layer.id) }
    val ring = BrushRing(this)
    liquifyRing = ring
    liquifyRingWindow = PopupWindow(ring, canvas.width, canvas.height).apply {
        isTouchable = false
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
    }
    val holder = FrameLayout(this)
    fun build() {
        holder.removeAllViews()
        holder.addView(
            pill().apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(4), dp(8), dp(4))
                addView(
                    segmented(LIQUIFY_TOOLS.map { tr(it) }, canvas.liquifyTool) {
                        canvas.liquifyTool = it
                        build()
                    },
                    LinearLayout.LayoutParams(dp(280), -2),
                )
                addView(
                    SeekBar(context).apply {
                        max = 100
                        progress = (canvas.liquifyStrength * 100).roundToInt()
                        progressTintList = ColorStateList.valueOf(SELECTED)
                        thumbTintList = ColorStateList.valueOf(SELECTED)
                        contentDescription = tr("Strength")
                        onChange { canvas.liquifyStrength = max(it, 5) / 100f }
                    },
                    LinearLayout.LayoutParams(dp(120), -2),
                )
                addView(chip(tr("Cancel")) { finishLiquify(keep = false) })
                addView(
                    chip(tr("Done"), main = true) { finishLiquify(keep = true) },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
                )
            },
        )
    }
    build()
    liquifyControls = PopupWindow(holder, -2, -2).apply {
        showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
    }
    say(tr("Push the image with your pen. Your size slider sets the brush."), long = true)
}

internal fun MainActivity.showLiquifyRing(x: Float, y: Float, radius: Float) {
    liquifyRing?.move(x, y, radius)
}

internal fun MainActivity.finishLiquify(keep: Boolean) {
    canvas.liquifyTool = -1
    canvas.act { if (keep) NativeEngine.commitLiquify(it) else NativeEngine.cancelLiquify(it) }
    if (keep) {
        history.record(Edit.Stroke)
        markUnsaved()
    }
    liquifyControls?.dismiss()
    liquifyControls = null
    liquifyRingWindow?.dismiss()
    liquifyRingWindow = null
    liquifyRing = null
}

internal fun MainActivity.startTransform() {
    val layer = activeLayer() ?: return
    if (onAdjustment()) return
    closePanel()
    setEditingMask(false)
    canvas.beginTransform(layer.id)
    distorting = false
    val controls = pill().apply {
        lateinit var distort: android.widget.TextView
        distort = chip(tr("Distort")) {
            distorting = !distorting
            distort.isSelected = distorting
            distort.background = rounded(if (distorting) SELECTED else SURFACE_RAISED, 20)
            distort.setTextColor(if (distorting) SURFACE else TEXT_COLOR)
            say(if (distorting) tr("Drag a corner to bend the layer into perspective.") else tr("Drag a corner to resize."))
        }
        addView(distort)
        addView(
            chip(tr("Warp")) {
                finishTransform(keep = false)
                startWarp()
            },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
        )
        addView(chip(tr("Cancel")) { finishTransform(keep = false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        addView(
            chip(tr("Done"), main = true) { finishTransform(keep = true) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
        )
    }
    transformControls = PopupWindow(controls, -2, -2).apply {
        showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
    }
    say(tr("Drag to move. Drag a corner to resize. Pinch to rotate."))
    showTransformHandles(layer.id)
}

/** Finds what's drawn on the layer, so its corners can carry handles that work with a pen. */
internal fun MainActivity.showTransformHandles(layer: Int) {
    val width = TEXT_FIND_WIDTH
    val height = max(1, width * document.height / document.width)
    canvas.snapshot { engine ->
        val small = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readLayerThumbnail(engine, layer, width, height, small)
        small.rewind()
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (small.get((y * width + x) * 4 + 3).toInt() and 0xFF <= 8) continue
                left = min(left, x)
                right = max(right, x + 1)
                top = min(top, y)
                bottom = max(bottom, y + 1)
            }
        }
        if (right < 0) return@snapshot
        val scale = document.width / width.toFloat()
        val corners = floatArrayOf(
            left * scale, top * scale, right * scale, top * scale,
            right * scale, bottom * scale, left * scale, bottom * scale,
        )
        runOnUiThread { if (!isDestroyed && canvas.transformMode) placeTransformHandles(corners) }
    }
}

internal fun MainActivity.placeTransformHandles(corners: FloatArray) {
    hideTransformHandles()
    transformCorners = corners
    val size = dp(36)
    for (corner in 0 until 4) {
        val handle = View(this).apply {
            background = quietHandle()
            contentDescription = tr("Resize")
        }
        val window = PopupWindow(handle, size, size).apply { isClippingEnabled = false }
        var lastDistance = 0f
        var startX = 0f
        var startY = 0f
        var startSpot = floatArrayOf(0f, 0f)
        handle.setOnTouchListener { _, event ->
            if (distorting) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.rawX
                        startY = event.rawY
                        startSpot = canvas.transformedToScreen(corners[corner * 2], corners[corner * 2 + 1])
                    }
                    MotionEvent.ACTION_MOVE -> canvas.moveTransformCorner(
                        corners, corner, startSpot[0] + event.rawX - startX, startSpot[1] + event.rawY - startY,
                    )
                }
                return@setOnTouchListener true
            }
            val across = (corner + 2) % 4
            val anchor = canvas.transformedToScreen(corners[across * 2], corners[across * 2 + 1])
            val distance = kotlin.math.hypot(event.rawX - anchor[0], event.rawY - anchor[1])
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> lastDistance = distance
                MotionEvent.ACTION_MOVE -> if (lastDistance > 1f && distance > 1f) {
                    canvas.scaleTransform(distance / lastDistance, anchor[0], anchor[1])
                    lastDistance = distance
                }
            }
            true
        }
        val spot = canvas.transformedToScreen(corners[corner * 2], corners[corner * 2 + 1])
        window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0].toInt() - size / 2, spot[1].toInt() - size / 2)
        transformHandles.add(window)
    }
}

/** Moves one corner of the transform by a distance on screen, as dragging it in Distort does. */
internal fun MainActivity.bendTransform(corner: Int, dx: Float, dy: Float) {
    val corners = transformCorners ?: return
    val spot = canvas.transformedToScreen(corners[corner * 2], corners[corner * 2 + 1])
    canvas.moveTransformCorner(corners, corner, spot[0] + dx, spot[1] + dy)
}

internal fun MainActivity.moveTransformHandles() {
    val corners = transformCorners ?: return
    val size = dp(36)
    transformHandles.forEachIndexed { corner, window ->
        val spot = canvas.transformedToScreen(corners[corner * 2], corners[corner * 2 + 1])
        window.update(spot[0].toInt() - size / 2, spot[1].toInt() - size / 2, -1, -1)
    }
}

internal fun MainActivity.hideTransformHandles() {
    transformHandles.forEach { it.dismiss() }
    transformHandles.clear()
    transformCorners = null
}
