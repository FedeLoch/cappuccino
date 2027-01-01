package art.cappuccino.paint

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import java.nio.ByteOrder
import kotlin.math.hypot
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// 3D models to draw from. Part of MainActivity, which holds the state.

private const val MODEL_FILE_LIMIT = 40 * 1024 * 1024
// The 3D preview's longest side, so turning the model stays smooth, and lighter while dragging.
private const val MODEL_PREVIEW_SIZE = 1024
private const val MODEL_DRAG_PREVIEW_SIZE = 480
// How long a slider rests before the model is drawn into its layer.
private const val MODEL_SETTLE_MS = 300L

/** How tall a shape starts out, as a share of the canvas. */
internal fun MainActivity.modelShare(shape: Int) = when (shape) {
    0 -> 0.85f
    1, 6 -> 0.55f
    else -> 0.45f
}

internal fun MainActivity.applyBody() {
    val body = modelBody
    val hand = modelHand
    modelRenderer.execute { NativeEngine.modelBody(body, hand) }
}

/** Small pictures to pick from, cut out of one sheet with a column for each and a row for each body. */
internal fun MainActivity.modelPictures(sheet: Int, titles: List<String>, selected: Int, pick: (Int) -> Unit): List<View> {
    val pictures = modelSheets.getOrPut(sheet) { BitmapFactory.decodeResource(resources, sheet) }
    val width = pictures.width / titles.size
    val height = pictures.height / 2
    return titles.mapIndexed { index, title ->
        ImageView(this).apply {
            setImageBitmap(Bitmap.createBitmap(pictures, index * width, modelBody * height, width, height))
            adjustViewBounds = true
            setPadding(dp(2), dp(3), dp(2), dp(3))
            background = rounded(if (index == selected) SELECTED else SURFACE_RAISED, 10)
            contentDescription = tr(title)
            tooltipText = tr(title)
            pressable()
            setOnClickListener { pick(index) }
        }
    }
}

/** Opens the 3D aid; [match] poses and places it from the figure guide. */
internal fun MainActivity.openModel(shape: Int = if (modelShape == SCENE_SHAPE) modelLast else modelShape, match: Boolean = false) {
    // Both draw with the one 3D model.
    endPoses(quiet = true)
    setEditingMask(false)
    val scene = shape == SCENE_SHAPE
    val switched = scene != (modelShape == SCENE_SHAPE)
    if (scene && switched) modelLast = modelShape
    if (scene) modelPosing = false
    modelShape = shape
    if (modelView[5] == 0f || switched) resetModelView()
    modelLayer = modelLayers[if (scene) 1 else 0]
    val chosen = shape
    modelRenderer.execute { NativeEngine.modelShape(chosen) }
    applyBody()
    if (match) matchGuide() else applyPose()
    if (!ensureModelLayer()) return
    showPanel("model", modelPanel())
    canvas.guideTouch = ::modelTouch
    showFigureGuide()
    drawModelLayer()
}

/** The model lives on a layer of its own: the one it was drawn on when that's the active layer, or a new one. */
internal fun MainActivity.ensureModelLayer(): Boolean {
    if (modelLayer != 0 && activeLayer()?.id == modelLayer) return true
    val before = activeLayer()?.id
    addLayer(tr(if (modelShape == SCENE_SHAPE) SCENE_KINDS[scenePlan.kind].title else "3D model"))
    val layer = activeLayer() ?: return false
    if (layer.id == before) return false
    modelLayer = layer.id
    modelLayers[if (modelShape == SCENE_SHAPE) 1 else 0] = layer.id
    refreshLayers()
    return true
}

/**
 * While a finger or slider is moving the model, a light preview floats over the canvas and the
 * layer waits empty; once it settles, the model is drawn into its layer at full size.
 */
internal fun MainActivity.changeModel(now: Boolean = false) {
    handler.removeCallbacks(modelSettle)
    if (now) {
        drawModelLayer()
        return
    }
    modelChanges++
    if (!modelLive) {
        modelLive = true
        val id = modelLayer
        canvas.act { NativeEngine.clearLayerPixels(it, id) }
    }
    showModelPreview(dragging = true)
    if (!modelTouching) handler.postDelayed(modelSettle, MODEL_SETTLE_MS)
}

internal fun MainActivity.drawModelLayer() {
    handler.removeCallbacks(modelSettle)
    val id = modelLayer
    if (id == 0 || layerById(id) == null) return
    val width = document.width
    val height = document.height
    modelRequest.incrementAndGet()
    showPoseDots()
    val changes = modelChanges
    // After any shape or pose change already queued for the model.
    modelRenderer.execute {
        runOnUiThread {
            // It's moving again, so this would leave a copy behind; it lands when that move ends.
            if (changes != modelChanges) return@runOnUiThread
            val view = modelView.copyOf()
            canvas.act {
                NativeEngine.modelPlace(it, id, view, width, height, true)
                runOnUiThread {
                    if (changes != modelChanges) {
                        canvas.act { engine -> NativeEngine.clearLayerPixels(engine, id) }
                        return@runOnUiThread
                    }
                    modelLive = false
                    modelPreview?.let { preview ->
                        preview.bitmap = null
                        preview.invalidate()
                    }
                    requestLayerThumbnails()
                }
            }
            markUnsaved()
        }
    }
}

internal fun MainActivity.resetModelView() {
    if (modelShape == SCENE_SHAPE) return resetSceneView()
    modelView[0] = 0.4f
    modelView[1] = 0.12f
    modelView[2] = 0.35f
    modelView[3] = document.width / 2f
    modelView[4] = document.height / 2f
    modelView[5] = document.height * modelShare(modelShape)
    modelView[6] = 2.36f
    modelView[7] = 0.6f
    modelView[8] = 0f
}

internal fun MainActivity.posing() = modelPosing && modelShape == 0

internal fun MainActivity.keepPose() {
    modelPose = -1
    modelRenderer.execute { modelCustom = FloatArray(POSE_VALUES).also(NativeEngine::modelSavePose) }
}

/** Puts the dots where the joints are now, or takes them away. */
internal fun MainActivity.showPoseDots() {
    if (!posing() || panelKey != "model") {
        modelPreview?.joints = null
        return
    }
    val view = modelView.copyOf()
    modelRenderer.execute {
        val spots = FloatArray(POSE_JOINTS * 2)
        NativeEngine.modelJoints(view, spots)
        runOnUiThread { modelPreview?.joints = spots.takeIf { posing() && panelKey == "model" } }
    }
}

/** Only the newest spot counts, however far behind the model is. */
internal fun MainActivity.dragJoint(joint: Int, spot: FloatArray) {
    val view = modelView.copyOf()
    if (jointDrag.getAndSet(spot) != null) return
    modelRenderer.execute {
        val latest = jointDrag.getAndSet(null) ?: return@execute
        NativeEngine.modelDrag(view, joint, latest[0], latest[1])
    }
}

internal fun MainActivity.jointSpotForTest(joint: Int): FloatArray? =
    modelPreview?.joints?.let { canvas.canvasToScreen(it[joint * 2], it[joint * 2 + 1]) }

internal fun MainActivity.applyPose() {
    if (modelPose < 0) {
        // Read there, since a pose just made is kept on that thread.
        modelRenderer.execute { modelCustom?.let(NativeEngine::modelRestorePose) }
        return
    }
    val pose = MANNEQUIN_POSES[modelPose.coerceAtLeast(0)].second
    modelRenderer.execute { NativeEngine.modelPose(pose) }
}

/** Takes the figure guide's pose and place, or the face guide's turn and place. */
internal fun MainActivity.matchGuide() {
    if (modelShape == 0 && document.body.size == BODY_JOINTS * 2) {
        val points = bodyPoints()
        val pose = liftBody(points)
        modelRenderer.execute { NativeEngine.modelPose(pose) }
        keepPose()
        val head = hypot(points[2] - points[0], points[3] - points[1])
        val xs = (0 until BODY_JOINTS).map { points[it * 2] }
        val ys = (0 until BODY_JOINTS).map { points[it * 2 + 1] }
        modelView[0] = 0f
        modelView[1] = 0f
        modelView[3] = (xs.min() + xs.max()) / 2f
        modelView[4] = (ys.min() + ys.max()) / 2f + head * 0.05f
        modelView[5] = head * 7.6f
    } else if (modelShape == 1 && document.face.size == FACE_POINTS * 2) {
        val points = facePoints()
        val (yaw, pitch) = faceTurn(points)
        val length = hypot(points[2] - points[0], points[3] - points[1])
        modelView[0] = yaw
        modelView[1] = pitch
        modelView[3] = (points[0] + points[2]) / 2f
        modelView[4] = (points[1] + points[3]) / 2f + length * 0.19f
        // The head model runs from crown to the bottom of the neck, over one face length.
        modelView[5] = length * 1.38f
        applyPose()
    } else {
        applyPose()
    }
}

internal fun MainActivity.modelPanel(): View = column().apply {
    val scene = modelShape == SCENE_SHAPE
    addView(label(tr(if (scene) "Build a reference" else "3D model"), 16f))
    if (scene) sceneControls(this) else shapeControls(this)
    placingControls(this)
}

/** Which model it is, and how a body or a hand is posed. */
private fun MainActivity.shapeControls(into: LinearLayout) = with(into) {
    gapped(
        tileGrid(
            modelShapes.map { (id, icon, title) ->
                iconTile(icon, tr(title), id == modelShape) {
                    if (id == 5) {
                        startActivityForResult(
                            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                            PICK_MODEL,
                        )
                        return@iconTile
                    }
                    val sized = modelShare(modelShape) != modelShare(id)
                    modelShape = id
                    modelRenderer.execute { NativeEngine.modelShape(id) }
                    if (sized) modelView[5] = document.height * modelShare(id)
                    changeModel(now = true)
                    rerender("model", ::modelPanel)
                }
            },
        ),
    )
    if (modelShape == 0 || modelShape == 1 || modelShape == 6) {
        gapped(
            segmented(listOf(tr("Woman"), tr("Man")), modelBody) {
                modelBody = it
                applyBody()
                changeModel(now = true)
                rerender("model", ::modelPanel)
            },
        )
    }
    if (modelShape == 0) {
        val pictures = modelPictures(R.drawable.model_poses, MANNEQUIN_POSES.map { it.first }, modelPose) { index ->
            modelPose = index
            applyPose()
            changeModel(now = true)
            rerender("model", ::modelPanel)
        }
        gapped(tileGrid(pictures, columns = 7))
        if (document.body.size == BODY_JOINTS * 2) {
            gapped(
                wrapRow(
                    listOf(
                        smallChip(tr("Match my figure guide")) {
                            matchGuide()
                            changeModel(now = true)
                            rerender("model", ::modelPanel)
                        },
                    ),
                ),
            )
        }
    }
    if (modelShape == 6) {
        val pictures = modelPictures(R.drawable.model_hands, HAND_POSES, modelHand) { index ->
            modelHand = index
            applyBody()
            changeModel(now = true)
            rerender("model", ::modelPanel)
        }
        gapped(tileGrid(pictures, columns = 5))
    }
    if (modelShape == 1 && document.face.size == FACE_POINTS * 2) {
        gapped(
            wrapRow(
                listOf(
                    smallChip(tr("Match my face guide")) {
                        matchGuide()
                        changeModel(now = true)
                    },
                ),
            ),
        )
    }
}

/** Two controls that share a row. */
internal fun MainActivity.sideBySide(into: LinearLayout, first: View, second: View) = into.addView(
    LinearLayout(this).apply {
        addView(first, LinearLayout.LayoutParams(0, -2, 1f))
        addView(second, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
    },
)

/** How the model stands on the canvas and how it's lit. */
private fun MainActivity.placingControls(into: LinearLayout) = with(into) {
    val scene = modelShape == SCENE_SHAPE
    val hint = when {
        posing() -> tr("Drag a dot to pose the figure, or anywhere else to turn it.")
        modelMoving -> tr("Drag on the canvas to move it.")
        else -> tr("Drag on the canvas to turn it.")
    }
    if (!scene) gapped(label(hint, 12f, MUTED_TEXT))
    val drag = segmented(
        listOfNotNull(tr("Turn"), tr("Move"), tr("Pose").takeIf { modelShape == 0 }),
        if (posing()) 2 else if (modelMoving) 1 else 0,
    ) {
        modelMoving = it == 1
        modelPosing = it == 2
        rerender("model", ::modelPanel)
        showPoseDots()
    }
    val look = segmented(listOf(tr("Shaded"), tr("Lines")), modelView[8].toInt()) {
        modelView[8] = it.toFloat()
        changeModel(now = true)
        rerender("model", ::modelPanel)
    }
    // A reference has more to choose, so these two share a row there.
    if (scene) sideBySide(this, drag, look) else gapped(drag)
    fun slider(name: String, index: Int, low: Float, high: Float) =
        toolSlider(name, ((modelView[index] - low) / (high - low) * 100).roundToInt().coerceIn(0, 100)) {
            modelView[index] = low + (high - low) * it / 100f
            changeModel()
        }
    sideBySide(this, slider(tr("Size"), 5, document.height * 0.1f, document.height * 1.6f), slider(tr("Perspective"), 2, 0f, 1f))
    sideBySide(this, slider(tr("Light from"), 6, 0f, (2 * PI).toFloat()), slider(tr("Light height"), 7, 0.1f, 1.45f))
    if (!scene) gapped(look)
    gapped(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                smallChip(tr("Remove")) {
                    val layer = layerById(modelLayer)
                    modelLayer = 0
                    closePanel()
                    layer?.let(::deleteLayer)
                },
            )
            if (scene) {
                addView(
                    smallChip(tr("Draw on it in 3D")) { drawOnScene() },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
                )
            }
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(smallChip(tr("Done"), main = true) { placeModel() })
        },
    )
}

/** Turns or moves the model with one finger while its panel is open. */
internal fun MainActivity.modelTouch(event: MotionEvent): Boolean {
    if (event.pointerCount > 1) return true
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            dragSpot = floatArrayOf(event.x, event.y)
            modelTouching = true
            modelJoint = if (posing()) modelPreview?.jointAt(event.x, event.y) ?: -1 else -1
            modelPreview?.heldJoint = modelJoint
            modelPreview?.invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            val dx = event.x - dragSpot[0]
            val dy = event.y - dragSpot[1]
            dragSpot = floatArrayOf(event.x, event.y)
            if (modelJoint >= 0) {
                dragJoint(modelJoint, canvas.screenToCanvas(event.x, event.y).copyOf(2))
            } else if (modelMoving && !posing()) {
                val zoom = canvas.viewZoom
                modelView[3] += dx / zoom
                modelView[4] += dy / zoom
            } else {
                modelView[0] += dx * 0.01f
                modelView[1] = (modelView[1] + dy * 0.01f).coerceIn(-1.5f, 1.5f)
            }
            changeModel()
            if (modelMoving) modelPreview?.invalidate()
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            modelTouching = false
            modelPreview?.heldJoint = -1
            if (modelJoint >= 0) {
                modelJoint = -1
                keepPose()
                rerender("model", ::modelPanel)
            }
            changeModel(now = true)
        }
    }
    return true
}

/**
 * Renders a preview off the main thread, smaller while [dragging] so it keeps up with the
 * finger. Each frame shows as soon as it's ready unless a newer one already has.
 */
internal fun MainActivity.showModelPreview(dragging: Boolean = false) {
    val preview = modelPreview ?: return
    val size = if (dragging) MODEL_DRAG_PREVIEW_SIZE else MODEL_PREVIEW_SIZE
    val scale = min(1f, size.toFloat() / max(document.width, document.height))
    val renderedX = modelView[3]
    val renderedY = modelView[4]
    val width = (document.width * scale).roundToInt()
    val height = (document.height * scale).roundToInt()
    val view = modelView.copyOf().also {
        it[3] *= scale
        it[4] *= scale
        it[5] *= scale
    }
    val full = modelView.copyOf()
    val dotted = posing()
    val request = modelRequest.incrementAndGet()
    modelRenderer.execute {
        if (request != modelRequest.get()) return@execute
        val pixels = java.nio.ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        NativeEngine.modelRender(view, width, height, pixels)
        val spots = if (dotted) FloatArray(POSE_JOINTS * 2).also { NativeEngine.modelJoints(full, it) } else null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        runOnUiThread {
            if (request < modelShownRequest || panelKey != "model") return@runOnUiThread
            modelShownRequest = request
            preview.bitmap = bitmap
            preview.scale = scale
            preview.renderedX = renderedX
            preview.renderedY = renderedY
            preview.joints = spots
            preview.invalidate()
        }
    }
}

internal fun MainActivity.hideModel() {
    canvas.guideTouch = null
    modelTouching = false
    // A model still moving lands where it is.
    if (modelLive || handler.hasCallbacks(modelSettle)) drawModelLayer()
    modelPreview?.let {
        it.bitmap = null
        it.joints = null
        it.invalidate()
    }
    canvas.post { showFigureGuide() }
}

/** Leaves the model on its layer. Opening 3D again with that layer active keeps editing it. */
internal fun MainActivity.placeModel() = closePanel()

internal fun MainActivity.importModel(uri: android.net.Uri) {
    saver.execute {
        val text = runCatching {
            contentResolver.openInputStream(uri)?.use { stream -> stream.readBytes().takeIf { it.size <= MODEL_FILE_LIMIT }?.decodeToString() }
        }.getOrNull()
        modelRenderer.execute {
            val loaded = text != null && NativeEngine.modelLoadObj(text)
            runOnUiThread {
                if (!loaded) {
                    say(tr("Couldn't read this model. Pick an .obj file."))
                    return@runOnUiThread
                }
                modelShape = 5
                if (modelView[5] == 0f) resetModelView()
                modelView[5] = document.height * 0.6f
                if (panelKey == "model") {
                    changeModel(now = true)
                    rerender("model", ::modelPanel)
                } else {
                    openModel(5)
                }
            }
        }
    }
}
