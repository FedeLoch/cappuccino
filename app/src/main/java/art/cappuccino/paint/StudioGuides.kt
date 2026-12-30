package art.cappuccino.paint

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import kotlin.math.abs
import kotlin.math.PI

// Guides over the canvas: figure, perspective, symmetry, and print. Part of MainActivity, which holds the state.

private const val ASSIST_KEY = "drawingAssist"
// Whether the figure guide stays over the canvas after its panel closes.
private const val FIGURE_KEEP = "figureKeep"

internal fun MainActivity.bodyPoints() = document.body.toFloatArray()

internal fun MainActivity.facePoints() = document.face.toFloatArray()

internal fun MainActivity.figureNotes() = if (figureFace) {
    if (document.face.size == FACE_POINTS * 2) analyzeFace(facePoints()) else emptyList()
} else {
    if (document.body.size == BODY_JOINTS * 2) analyzeBody(bodyPoints()) else emptyList()
}

/**
 * The figure guide and the 3D preview each draw in a window over the canvas. Both open with the
 * studio, before its toolbars, so panels and toolbars always sit above them.
 */
internal fun MainActivity.showGuideWindows() {
    figureWindow?.dismiss()
    modelWindow?.dismiss()
    correctionWindow?.dismiss()
    if (isDestroyed) return
    if (canvas.width == 0 || canvas.windowToken == null) {
        canvas.post { showGuideWindows() }
        return
    }
    fun cover(view: View) = PopupWindow(view, canvas.width, canvas.height).apply {
        isTouchable = false
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
    }
    val overlay = FigureOverlay(this, canvas::canvasToScreen)
    figureOverlay = overlay
    figureWindow = cover(overlay)
    val preview = ModelPreview(this, canvas::viewTransform) { floatArrayOf(modelView[3], modelView[4]) }
    modelPreview = preview
    modelWindow = cover(preview)
    val pins = CorrectionOverlay(this, canvas::canvasToScreen)
    correctionOverlay = pins
    correctionWindow = cover(pins)
    if (!guideWindowsFollow) {
        guideWindowsFollow = true
        // They keep covering the canvas when it changes size, as on turning the tablet.
        canvas.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            figureWindow?.update(0, 0, right - left, bottom - top)
            modelWindow?.update(0, 0, right - left, bottom - top)
            correctionWindow?.update(0, 0, right - left, bottom - top)
        }
    }
    showFigureGuide()
    showCorrections()
}

/** Draws the guide over the canvas when one is placed; it follows the view and stays while you draw. */
internal fun MainActivity.showFigureGuide() {
    val overlay = figureOverlay ?: return
    val editing = panelKey == "figure"
    // Shown while it's being edited; while drawing, only if you asked to keep it.
    val shown = editing || (preferences.getBoolean(FIGURE_KEEP, false) && panelKey != "model")
    overlay.body = document.body.takeIf { shown && it.size == BODY_JOINTS * 2 }?.toFloatArray()
    overlay.face = document.face.takeIf { shown && it.size == FACE_POINTS * 2 }?.toFloatArray()
    overlay.editing = editing
    overlay.showFace = figureFace
    overlay.landmarks = figureLandmarks && editing
    overlay.flagged = if (editing) figureNotes().filter { it.warning }.flatMap { it.joints }.toSet() else emptySet()
    overlay.invalidate()
}

internal fun MainActivity.openFigureGuide(face: Boolean = figureFace) {
    figureFace = face
    placeFigureIfMissing()
    showPanel("figure", figurePanel())
    canvas.guideTouch = ::figureTouch
    showFigureGuide()
}

internal fun MainActivity.placeFigureIfMissing() {
    if (figureFace && document.face.size != FACE_POINTS * 2) {
        document.face = defaultFace(document.width, document.height).toList()
        markUnsaved()
    }
    if (!figureFace && document.body.size != BODY_JOINTS * 2) {
        document.body = defaultBody(document.width, document.height).toList()
        markUnsaved()
    }
}

internal fun MainActivity.stopEditingFigure() {
    canvas.guideTouch = null
    draggedPoint = -1
    canvas.post { showFigureGuide() }
}

internal fun MainActivity.figurePanel(): View = column().apply {
    addView(label(tr("Figure guide"), 16f))
    gapped(
        segmented(listOf(tr("Body"), tr("Face")), if (figureFace) 1 else 0) { index ->
            figureFace = index == 1
            placeFigureIfMissing()
            showFigureGuide()
            rerender("figure", ::figurePanel)
        },
    )
    gapped(
        label(
            if (figureFace) {
                tr("Drag the points onto the face: top of the head, chin, eyes, nose, and mouth. Drag inside the oval to move it all.")
            } else {
                tr("Drag the points onto your figure. Drag the hips to move it all.")
            },
            12f, MUTED_TEXT,
        ),
    )
    figureNotes().forEach { note -> gapped(noteRow(note)) }
    gapped(
        wrapRow(
            listOfNotNull(
                smallChip(tr("Landmarks"), figureLandmarks) {
                    figureLandmarks = !figureLandmarks
                    showFigureGuide()
                    rerender("figure", ::figurePanel)
                }.takeIf { !figureFace },
                smallChip(tr("Keep showing"), preferences.getBoolean(FIGURE_KEEP, false)) {
                    preferences.edit().putBoolean(FIGURE_KEEP, !preferences.getBoolean(FIGURE_KEEP, false)).apply()
                    rerender("figure", ::figurePanel)
                },
            ),
        ),
    )
    gapped(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                smallChip(tr("3D")) {
                    closePanel()
                    openModel(if (figureFace) 1 else 0, match = true)
                },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) },
            )
            addView(
                smallChip(tr("Remove")) {
                    if (figureFace) document.face = emptyList() else document.body = emptyList()
                    markUnsaved()
                    closePanel()
                    showFigureGuide()
                },
            )
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(smallChip(tr("Done"), main = true) { closePanel() })
        },
    )
}

/** A note with a small dot: the accent for what to look at, quiet for what's fine. */
internal fun MainActivity.noteRow(note: FigureNote): View = LinearLayout(this).apply {
    addView(
        View(context).apply { background = rounded(if (note.warning) ACCENT else MUTED_TEXT, 4) },
        LinearLayout.LayoutParams(dp(8), dp(8)).apply {
            topMargin = dp(6)
            marginEnd = dp(8)
        },
    )
    addView(
        label(tr(note.text, *note.values.map { tr(it) }.toTypedArray()), 13f),
        LinearLayout.LayoutParams(0, -2, 1f),
    )
}

/** Drags guide points while the panel is open; touches away from them still draw. */
internal fun MainActivity.figureTouch(event: MotionEvent): Boolean {
    val overlay = figureOverlay ?: return false
    val spot = canvas.screenToCanvas(event.x, event.y)
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            val hit = overlay.pointAt(event.x, event.y)
            draggedPoint = when {
                hit >= 0 -> hit
                figureFace && insideFace(spot) -> FACE_POINTS
                else -> return false
            }
            dragSpot = spot
        }
        MotionEvent.ACTION_MOVE -> {
            if (draggedPoint < 0 || event.pointerCount > 1) return true
            val dx = spot[0] - dragSpot[0]
            val dy = spot[1] - dragSpot[1]
            dragSpot = spot
            if (figureFace) {
                val points = facePoints()
                for (index in 0 until FACE_POINTS) {
                    if (draggedPoint == FACE_POINTS || draggedPoint == index) {
                        points[index * 2] += dx
                        points[index * 2 + 1] += dy
                    }
                }
                document.face = points.toList()
            } else {
                val points = bodyPoints()
                moveJoint(points, draggedPoint, dx, dy)
                document.body = points.toList()
            }
            showFigureGuide()
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            if (draggedPoint >= 0) {
                draggedPoint = -1
                markUnsaved()
                rerender("figure", ::figurePanel)
                showFigureGuide()
            }
        }
    }
    return true
}

internal fun MainActivity.insideFace(spot: FloatArray): Boolean {
    if (document.face.size != FACE_POINTS * 2) return false
    val points = facePoints().copyOf(FACE_POINTS * 2 + 2)
    points[FACE_POINTS * 2] = spot[0]
    points[FACE_POINTS * 2 + 1] = spot[1]
    val (down, across) = facePlace(points, FACE_POINTS)
    return down in 0f..1f && abs(across) < 0.37f
}

internal fun MainActivity.pushFigure() {
    val figure = document.figure
    canvas.act {
        if (figure.size == 3) {
            NativeEngine.setFigureGuide(it, figure[0], figure[1], figure[2])
        } else {
            NativeEngine.setFigureGuide(it, 0f, 0f, 0f)
        }
    }
}

internal fun MainActivity.setFigure(heads: Float) {
    val height = document.height.toFloat()
    document.figure = if (heads <= 0f) {
        emptyList()
    } else {
        listOf(document.figure.getOrElse(0) { height * 0.08f }, document.figure.getOrElse(1) { height * 0.92f }, heads)
    }
    pushFigure()
    markUnsaved()
    rerender("view", ::viewPanel)
}

@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.showFigureHandles() {
    if (document.figure.size != 3) return
    val size = dp(36)
    for (index in 0..1) {
        val handle = View(this).apply {
            background = rounded(0xFF1D9E75.toInt(), 18).apply { setStroke(dp(3), TEXT_COLOR) }
            contentDescription = if (index == 0) tr("Top of head") else tr("Bottom of feet")
        }
        val window = PopupWindow(handle, size, size).apply { isClippingEnabled = false }
        handle.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                val y = canvas.screenToCanvas(event.rawX, event.rawY)[1]
                document.figure = document.figure.toMutableList().also { it[index] = y }
                pushFigure()
                val spot = figureSpot(index)
                window.update(spot[0], spot[1], -1, -1)
            } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                markUnsaved()
            }
            true
        }
        val spot = figureSpot(index)
        window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0], spot[1])
        figureHandles.add(window)
    }
}

internal fun MainActivity.figureSpot(index: Int): IntArray {
    val point = canvas.canvasToScreen(document.width * 0.95f, document.figure[index])
    return intArrayOf(point[0].toInt() - dp(18), point[1].toInt() - dp(18))
}

internal fun MainActivity.viewPanel(): View = column().apply {
    addView(label(tr("Art direction"), 16f))
    gapped(label(tr("Check your image"), 12f, MUTED_TEXT))
    gapped(
        tileGrid(
            VIEW_CHECKS.map { (mode, name, _) ->
                smallChip(tr(name), viewMode == mode) {
                    viewMode = mode
                    applyViewOptions()
                }
            },
            columns = 3,
        ),
    )
    VIEW_CHECKS.first { it.first == viewMode }.third.takeIf { it.isNotEmpty() }?.let { gapped(label(tr(it), 12f, MUTED_TEXT)) }
    addView(
        tileGrid(
            listOf(
                smallChip(tr("Small view"), smallView != null) {
                    toggleSmallView()
                    rerender("view", ::viewPanel)
                }.apply { tooltipText = tr("The whole drawing in a corner while you work up close") },
                smallChip(tr("Flip canvas")) { canvas.flip() }.apply { tooltipText = tr("A fresh look at your drawing") },
            ),
            columns = 2,
        ),
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) },
    )
    gapped(label(tr("Composition"), 12f, MUTED_TEXT))
    gapped(
        wrapRow(
            GUIDES.mapIndexed { index, name ->
                smallChip(if (name == "None") tr("Off") else tr(name), guide == index) {
                    guide = index
                    applyViewOptions()
                }
            },
        ),
    )
    if (GUIDES[guide] == "Frames") {
        gapped(
            actionRow(R.drawable.ic_transform, tr("Enlarge a frame"), tr("Continue one thumbnail on its own canvas")) { chooseFrame() },
        )
    }
    gapped(label(tr("Perspective"), 12f, MUTED_TEXT))
    addView(segmented(listOf(tr("Off"), tr("1 point"), tr("2 points"), tr("3 points")), document.perspective.size / 2) {
        setPerspectiveCount(it)
    }.explainedOptions(tr("Perspective")))
    gapped(label(tr("Symmetry"), 12f, MUTED_TEXT))
    addView(segmented(listOf(tr("Off"), "↔", "↕", "✛", "✺"), document.symmetry) { setSymmetry(it) }.explainedOptions(tr("Symmetry")))
    // Only a guide that strokes can follow brings it up.
    if (document.perspective.isNotEmpty() || GUIDES[guide] == "Grid" || GUIDES[guide] == "Isometric") {
        gapped(label(tr("Drawing assist"), 12f, MUTED_TEXT))
        addView(
            segmented(listOf(tr("Off"), tr("On")), if (preferences.getBoolean(ASSIST_KEY, false)) 1 else 0) {
                preferences.edit().putBoolean(ASSIST_KEY, it == 1).apply()
                applyAssist()
                rerender("view", ::viewPanel)
            }.explainedOptions(tr("Drawing assist")),
        )
    }
    gapped(label(tr("Light direction"), 12f, MUTED_TEXT))
    addView(segmented(Light.entries.map { tr(it.label) }, document.light.ordinal) {
        document.light = Light.entries[it]
        markUnsaved()
        rerender("view", ::viewPanel)
    })
    gapped(label(tr("Figure height"), 12f, MUTED_TEXT))
    val figures = listOf(0f, 6f, 7.5f, 8f)
    addView(
        segmented(
            listOf(tr("Off"), tr("6 heads"), tr("7.5 heads"), tr("8 heads")),
            figures.indexOf(document.figure.getOrElse(2) { 0f }).coerceAtLeast(0),
        ) { setFigure(figures[it]) },
    )
    if (document.perspective.isNotEmpty() || document.figure.isNotEmpty() || document.symmetry != 0) {
        gapped(label(tr("Drag the circles to place your guides."), 12f, MUTED_TEXT))
    }
    document.print?.let { print ->
        gapped(label(tr("Book cover"), 12f, MUTED_TEXT))
        val shown = preferences.getBoolean("printGuides", true)
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(print.describe(), 13f), LinearLayout.LayoutParams(0, -2, 1f))
                addView(
                    smallChip(if (shown) tr("Hide guides") else tr("Show guides"), shown) {
                        preferences.edit().putBoolean("printGuides", !shown).apply()
                        closePanel()
                        showPrintGuides()
                        // Puts the toolbars back above the guides.
                        rebuildChrome()
                        showPanel("view", viewPanel())
                    },
                )
            },
        )
    }
    gapped(label(tr("These change your view only, never your artwork."), 12f, MUTED_TEXT))
}

/** Shows the trim, bleed, safe areas, and spine of a book cover over the canvas. */
internal fun MainActivity.showPrintGuides() {
    printWindow?.dismiss()
    printWindow = null
    printOverlay = null
    val print = document.print ?: return
    if (isDestroyed || !preferences.getBoolean("printGuides", true)) return
    if (canvas.width == 0 || canvas.windowToken == null) {
        canvas.post { showPrintGuides() }
        return
    }
    val overlay = PrintGuideOverlay(this, print, document.width, document.height, canvas::canvasToScreen)
    printOverlay = overlay
    printWindow = PopupWindow(overlay, canvas.width, canvas.height).apply {
        isTouchable = false
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
    }
}

internal fun MainActivity.setSymmetry(mode: Int) {
    document.symmetry = mode
    if (document.symmetryCenter.size != 2) {
        document.symmetryCenter = listOf(document.width / 2f, document.height / 2f)
    }
    pushSymmetry()
    markUnsaved()
    if (panelKey == "view") {
        closePanel()
        showPanel("view", viewPanel())
    }
}

internal fun MainActivity.pushSymmetry() {
    val mode = document.symmetry
    val center = document.symmetryCenter.takeIf { it.size == 2 } ?: listOf(0f, 0f)
    canvas.act { NativeEngine.setSymmetry(it, mode, center[0], center[1]) }
}

@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.showSymmetryHandle() {
    if (document.symmetry == 0) return
    val handle = View(this).apply {
        background = rounded(ACCENT, 18).apply { setStroke(dp(3), Color.WHITE) }
        contentDescription = tr("Symmetry center")
    }
    val window = PopupWindow(handle, dp(36), dp(36)).apply { isClippingEnabled = false }
    handle.setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val point = canvas.screenToCanvas(event.rawX, event.rawY)
                document.symmetryCenter = listOf(point[0], point[1])
                pushSymmetry()
                positionHandles()
            }
            MotionEvent.ACTION_UP -> markUnsaved()
        }
        true
    }
    val spot = symmetrySpot()
    window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0], spot[1])
    symmetryHandle = window
}

internal fun MainActivity.symmetrySpot(): IntArray {
    val center = canvas.canvasToScreen(document.symmetryCenter[0], document.symmetryCenter[1])
    return intArrayOf(center[0].toInt() - dp(18), center[1].toInt() - dp(18))
}

internal fun MainActivity.setPerspectiveCount(count: Int) {
    val kept = document.perspective.take(count * 2)
    document.perspective = kept + defaultVanishingPoints(count, document.width, document.height).drop(kept.size)
    perspectiveLog.reset()
    pushPerspective()
    markUnsaved()
    rerender("view", ::viewPanel)
}

internal fun MainActivity.pushPerspective() {
    val points = document.perspective.toFloatArray()
    canvas.snapGuides = document.perspective
    canvas.act { NativeEngine.setPerspective(it, points) }
}

@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.showHandles() {
    val size = dp(36)
    val colors = listOf(ACCENT, 0xFF1D9E75.toInt(), 0xFF534AB7.toInt())
    for (index in 0 until document.perspective.size / 2) {
        val handle = View(this).apply {
            background = rounded(colors[index], 18).apply { setStroke(dp(3), TEXT_COLOR) }
            contentDescription = tr("Vanishing point %1", index + 1)
        }
        val window = PopupWindow(handle, size, size).apply { isClippingEnabled = false }
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val point = canvas.screenToCanvas(event.rawX, event.rawY)
                    document.perspective = document.perspective.toMutableList().also {
                        it[index * 2] = point[0]
                        it[index * 2 + 1] = point[1]
                    }
                    pushPerspective()
                    positionHandles()
                }
                MotionEvent.ACTION_UP -> {
                    perspectiveLog.reset()
                    markUnsaved()
                }
            }
            true
        }
        val spot = handleSpot(index)
        window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0], spot[1])
        perspectiveHandles.add(window)
    }
}

internal fun MainActivity.handleSpot(index: Int): IntArray {
    val center = canvas.canvasToScreen(document.perspective[index * 2], document.perspective[index * 2 + 1])
    return intArrayOf(center[0].toInt() - dp(18), center[1].toInt() - dp(18))
}

internal fun MainActivity.positionHandles() {
    perspectiveHandles.forEachIndexed { index, window ->
        val spot = handleSpot(index)
        window.update(spot[0], spot[1], -1, -1)
    }
    symmetryHandle?.let { window ->
        val spot = symmetrySpot()
        window.update(spot[0], spot[1], -1, -1)
    }
}

internal fun MainActivity.hideHandles() {
    perspectiveHandles.forEach { it.dismiss() }
    perspectiveHandles.clear()
    figureHandles.forEach { it.dismiss() }
    figureHandles.clear()
    symmetryHandle?.dismiss()
    symmetryHandle = null
}

internal fun MainActivity.checkPerspective(path: FloatArray) {
    val drift = strokeDrift(path, document.perspective) ?: return
    perspectiveLog.add(drift, floatArrayOf(path[0], path[1], path[path.size - 2], path[path.size - 1]))
    if (drift > PERSPECTIVE_TOLERANCE) {
        unreadTips = true
        companion.mood = Mood.TIP
    }
}

/** Drawing Assist follows whichever guides are on: perspective, the grid, or the isometric guide. */
internal fun MainActivity.applyAssist() {
    canvas.assistDirections = if (preferences.getBoolean(ASSIST_KEY, false)) ::assistDirections else null
}

internal fun MainActivity.assistDirections(x: Float, y: Float): FloatArray {
    val directions = ArrayList<Float>()
    val points = document.perspective
    for (index in 0 until points.size / 2) directions += kotlin.math.atan2(points[index * 2 + 1] - y, points[index * 2] - x)
    // One point perspective also draws flat across and straight up; two point, straight up.
    if (points.size == 2) directions += listOf(0f, (PI / 2).toFloat())
    if (points.size == 4) directions += (PI / 2).toFloat()
    when (GUIDES.getOrNull(guide)) {
        "Grid" -> directions += listOf(0f, (PI / 2).toFloat())
        "Isometric" -> directions += listOf((PI / 6).toFloat(), (5 * PI / 6).toFloat(), (PI / 2).toFloat())
    }
    return directions.distinct().toFloatArray()
}

internal fun MainActivity.applyViewOptions() {
    val mode = viewMode
    val lines = guide
    val frames = thumbnailFrames(document.width, document.height).flatMap { it.toList() }.toFloatArray()
    canvas.act {
        NativeEngine.setFrames(it, frames)
        NativeEngine.setViewOptions(it, mode, lines)
    }
    rerender("view", ::viewPanel)
}
