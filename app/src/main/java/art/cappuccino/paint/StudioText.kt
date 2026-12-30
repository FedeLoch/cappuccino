package art.cappuccino.paint

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Text layers and pictures added as layers. Part of MainActivity, which holds the state.

private const val DEFAULT_TEXT_SIZE = 0.05f
private const val TEXT_PREVIEW_HEIGHT = 110

internal fun MainActivity.askForText(editing: LayerInfo? = null) {
    showTextSheet(
        TextDraft(
            editing, editing?.text.orEmpty(), editing?.textStyle ?: lastTextStyle,
            editing?.textSize?.takeIf { it > 0f } ?: DEFAULT_TEXT_SIZE, editing?.textColor ?: canvas.brushColor,
        ),
    )
}

/** Sets text with a live preview: font, weight, size, spacing, and alignment. */
internal fun MainActivity.showTextSheet(draft: TextDraft) {
    val dialog = android.app.Dialog(this)
    val light = Color.luminance(draft.color) < 0.5f
    val previewWidth = min(dp(480), resources.displayMetrics.widthPixels - dp(72))
    val previewHeight = dp(TEXT_PREVIEW_HEIGHT)
    // Painted by the same code as the canvas, so outline, shadow, and turn show as they will land.
    val preview = android.widget.ImageView(this).apply {
        background = rounded(if (light) FOAM else ESPRESSO, 12)
        clipToOutline = true
    }
    var shown: Bitmap? = null
    fun refreshPreview() {
        val page = Bitmap.createBitmap(previewWidth, previewHeight, Bitmap.Config.ARGB_8888)
        val text = draft.text.ifBlank { tr("Your title") }
        val lines = text.count { it == '\n' } + 1
        val balloon = draft.style.balloon > 0
        val size = previewHeight * (if (balloon) 0.8f else 0.5f) / max(1f, lines * draft.style.leading + if (balloon) 2.8f else 0f)
        val (shiftX, shiftY) = letteringShift(this, text, draft.style, size)
        drawLettering(this, android.graphics.Canvas(page), text, draft.style, size, draft.color, previewWidth / 2f - shiftX, previewHeight / 2f - shiftY)
        preview.setImageBitmap(page)
        shown?.recycle()
        shown = page
    }
    val input = EditText(this).apply {
        hint = tr("Your text")
        setText(draft.text)
        setTextColor(TEXT_COLOR)
        setHintTextColor(MUTED_TEXT)
        background = rounded(SURFACE_RAISED, 10)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        minLines = 2
        gravity = Gravity.TOP or Gravity.START
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: android.text.Editable?) {
                draft.text = text.toString()
                refreshPreview()
            }
        })
    }
    val options = column()
    fun showSpacing() {
        options.gapped(
            valueSlider(tr("Size"), 10, 300, (draft.size * 1000).roundToInt(), { "%.1f%%".format(it / 10f) }) {
                draft.size = it / 1000f
            },
        )
        options.gapped(
            valueSlider(tr("Letter spacing"), -10, 60, (draft.style.tracking * 100).roundToInt(), { "%+d".format(it) }) {
                draft.style = draft.style.copy(tracking = it / 100f)
                refreshPreview()
            },
        )
        options.gapped(
            valueSlider(tr("Line spacing"), 70, 200, (draft.style.leading * 100).roundToInt(), { "%.2f×".format(it / 100f) }) {
                draft.style = draft.style.copy(leading = it / 100f)
                refreshPreview()
            },
        )
    }
    fun showOptions() {
        options.removeAllViews()
        options.addView(label(tr("Font"), 12f, MUTED_TEXT))
        val fonts = SYSTEM_FONTS.map { it.first to tr(it.second) } + importedFonts(this)
        options.gapped(
            wrapRow(
                fonts.map { (key, name) ->
                    smallChip(name, draft.style.font == key) {
                        draft.style = draft.style.copy(font = key)
                        refreshPreview()
                        showOptions()
                    }.apply { typeface = typefaceFor(context, TextStyle(font = key)) }
                } + smallChip("+ ${tr("Font file")}") {
                    draft.text = input.text.toString()
                    textDraft = draft
                    dialog.dismiss()
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                        PICK_FONT,
                    )
                },
            ),
        )
        options.gapped(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    smallChip(tr("Bold"), draft.style.bold) {
                        draft.style = draft.style.copy(bold = !draft.style.bold)
                        refreshPreview()
                        showOptions()
                    }.apply { typeface = Typeface.DEFAULT_BOLD },
                )
                addView(
                    smallChip(tr("Italic"), draft.style.italic) {
                        draft.style = draft.style.copy(italic = !draft.style.italic)
                        refreshPreview()
                        showOptions()
                    }.apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC) },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
                )
                addView(
                    segmented(listOf(tr("Left"), tr("Center"), tr("Right")), draft.style.align) {
                        draft.style = draft.style.copy(align = it)
                        refreshPreview()
                        showOptions()
                    },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
                )
            },
        )
        options.gapped(label(tr("Balloon"), 12f, MUTED_TEXT))
        options.addView(
            segmented(BALLOONS.map(::tr), draft.style.balloon) {
                // Balloons bring their own line and paper.
                draft.style = if (it == 0) draft.style.copy(balloon = 0) else draft.style.copy(balloon = it, turn = 0, outline = 0f, shadow = false)
                refreshPreview()
                showOptions()
            },
        )
        if (draft.style.balloon > 0) {
            if (draft.style.balloon != CAPTION_BALLOON) {
                options.gapped(label(tr("Tail"), 12f, MUTED_TEXT))
                options.addView(
                    segmented(BALLOON_TAILS.map(::tr), draft.style.tail) {
                        draft.style = draft.style.copy(tail = it)
                        refreshPreview()
                        showOptions()
                    },
                )
            }
            showSpacing()
            return
        }
        val turns = listOf(0, 90, -90)
        options.gapped(label(tr("Direction"), 12f, MUTED_TEXT))
        options.addView(
            segmented(listOf(tr("Across"), tr("Down the spine"), tr("Up the spine")), turns.indexOf(draft.style.turn).coerceAtLeast(0)) {
                draft.style = draft.style.copy(turn = turns[it])
                refreshPreview()
                showOptions()
            },
        )
        options.gapped(
            valueSlider(tr("Outline"), 0, 10, (draft.style.outline * 100).roundToInt(), { if (it == 0) tr("Off") else "$it" }) {
                draft.style = draft.style.copy(outline = it / 100f)
                refreshPreview()
            },
        )
        options.gapped(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                listOf(Color.BLACK to tr("Dark outline"), Color.WHITE to tr("Light outline")).forEach { (tone, name) ->
                    addView(
                        smallChip(name, draft.style.outline > 0f && draft.style.outlineColor == tone) {
                            draft.style = draft.style.copy(outlineColor = tone, outline = draft.style.outline.takeIf { it > 0f } ?: 0.03f)
                            refreshPreview()
                            showOptions()
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) },
                    )
                }
                addView(
                    smallChip(tr("Shadow"), draft.style.shadow) {
                        draft.style = draft.style.copy(shadow = !draft.style.shadow)
                        refreshPreview()
                        showOptions()
                    },
                )
            },
        )
        showSpacing()
    }
    showOptions()
    refreshPreview()
    val body = column().apply {
        background = rounded(SURFACE, 20)
        setPadding(dp(20), dp(18), dp(20), dp(18))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(if (draft.editing == null) tr("Add text") else tr("Edit text"), 18f), LinearLayout.LayoutParams(0, -2, 1f))
                addView(smallChip(tr("Cancel")) { dialog.dismiss() })
                addView(
                    smallChip(if (draft.editing == null) tr("Add") else tr("Save"), main = true) {
                        val text = input.text.toString()
                        if (text.isBlank()) return@smallChip
                        dialog.dismiss()
                        lastTextStyle = draft.style
                        val editing = draft.editing
                        if (editing == null) addText(text, draft.size, draft.style) else replaceText(editing, text, draft.size, draft.style)
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
                )
            },
        )
        gapped(input)
        gapped(preview)
        (preview.layoutParams as LinearLayout.LayoutParams).height = previewHeight
        gapped(options)
    }
    dialog.setOnDismissListener { preview.setImageDrawable(null) }
    dialog.setContentView(ScrollView(this).apply { addView(body) })
    dialog.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        setLayout(min(dp(520), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
        setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    dialog.show()
}

internal fun MainActivity.valueSlider(name: String, from: Int, to: Int, value: Int, show: (Int) -> String, change: (Int) -> Unit): View = column().apply {
    val shown = label(show(value.coerceIn(from, to)), 12f, TEXT_COLOR)
    addView(
        LinearLayout(context).apply {
            addView(label(name, 12f, MUTED_TEXT), LinearLayout.LayoutParams(0, -2, 1f))
            addView(shown)
        },
    )
    addView(
        SeekBar(context).apply {
            min = from
            max = to
            progress = value.coerceIn(from, to)
            contentDescription = name
            progressTintList = ColorStateList.valueOf(SELECTED)
            thumbTintList = ColorStateList.valueOf(SELECTED)
            onChange {
                shown.text = show(it)
                change(it)
            }
        },
    )
}

internal fun MainActivity.drawTextPage(text: String, style: TextStyle, size: Float, color: Int, centerX: Float, centerY: Float): java.nio.ByteBuffer {
    val page = Bitmap.createBitmap(document.width, document.height, Bitmap.Config.ARGB_8888)
    drawLettering(this, android.graphics.Canvas(page), text, style, size, color, centerX, centerY)
    val pixels = ArtworkStore.pixelBuffer(document.width, document.height)
    page.copyPixelsToBuffer(pixels)
    page.recycle()
    pixels.rewind()
    return pixels
}

/** Swaps in freshly set text where the old text now sits, so editing it keeps your placement. */
internal fun MainActivity.replaceText(layer: LayerInfo, text: String, heightShare: Float, style: TextStyle = layer.textStyle) {
    val width = TEXT_FIND_WIDTH
    val height = max(1, width * document.height / document.width)
    val small = ArtworkStore.pixelBuffer(width, height)
    val color = layer.textColor
    val id = document.nextLayerId++
    engineLayers.add(id)
    canvas.act { engine ->
        NativeEngine.readLayerThumbnail(engine, layer.id, width, height, small)
        small.rewind()
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (small.get((y * width + x) * 4 + 3).toInt() and 0xFF <= 8) continue
                left = min(left, x)
                right = max(right, x)
                top = min(top, y)
                bottom = max(bottom, y)
            }
        }
        val found = right >= 0
        val centerX = if (found) (left + right + 1) / 2f / width * document.width else document.width / 2f
        val centerY = if (found) (top + bottom + 1) / 2f / height * document.height else document.height / 2f
        // Balloons are found by their middle, tail included, so the words stay where they were.
        val (shiftX, shiftY) = letteringShift(this, layer.text.orEmpty(), layer.textStyle, document.height * layer.textSize)
        val pixels = drawTextPage(text, style, document.height * heightShare, color, centerX - shiftX, centerY - shiftY)
        NativeEngine.createLayer(engine, id)
        NativeEngine.writeLayer(engine, id, pixels)
        NativeEngine.markLayerDirty(engine, id)
        runOnUiThread {
            editLayers {
                val index = document.layers.indexOf(layer)
                document.layers[index] = layer.copy(
                    id = id, name = text.lineSequence().first().take(24), text = text, textSize = heightShare,
                    file = null, maskId = 0, maskFile = null, textStyle = style,
                )
                document.activeLayer = id
            }
            refreshLayers()
        }
    }
}

internal fun MainActivity.importLayerImage(uri: android.net.Uri) {
    val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null
    }?.take(24) ?: tr("Image")
    val width = document.width
    val height = document.height
    saver.execute {
        val image = runCatching {
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                val shrink = min(1f, min(width / info.size.width.toFloat(), height / info.size.height.toFloat()))
                decoder.setTargetSize(max(1, (info.size.width * shrink).toInt()), max(1, (info.size.height * shrink).toInt()))
            }
        }.getOrNull()
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (image == null) {
                say(tr("Couldn't read this image"))
            } else {
                addImage(image, name)
            }
        }
    }
}

/** Places an image in the middle of a new layer and starts a transform so it can be moved. */
internal fun MainActivity.addImage(image: Bitmap, name: String) {
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    setEditingMask(false)
    val page = Bitmap.createBitmap(document.width, document.height, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(page).drawBitmap(
        image, (document.width - image.width) / 2f, (document.height - image.height) / 2f,
        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
    )
    val pixels = ArtworkStore.pixelBuffer(document.width, document.height)
    page.copyPixelsToBuffer(pixels)
    page.recycle()
    image.recycle()
    pixels.rewind()
    val id = document.nextLayerId++
    engineLayers.add(id)
    canvas.act { engine ->
        NativeEngine.createLayer(engine, id)
        NativeEngine.writeLayer(engine, id, pixels)
        NativeEngine.markLayerDirty(engine, id)
    }
    editLayers {
        val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
        document.layers.add(index, LayerInfo(id, name))
        document.activeLayer = id
    }
    startTransform()
}

/** Draws text on a new layer and starts a transform so it can be placed. */
internal fun MainActivity.addText(text: String, heightShare: Float, style: TextStyle = TextStyle()) {
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    setEditingMask(false)
    val color = canvas.brushColor
    // On a book cover, new text starts where it belongs: the spine for turned text, otherwise the front.
    val print = document.print
    val folds = print?.folds()
    val front = when {
        print == null -> intArrayOf(0, 0, document.width, document.height)
        style.turn != 0 && folds != null -> print.front().let { intArrayOf(folds[0].toInt(), it[1], folds[1].toInt(), it[3]) }
        else -> print.front()
    }
    val pixels = drawTextPage(text, style, document.height * heightShare, color, (front[0] + front[2]) / 2f, (front[1] + front[3]) / 2f)
    val id = document.nextLayerId++
    engineLayers.add(id)
    canvas.act { engine ->
        NativeEngine.createLayer(engine, id)
        NativeEngine.writeLayer(engine, id, pixels)
        NativeEngine.markLayerDirty(engine, id)
    }
    editLayers {
        // Balloons go over everything, comic panels included.
        val index = if (style.balloon > 0) document.layers.size else document.layers.indexOfFirst { it.id == document.activeLayer } + 1
        document.layers.add(
            index,
            LayerInfo(id, text.lineSequence().first().take(24), text = text, textSize = heightShare, textColor = color, textStyle = style),
        )
        document.activeLayer = id
    }
    startTransform()
}
