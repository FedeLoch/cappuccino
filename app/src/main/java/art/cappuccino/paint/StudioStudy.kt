package art.cappuccino.paint

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

// Warm-ups and pose sessions. Part of MainActivity, which holds the state.

private const val WARMUP_READ_WIDTH = 512
private const val CHEER_MS = 3500L
private const val WARMUP_BAR_DP = 620
private const val POSE_SIZE = 440
private val POSE_TIMES = listOf(30, 60, 120, 300)

/** Puts the exercise's guide on the bottom layer and a clear practice layer above it. */
internal fun MainActivity.setUpWarmupLayers(kind: WarmupKind) {
    val guide = drawWarmupGuide(kind, document.width, document.height, warmupLayout)
    val pixels = ArtworkStore.pixelBuffer(document.width, document.height)
    guide.copyPixelsToBuffer(pixels)
    guide.recycle()
    pixels.rewind()
    document.layers[0].name = tr("Guide")
    val id = document.nextLayerId++
    engineLayers.add(id)
    document.layers.add(LayerInfo(id, tr("Practice")))
    document.activeLayer = id
    canvas.act { engine ->
        NativeEngine.writeLayer(engine, 1, pixels)
        NativeEngine.markLayerDirty(engine, 1)
        NativeEngine.createLayer(engine, id)
        NativeEngine.setLayerOrder(engine, intArrayOf(1, id))
        NativeEngine.setActiveLayer(engine, id)
    }
}

internal fun MainActivity.startWarmup(exercise: Warmup, level: Int) {
    startActivity(MainActivity.warmupIntent(this, exercise, level = level))
    finish()
}

/** In a warm-up, the companion's bubble tells you how the exercise went. */
internal fun MainActivity.warmupFeedbackNote(): View? {
    val exercise = warmup ?: return null
    val note = lastWarmupNote ?: return null
    val score = warmupScore
    fun beside(view: View) = view.apply { setPaddingRelative(0, 0, dp(HIDE_BUTTON_DP), 0) }
    return column().apply {
        if (score == null) {
            addView(beside(label(tr(exercise.title), 13f, MUTED_TEXT)))
        } else {
            addView(
                beside(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(label("$score", 30f).apply { typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.NORMAL) })
                        val about = when {
                            score >= PASSING_SCORE && scoreBefore < PASSING_SCORE -> tr("Passed!")
                            score > scoreBefore && scoreBefore > 0 -> tr("Your best yet")
                            scoreBefore > 0 -> tr("Your best: %1", max(score, scoreBefore))
                            else -> tr("%1 or more passes it.", PASSING_SCORE)
                        }
                        addView(label(about, 13f, MUTED_TEXT), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
                    },
                ),
            )
        }
        addView(if (score == null) beside(label(note, 14f)) else label(note, 14f))
        val harder = warmupLayout.level + 1
        if (score != null && score >= PASSING_SCORE && harder in practice.levels(exercise.kind)) {
            addView(
                smallChip(tr("Try it on %1", tr(LEVEL_NAMES[harder - 1])), main = true) { startWarmup(exercise, harder) },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) },
            )
        }
    }
}

/** A slim bar under the canvas with the exercise, its feedback, and where to go next. */
internal fun MainActivity.showWarmupBar(exercise: Warmup) {
    val holder = warmupBarContent ?: FrameLayout(this).also { content ->
        warmupBarContent = content
        warmupBar = PopupWindow(content, -2, -2).apply {
            // The companion and its bubble live at the bottom left, so the bar keeps to the right.
            showAtLocation(canvas, Gravity.BOTTOM or Gravity.END, dp(20), dp(20))
            chrome.add(this)
        }
    }
    holder.removeAllViews()
    val card = column().apply {
        background = rounded(SURFACE, 20)
        setPadding(dp(16), dp(10), dp(10), dp(10))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    column().apply {
                        addView(label(tr(exercise.title), 14f).apply { isSingleLine = true })
                        sunLine(exercise)?.let { addView(label(it, 12f, MUTED_TEXT).apply { isSingleLine = true }) }
                    },
                )
                fun gap() = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
                addView(
                    smallChip(if (lastWarmupNote == null) tr("How did I do?") else tr("Look again"), main = true) { warmupFeedbackNow(exercise) },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(16) },
                )
                addView(smallChip(tr("Show me how")) { lessonSheet(exercise, practice, warmupLayout.level) }, gap())
                addView(
                    smallChip(tr("Again")) { startWarmup(exercise, warmupLayout.level) },
                    gap(),
                )
                addView(
                    smallChip(tr("Another")) {
                        warmupPicker(companion.look, practice, WARMUPS[(WARMUPS.indexOf(exercise) + 1) % WARMUPS.size], exercise, ::startWarmup)
                    },
                    gap(),
                )
                addView(smallChip(tr("Finish")) { finish() }, gap())
                for (index in 0 until childCount) (getChildAt(index) as? android.widget.TextView)?.isSingleLine = true
            },
        )
    }
    holder.addView(card)
    holder.measure(View.MeasureSpec.makeMeasureSpec(min(canvas.width - dp(32), dp(WARMUP_BAR_DP)), View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
    warmupBar?.update(holder.measuredWidth, holder.measuredHeight)
}

/** Reads what you drew and lets the companion comment on just what the exercise practices. */
internal fun MainActivity.warmupFeedbackNow(exercise: Warmup) {
    checkingWarmup = true
    closePanel()
    companion.mood = Mood.THINKING
    val strokes = warmupStrokes.map { path ->
        FloatArray(path.size) { index -> if (index % 2 == 0) path[index] / document.width else path[index] / document.height }
    }
    val width = WARMUP_READ_WIDTH
    val height = max(1, width * document.height / document.width)
    val layout = warmupLayout
    canvas.snapshot { engine ->
        val pixels = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readComposite(engine, width, height, pixels)
        val colors = rgbaToColors(pixels, width * height)
        saver.execute {
            val review = warmupReview(exercise.kind, WarmupWork(strokes, colors, width, height, layout))
            lastWarmupNote = review.text
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                checkingWarmup = false
                lastWarmupMarks = review.marks
                warmupScore = review.score
                scoreBefore = review.score?.let { practice.record(exercise.kind, layout.level, it) } ?: 0
                val passed = (review.score ?: 0) >= PASSING_SCORE
                companion.mood = if (passed) Mood.CHEER else Mood.IDLE
                if (passed) companion.postDelayed({ if (companion.mood == Mood.CHEER) companion.mood = Mood.IDLE }, CHEER_MS)
                showWarmupBar(exercise)
                closePanel()
                showPanel("companion", companionPanel())
            }
        }
    }
}

internal fun MainActivity.studyPanel(): View = column().apply {
    addView(label(tr("Study"), 16f))
    gapped(
        actionRow(R.drawable.ic_figure, tr("Figure guide"), tr("Place a body or face and check its proportions")) {
            closePanel()
            openFigureGuide()
        },
    )
    gapped(
        actionRow(R.drawable.ic_cube, tr("3D model"), tr("Turn a figure, head, or shape to draw from")) {
            closePanel()
            openModel()
        },
    )
    gapped(
        actionRow(R.drawable.ic_town, tr("Build a reference"), tr("Roll places, nature, people, and things to draw from")) {
            closePanel()
            openReference()
        },
    )
    gapped(
        actionRow(R.drawable.ic_timer, tr("Pose session"), tr("Draw a new pose each time the clock runs out")) {
            closePanel()
            showPanel("poses", posesPanel())
        },
    )
    gapped(label(tr("Start with layers"), 12f, MUTED_TEXT))
    gapped(
        actionRow(R.drawable.ic_head, tr("Character"), tr("Sketch, line art, flat colors, shadows, and lights")) {
            addSetup(tr("Character"), CHARACTER_LAYERS)
        },
    )
    gapped(
        actionRow(R.drawable.ic_landscape, tr("Environment"), tr("Near, middle, far, and sky, with a perspective guide")) {
            if (addSetup(tr("Environment"), ENVIRONMENT_LAYERS) && document.perspective.isEmpty()) setPerspectiveCount(2)
        },
    )
}

/** Adds a group of named layers above the active one, ready to sketch on. One undo takes them all back. */
internal fun MainActivity.addSetup(name: String, setup: List<SetupLayer>): Boolean {
    if (layerSlots + setup.size > maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return false
    }
    closePanel()
    setEditingMask(false)
    val ids = setup.map { document.nextLayerId++ }
    engineLayers.addAll(ids)
    canvas.act { engine -> ids.forEach { NativeEngine.createLayer(engine, it) } }
    editLayers {
        // Above the active layer's whole group, so the new group doesn't split it.
        val active = activeLayer()
        val index = document.layers.indexOfLast { it.id == active?.id || (active != null && active.groupId != 0 && it.groupId == active.groupId) } + 1
        val group = document.nextGroupId++
        document.groups.add(LayerGroup(group, name))
        document.layers.addAll(
            index,
            setup.mapIndexed { i, it -> LayerInfo(ids[i], tr(it.name), it.opacity, blend = it.blend, clip = it.clip, groupId = group) },
        )
        document.activeLayer = ids.last()
    }
    refreshLayers()
    say(tr("Layers ready. You're on Sketch."))
    return true
}

internal fun MainActivity.posesPanel(): View = column().apply {
    addView(label(tr("Pose session"), 16f))
    gapped(label(tr("A pose floats beside your canvas until its time is up, then a new one takes its place."), 12f, MUTED_TEXT))
    fun choice(title: String, options: List<String>, selected: Int, pick: (Int) -> Unit) {
        gapped(label(title, 12f, MUTED_TEXT))
        addView(
            segmented(options, selected) {
                pick(it)
                rerender("poses", ::posesPanel)
            },
        )
    }
    choice(tr("Draw"), listOf(tr("Figures"), tr("Heads"), tr("Hands"), tr("Forms")), poseSubject) { poseSubject = it }
    choice(tr("Time for each"), listOf(tr("30 s"), tr("1 min"), tr("2 min"), tr("5 min")), POSE_TIMES.indexOf(poseSeconds)) { poseSeconds = POSE_TIMES[it] }
    choice(tr("New layer for each"), listOf(tr("Off"), tr("On")), if (poseLayers) 1 else 0) { poseLayers = it == 1 }
    gapped(
        wrapRow(
            listOf(
                smallChip(tr("Start"), main = true) {
                    closePanel()
                    startPoses()
                },
            ),
        ),
    )
}

internal fun MainActivity.startPoses() {
    endPoses(quiet = true)
    poseSession = PoseSession(poseSubject, poseSeconds, kotlin.random.Random.nextLong())
    showPoseWindow()
    nextPose()
    handler.postDelayed(poseTick, POSE_TICK_MS)
}

@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.showPoseWindow() {
    val side = min(dp(230), canvas.height * 2 / 5)
    val picture = ImageView(this).apply {
        background = rounded(TEXT_COLOR, 14)
        clipToOutline = true
        contentDescription = tr("Pose to draw. Drag it to move it.")
    }
    val clock = label("", 14f)
    val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(ACCENT)
    }
    val pause = smallChip(tr("Pause")) { }
    pause.setOnClickListener {
        val session = poseSession ?: return@setOnClickListener
        session.paused = !session.paused
        pause.text = if (session.paused) tr("Resume") else tr("Pause")
    }
    val card = column().apply {
        background = rounded(SURFACE, 18)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        addView(picture, LinearLayout.LayoutParams(side, side))
        addView(bar, LinearLayout.LayoutParams(side, dp(8)).apply { topMargin = dp(6) })
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(clock, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
                addView(pause)
                addView(smallChip(tr("Next")) { if (!penDown) nextPose() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
                addView(smallChip(tr("End")) { endPoses() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            },
            LinearLayout.LayoutParams(side, -2).apply { topMargin = dp(6) },
        )
    }
    card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    val window = PopupWindow(card, card.measuredWidth, card.measuredHeight)
    // Clear of the size bar, and of the layers and colors you open on the right while drawing.
    var x = dp(64)
    var y = dp(76)
    var grab = floatArrayOf(0f, 0f)
    picture.setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> grab = floatArrayOf(event.rawX - x, event.rawY - y)
            MotionEvent.ACTION_MOVE -> {
                x = (event.rawX - grab[0]).toInt().coerceIn(0, max(0, canvas.width - card.width))
                y = (event.rawY - grab[1]).toInt().coerceIn(0, max(0, canvas.height - card.height))
                window.update(x, y, -1, -1)
            }
        }
        true
    }
    window.showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
    poseWindow = window
    poseImage = picture
    poseClock = clock
    poseBar = bar
}

internal fun MainActivity.showPoseClock(session: PoseSession) {
    val left = session.secondsLeft
    poseClock?.text = "${session.count} · ${left / 60}:${(left % 60).toString().padStart(2, '0')}"
    poseBar?.progress = (session.share * 1000).toInt()
}

internal fun MainActivity.nextPose() {
    val session = poseSession ?: return
    val layerNeeded = poseLayers && session.needsLayer
    val pose = session.next(android.os.SystemClock.elapsedRealtime())
    showPoseClock(session)
    if (layerNeeded) {
        if (layerSlots < maxLayers) {
            val before = activeLayer()?.id?.takeIf { it == session.layer }
            addLayer(tr("Pose %1", session.drawn + 1))
            session.layer = document.activeLayer
            if (before != null) editLayers(structural = false) { layerById(before)?.visible = false }
            refreshLayers()
        } else if (!session.toldFull) {
            session.toldFull = true
            say(tr("No room for more layers, so the next poses share this one."), long = true)
        }
    }
    val view = pose.view(POSE_SIZE)
    modelRenderer.execute {
        NativeEngine.modelShape(pose.shape)
        NativeEngine.modelBody(pose.body, pose.hand)
        pose.joints?.let { NativeEngine.modelPose(it) }
        val pixels = java.nio.ByteBuffer.allocateDirect(POSE_SIZE * POSE_SIZE * 4).order(ByteOrder.nativeOrder())
        NativeEngine.modelRender(view, POSE_SIZE, POSE_SIZE, pixels)
        val bitmap = Bitmap.createBitmap(POSE_SIZE, POSE_SIZE, Bitmap.Config.ARGB_8888)
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        runOnUiThread { poseImage?.setImageBitmap(bitmap) }
    }
}

internal fun MainActivity.endPoses(quiet: Boolean = false) {
    val session = poseSession ?: return
    handler.removeCallbacks(poseTick)
    poseSession = null
    poseWindow?.dismiss()
    poseWindow = null
    poseImage = null
    if (quiet || session.drawn == 0) return
    companion.cheer()
    say(if (session.drawn == 1) tr("One pose drawn.") else tr("%1 poses drawn.", session.drawn))
}
