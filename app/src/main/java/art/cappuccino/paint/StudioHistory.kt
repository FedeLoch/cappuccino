package art.cappuccino.paint

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import kotlin.math.max
import kotlin.math.min

// Going back: canvas size, history, versions, milestones, and corrections. Part of MainActivity, which holds the state.

/**
 * A new size for the canvas: crop or extend it around an anchor, or scale everything. The
 * result opens as a new variation, so this artwork stays as it is.
 */
internal fun MainActivity.showCanvasSize() {
    closePanel()
    val dialog = android.app.Dialog(this)
    var scaleMode = false
    var anchor = 4
    var widthText = document.width.toString()
    var heightText = document.height.toString()
    var cropBox: IntArray? = null
    val body = column().apply {
        background = rounded(SURFACE, 20)
        setPadding(dp(20), dp(18), dp(20), dp(18))
    }
    fun render() {
        body.removeAllViews()
        body.addView(label(tr("Canvas size"), 18f))
        body.gapped(
            segmented(listOf(tr("Crop or extend"), tr("Scale")), if (scaleMode) 1 else 0) {
                scaleMode = it == 1
                cropBox = null
                render()
            },
        )
        fun field(value: String, hintText: String, change: (String) -> Unit) = EditText(this).apply {
            setText(value)
            hint = hintText
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(TEXT_COLOR)
            setHintTextColor(MUTED_TEXT)
            background = rounded(SURFACE_RAISED, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(text: android.text.Editable?) = change(text.toString())
            })
        }
        lateinit var heightField: EditText
        lateinit var widthField: EditText
        widthField = field(widthText, tr("Width in pixels")) {
            widthText = it
            cropBox = null
            // Scaling keeps the proportions, so the height follows the width.
            if (scaleMode && widthField.hasFocus()) {
                it.toIntOrNull()?.let { w -> heightText = max(1, w * document.height / document.width).toString(); heightField.setText(heightText) }
            }
        }
        heightField = field(heightText, tr("Height in pixels")) {
            heightText = it
            cropBox = null
            if (scaleMode && heightField.hasFocus()) {
                it.toIntOrNull()?.let { h -> widthText = max(1, h * document.width / document.height).toString(); widthField.setText(widthText) }
            }
        }
        body.gapped(
            LinearLayout(this).apply {
                addView(widthField, LinearLayout.LayoutParams(0, -2, 1f))
                addView(heightField, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            },
        )
        if (!scaleMode) {
            body.gapped(label(tr("Where the current picture sits"), 12f, MUTED_TEXT))
            body.gapped(
                tileGrid(
                    List(9) { index ->
                        label(if (index == anchor) "●" else "○", 16f).apply {
                            gravity = Gravity.CENTER
                            minHeight = dp(36)
                            background = rounded(if (index == anchor) SELECTED else SURFACE_RAISED, 8)
                            if (index == anchor) darkened()
                            setOnClickListener {
                                anchor = index
                                cropBox = null
                                render()
                            }
                        }
                    },
                    columns = 3,
                ).apply { layoutParams = LinearLayout.LayoutParams(dp(150), -2) },
            )
            if (hasSelection) {
                body.gapped(
                    smallChip(tr("Crop to selection")) {
                        canvas.act { engine ->
                            val bounds = NativeEngine.selectionBounds(engine)
                            runOnUiThread {
                                if (bounds == null) return@runOnUiThread
                                cropBox = bounds
                                widthText = (bounds[2] - bounds[0]).toString()
                                heightText = (bounds[3] - bounds[1]).toString()
                                render()
                            }
                        }
                    },
                )
            }
        }
        body.gapped(label(tr("Opens as a new variation. This artwork stays as it is."), 12f, MUTED_TEXT))
        body.gapped(
            LinearLayout(this).apply {
                gravity = Gravity.END
                addView(smallChip(tr("Cancel")) { dialog.dismiss() })
                addView(
                    smallChip(tr("Make it"), main = true) {
                        val w = widthText.toIntOrNull()
                        val h = heightText.toIntOrNull()
                        if (w == null || h == null || w !in 64..MAX_CANVAS_SIDE || h !in 64..MAX_CANVAS_SIDE) {
                            say(tr("Use sizes from 64 to %1 pixels", MAX_CANVAS_SIDE))
                            return@smallChip
                        }
                        dialog.dismiss()
                        val box = cropBox
                        val left = when {
                            scaleMode -> 0
                            box != null -> -box[0]
                            else -> ((w - document.width) * (anchor % 3)) / 2
                        }
                        val top = when {
                            scaleMode -> 0
                            box != null -> -box[1]
                            else -> ((h - document.height) * (anchor / 3)) / 2
                        }
                        resizeCanvas(w, h, scaleMode, left, top)
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
                )
            },
        )
    }
    render()
    dialog.setContentView(ScrollView(this).apply { addView(body) })
    dialog.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        setLayout(min(dp(440), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    dialog.show()
}

/**
 * Writes every layer and mask at the new size, cropped or extended so the old canvas's corner
 * lands at [left], [top], or scaled to fit, then opens the result.
 */
internal fun MainActivity.resizeCanvas(width: Int, height: Int, scale: Boolean, left: Int, top: Int) {
    val oldWidth = document.width
    val oldHeight = document.height
    val ids = document.layers.flatMap { listOfNotNull(it.id, it.maskId.takeIf { mask -> mask != 0 }) }
    val name = "${document.name} ${width}×$height"
    val source = document
    say(tr("Making the new canvas"))
    fun reshape(buffer: java.nio.ByteBuffer, fromWidth: Int, fromHeight: Int, toWidth: Int, toHeight: Int): java.nio.ByteBuffer {
        val before = Bitmap.createBitmap(fromWidth, fromHeight, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        before.copyPixelsFromBuffer(buffer)
        val after = Bitmap.createBitmap(toWidth, toHeight, Bitmap.Config.ARGB_8888)
        val painter = android.graphics.Canvas(after)
        if (scale) {
            painter.drawBitmap(before, null, android.graphics.Rect(0, 0, toWidth, toHeight), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        } else {
            // Positions are in canvas pixels, so a smaller copy such as the thumbnail scales them down.
            val x = left.toFloat() * toWidth / width
            val y = top.toFloat() * toHeight / height
            val place = android.graphics.RectF(x, y, x + oldWidth.toFloat() * toWidth / width, y + oldHeight.toFloat() * toHeight / height)
            painter.drawBitmap(before, null, place, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        before.recycle()
        val out = ArtworkStore.pixelBuffer(toWidth, toHeight)
        after.copyPixelsToBuffer(out)
        after.recycle()
        out.rewind()
        return out
    }
    save(withPreview = true) {
        canvas.snapshot { engine ->
            val pixels = runCatching {
                ids.associateWith { id ->
                    val buffer = ArtworkStore.pixelBuffer(oldWidth, oldHeight)
                    NativeEngine.readLayer(engine, id, buffer)
                    reshape(buffer, oldWidth, oldHeight, width, height)
                }
            }.getOrNull()
            val thumbWidth = ArtworkStore.THUMBNAIL_WIDTH
            val thumbOld = ArtworkStore.thumbnailHeight(oldWidth, oldHeight)
            val composite = ArtworkStore.pixelBuffer(thumbWidth, thumbOld)
            NativeEngine.readComposite(engine, thumbWidth, thumbOld, composite)
            saver.execute {
                val made = pixels?.let {
                    runCatching {
                        val thumbnail = reshape(composite, thumbWidth, thumbOld, thumbWidth, ArtworkStore.thumbnailHeight(width, height))
                        store.saveResized(source, name, width, height, it, thumbnail)
                    }.getOrNull()
                }
                runOnUiThread {
                    if (made == null) say(tr("Couldn't make a canvas that size. Try a smaller one.")) else openVariation(made)
                }
            }
        }
    }
}

/** Drags back and forth through every stroke and layer change, live. */
internal fun MainActivity.historyPanel(): View = column().apply {
    addView(label(tr("History"), 16f))
    val total = history.undoCount + history.redoCount
    if (total == 0) {
        gapped(label(tr("Nothing to step through yet. Draw something first."), 13f, MUTED_TEXT))
        return@apply
    }
    val step = label(tr("Step %1 of %2", history.undoCount, total), 13f, MUTED_TEXT)
    gapped(step)
    gapped(
        SeekBar(context).apply {
            max = total
            progress = history.undoCount
            contentDescription = tr("History")
            progressTintList = ColorStateList.valueOf(SELECTED)
            thumbTintList = ColorStateList.valueOf(SELECTED)
            onChange { target ->
                // Stops if a step can't move right now, such as while liquify is open.
                while (history.undoCount > target) {
                    val before = history.undoCount
                    undoEdit()
                    if (history.undoCount == before) break
                }
                while (history.undoCount < target && history.redoCount > 0) {
                    val before = history.undoCount
                    redoEdit()
                    if (history.undoCount == before) break
                }
                step.text = tr("Step %1 of %2", history.undoCount, total)
            }
        },
    )
    gapped(label(tr("Drawing anything new clears the steps ahead of you."), 12f, MUTED_TEXT))
}

/** Milestones you named, then the earlier sittings kept when the artwork was opened. */
internal fun MainActivity.versionsPanel(): View = column().apply {
    addView(label(tr("Milestones"), 16f))
    val (named, automatic) = store.versions(document.id).partition { it.name.isNotEmpty() }
    gapped(
        actionRow(R.drawable.ic_pin, tr("Save a milestone"), tr("Keep this moment to compare or go back to")) {
            closePanel()
            askForName(tr("Save a milestone"), tr("Milestone %1", named.size + 1), ::saveMilestone)
        },
    )
    named.forEach { gapped(versionRow(it)) }
    gapped(label(tr("Kept automatically"), 13f, MUTED_TEXT))
    if (automatic.isEmpty()) {
        gapped(label(tr("A version is kept each time you come back to this artwork, so check again next time."), 12f, MUTED_TEXT))
    }
    automatic.forEach { gapped(versionRow(it)) }
}

internal fun MainActivity.versionDate(version: ArtworkVersion): String =
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        .format(java.util.Date(version.time))

internal fun MainActivity.versionRow(version: ArtworkVersion): View = LinearLayout(this).apply {
    val date = versionDate(version)
    gravity = Gravity.CENTER_VERTICAL
    background = rounded(SURFACE_RAISED, 10)
    setPadding(dp(6), dp(6), dp(10), dp(6))
    contentDescription = version.name.ifEmpty { date }
    addView(
        ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.WHITE, 4)
            clipToOutline = true
            thumbnails.show(version.picture, dp(THUMBNAIL_WIDTH), this)
        },
        LinearLayout.LayoutParams(dp(THUMBNAIL_WIDTH), dp(THUMBNAIL_HEIGHT)),
    )
    addView(
        column().apply {
            addView(label(version.name.ifEmpty { date }, 14f).apply { maxLines = 1 })
            if (version.name.isNotEmpty()) addView(label(date, 12f, MUTED_TEXT).apply { maxLines = 1 })
        },
        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) },
    )
    setOnClickListener { compareWithNow(version) }
}

internal fun MainActivity.saveMilestone(name: String) {
    val id = document.id
    save(withPreview = true) {
        val kept = store.keepMilestone(id, name)
        runOnUiThread { say(if (kept) tr("Milestone saved") else tr("Couldn't save this milestone")) }
    }
}

/** Lays an earlier version over the artwork as it is now, to see what changed or bring it back. */
internal fun MainActivity.compareWithNow(version: ArtworkVersion) {
    closePanel()
    val id = document.id
    save(withPreview = true) {
        val before = BitmapFactory.decodeFile(version.picture.path)
        val after = BitmapFactory.decodeFile(store.previewFile(id).path)
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (before == null || after == null) {
                say(tr("Couldn't open this version"))
                return@runOnUiThread
            }
            val date = versionDate(version)
            comparing = compareSheet(version.name.ifEmpty { date }, before, after) { dialog ->
                listOf(
                    smallChip(if (version.name.isEmpty()) tr("Keep as a milestone") else tr("Rename")) {
                        askForName(tr("Save a milestone"), version.name.ifEmpty { date }) {
                            store.nameVersion(id, version.time, it)
                            dialog.dismiss()
                            say(tr("Milestone saved"))
                        }
                    },
                    smallChip(tr("Delete")) {
                        confirmSheet(tr("Delete %1?", version.name.ifEmpty { date }), null) {
                            store.deleteVersion(id, version.time)
                            dialog.dismiss()
                        }
                    },
                    smallChip(tr("Open as a variation"), main = true) {
                        dialog.dismiss()
                        save {
                            val copy = store.restoreVersion(id, version.time, version.name.ifEmpty { date })
                            runOnUiThread { if (copy != null) openVariation(copy) else say(tr("Couldn't open this version")) }
                        }
                    },
                )
            }
        }
    }
}

/** Shows the pins while the list is open, and while drawing unless you hid them. */
internal fun MainActivity.showCorrections() {
    val shown = panelKey == "corrections" || preferences.getBoolean(MainActivity.CORRECTIONS_KEY, true)
    correctionOverlay?.corrections = if (shown) document.corrections else emptyList()
}

internal fun MainActivity.openCorrections() {
    closePanel()
    showPanel("corrections", correctionsPanel())
    canvas.guideTouch = ::correctionTouch
    showCorrections()
}

internal fun MainActivity.setCorrections(corrections: List<Correction>) {
    document.corrections = corrections
    markUnsaved()
    showCorrections()
    rerender("corrections", ::correctionsPanel)
}

internal fun MainActivity.correctionTouch(event: MotionEvent): Boolean {
    if (event.actionMasked != MotionEvent.ACTION_UP) return true
    val pin = correctionOverlay?.pinAt(event.x, event.y) ?: -1
    if (pin >= 0) {
        editCorrection(pin)
        return true
    }
    val spot = canvas.screenToCanvas(event.x, event.y)
    if (spot[0] < 0 || spot[1] < 0 || spot[0] > document.width || spot[1] > document.height) return true
    askForName(tr("What needs fixing here?"), "") { addCorrection(spot[0], spot[1], it) }
    return true
}

internal fun MainActivity.addCorrection(x: Float, y: Float, text: String) = setCorrections(document.corrections + Correction(x, y, text))

internal fun MainActivity.editCorrection(index: Int) {
    val correction = document.corrections.getOrNull(index) ?: return
    askForName(tr("What needs fixing here?"), correction.text) { text ->
        setCorrections(document.corrections.mapIndexed { at, item -> if (at == index) item.copy(text = text) else item })
    }
}

internal fun MainActivity.tickCorrection(index: Int) =
    setCorrections(document.corrections.mapIndexed { at, item -> if (at == index) item.copy(done = !item.done) else item })

/** What's left to fix, each with a circle to tick once it's done. */
internal fun MainActivity.correctionsPanel(): View = column().apply {
    addView(label(tr("Corrections"), 16f))
    gapped(label(tr("Tap the drawing where something needs fixing. These never show in what you export."), 12f, MUTED_TEXT))
    document.corrections.forEachIndexed { index, correction ->
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    label(if (correction.done) "✓" else "${index + 1}", 13f, Color.WHITE).apply {
                        gravity = Gravity.CENTER
                        background = rounded(if (correction.done) SURFACE_RAISED else ACCENT, 13)
                        contentDescription = if (correction.done) tr("Mark %1 as still to fix", index + 1) else tr("Mark %1 as fixed", index + 1)
                        setOnClickListener { tickCorrection(index) }
                    },
                    LinearLayout.LayoutParams(dp(26), dp(26)),
                )
                addView(
                    label(correction.text, 14f, if (correction.done) MUTED_TEXT else TEXT_COLOR).apply {
                        if (correction.done) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                        setPadding(dp(10), dp(8), dp(4), dp(8))
                        setOnClickListener { editCorrection(index) }
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                addView(
                    iconButton(R.drawable.ic_trash, tr("Delete")) {
                        setCorrections(document.corrections.filterIndexed { at, _ -> at != index })
                    }.apply { setPadding(dp(8), dp(8), dp(8), dp(8)) },
                    LinearLayout.LayoutParams(dp(36), dp(36)),
                )
            },
        )
    }
    val shown = preferences.getBoolean(MainActivity.CORRECTIONS_KEY, true)
    gapped(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                smallChip(tr("Keep showing"), shown) {
                    preferences.edit().putBoolean(MainActivity.CORRECTIONS_KEY, !shown).apply()
                    rerender("corrections", ::correctionsPanel)
                },
            )
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(smallChip(tr("Done"), main = true) { closePanel() })
        },
    )
}

internal fun MainActivity.gesturesPanel(): View = column().apply {
    addView(label(tr("Gestures and shortcuts"), 16f))
    val rows = listOf(
        tr("Hold or hover over a tool") to tr("Plays a short demo of what it does."),
        tr("Tap with two fingers") to tr("Undo. Hold them down to keep undoing."),
        tr("Tap with three fingers") to tr("Redo. Hold them down to keep redoing."),
        tr("Tap with four fingers") to tr("Hide or show the tools."),
        tr("Pinch and turn") to tr("Zoom and rotate the canvas. A quick pinch inward fits it again, and nearly straight settles straight."),
        tr("Hold a finger or the pen still") to tr("Pick a color from the canvas or a reference."),
        tr("Hold the pen at the end of a stroke") to tr("Turns it into a clean line, ellipse, or box."),
        tr("Drag a color onto the canvas") to tr("Fills the area where you let go."),
        tr("Tap the name of your layer") to tr("Rename it right there."),
        tr("Slide a layer sideways") to tr("Left to duplicate or delete it, right to choose several."),
        tr("Hold a layer and drag") to tr("Moves it up or down the list."),
        tr("Double-tap a reference") to tr("Fits the whole image again. Two fingers zoom and turn it."),
        tr("Pen side button") to tr("Picks a color, erases, or undoes. Choose in this menu."),
        tr("Hold a bar button") to tr("Lifts it like a drop of ink, to carry to another bar."),
        tr("Keyboard") to tr("B brush, E eraser, [ and ] size, Tab hides the tools, Ctrl+Z undo, Ctrl+Shift+Z or Ctrl+Y redo."),
    )
    rows.forEach { (gesture, effect) ->
        gapped(
            column().apply {
                addView(label(gesture, 14f))
                addView(label(effect, 12f, MUTED_TEXT))
            },
        )
    }
}
