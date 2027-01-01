package art.cappuccino.paint

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import kotlin.math.hypot
import kotlin.math.roundToInt

// Choosing, mixing, and saving colors. Part of MainActivity, which holds the state.

private const val DROP_SIZE = 28
private const val DROP_LIFT = 40

internal fun MainActivity.setColor(color: Int) {
    canvas.brushColor = color
    companion.bodyColor = color
    peek?.bodyColor = color
    peekHands?.bodyColor = color
    swatch?.background = swatchBackground(color)
    if (canvas.brushKind.isEraser) selectTool(lastBrush)
}

/** A brush's pressure curve; one never changed starts from its old soft-to-firm setting. */
internal fun MainActivity.pressurePoints(kind: BrushKind): MutableList<FloatArray> =
    curveFromText(preferences.getString("pcurve-${kind.id}", null))
        ?: gammaCurve(preferences.getFloat("pressure-${kind.id}", preferences.getFloat("pressureGamma", 0.75f)))

/** Dragging a color out of [source] and letting go over the canvas fills the area there. */
@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.dropColorFrom(source: View, color: () -> Int?) {
    val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop * 2
    val size = dp(DROP_SIZE)
    // The drop sits above the finger, so you can see where it lands.
    val lift = dp(DROP_LIFT)
    var startX = 0f
    var startY = 0f
    var drop: PopupWindow? = null
    source.setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                drop = null
            }
            MotionEvent.ACTION_MOVE -> {
                val picked = color() ?: return@setOnTouchListener true
                if (drop == null && hypot(event.rawX - startX, event.rawY - startY) > slop) {
                    closePanel()
                    val dot = View(this).apply { background = rounded(picked, DROP_SIZE / 2).apply { setStroke(dp(2), TEXT_COLOR) } }
                    drop = PopupWindow(dot, size, size).apply {
                        isClippingEnabled = false
                        isTouchable = false
                        showAtLocation(canvas, Gravity.NO_GRAVITY, event.rawX.toInt() - size / 2, event.rawY.toInt() - lift - size / 2)
                    }
                }
                drop?.update(event.rawX.toInt() - size / 2, event.rawY.toInt() - lift - size / 2, -1, -1)
            }
            MotionEvent.ACTION_UP -> {
                val shown = drop
                drop = null
                if (shown == null) {
                    view.performClick()
                } else {
                    shown.dismiss()
                    dropColorAt(color() ?: return@setOnTouchListener true, event.rawX, event.rawY - lift)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                drop?.dismiss()
                drop = null
            }
        }
        true
    }
}

internal fun MainActivity.dropColorAt(color: Int, rawX: Float, rawY: Float) {
    val origin = IntArray(2).also(canvas::getLocationOnScreen)
    val x = rawX - origin[0]
    val y = rawY - origin[1]
    if (x !in 0f..canvas.width.toFloat() || y !in 0f..canvas.height.toFloat()) return
    val spot = canvas.screenToCanvas(x, y)
    if (spot[0] !in 0f..document.width.toFloat() || spot[1] !in 0f..document.height.toFloat()) return
    setColor(color)
    rememberColor()
    fillAt(spot[0].toInt(), spot[1].toInt())
}

internal fun MainActivity.place(content: View, gravity: Int, x: Int, y: Int) {
    val window = PopupWindow(
        content, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { isClippingEnabled = false }
    window.showAtLocation(canvas, gravity, x, y)
    chrome.add(window)
}

internal fun MainActivity.swatchRow(colors: List<Int>, size: Int = 34, onLongPress: (() -> Unit)? = null) =
    LinearLayout(this).apply {
        colors.forEach { color ->
            addView(
                View(context).apply {
                    background = rounded(color, 8)
                    contentDescription = tr("Color swatch")
                    setOnClickListener {
                        setColor(color)
                        rerender("color", ::colorPanel)
                    }
                    setOnLongClickListener {
                        onLongPress?.invoke()
                        onLongPress != null
                    }
                },
                LinearLayout.LayoutParams(0, dp(size), 1f).apply { marginEnd = dp(3) },
            )
        }
    }

internal fun MainActivity.rerender(key: String, content: () -> View) {
    if (panelKey != key) return
    hideHandles()
    val window = panel
    val body = window?.contentView as? ScrollView
    // The note's marks sit under its bubble, so that window still opens again above them.
    if (window == null || body == null || !window.isShowing || key == "companion") {
        window?.dismiss()
        showPanel(key, content())
        return
    }
    // Swaps the content inside the open window, so the panel doesn't blink or lose its scroll.
    val scroll = body.scrollY
    val next = content()
    body.removeAllViews()
    body.addView(next)
    val height = panelHeight(body, window.width)
    next.layout(body.paddingLeft, body.paddingTop, body.paddingLeft + next.measuredWidth, body.paddingTop + next.measuredHeight)
    body.scrollTo(0, scroll)
    window.update(window.width, height)
    if (key == "view") showViewHandles()
}

internal fun MainActivity.colorPanel(): View = column().apply {
    addView(colorChoices())
    gapped(label(tr("Eyedropper picks from"), 12f, MUTED_TEXT))
    addView(
        segmented(listOf(tr("Everything"), tr("This layer")), if (canvas.pickFromLayer) 1 else 0) { index ->
            canvas.pickFromLayer = index == 1
            preferences.edit().putBoolean("pickFromLayer", canvas.pickFromLayer).apply()
            rerender("color", ::colorPanel)
        },
    )
}

internal fun MainActivity.colorChoices(): View = column().apply {
    addView(
        segmented(listOf(tr("Picker"), tr("Mixer"), tr("Light"), tr("Harmony"), tr("Palettes")), colorTab) {
            colorTab = it
            lightBase = canvas.brushColor
            rerender("color", ::colorPanel)
        },
    )
    when (colorTab) {
        0 -> {
            gapped(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        View(context).apply {
                            background = swatchBackground(colorBeforePanel)
                            contentDescription = tr("Previous color")
                            setOnClickListener {
                                setColor(colorBeforePanel)
                                rerender("color", ::colorPanel)
                            }
                        },
                        LinearLayout.LayoutParams(dp(44), dp(30)),
                    )
                    addView(
                        View(context).apply {
                            background = swatchBackground(canvas.brushColor)
                            tag = "currentColor"
                        },
                        LinearLayout.LayoutParams(dp(44), dp(30)).apply { marginStart = dp(4) },
                    )
                    addView(
                        label(hex(canvas.brushColor), 13f, MUTED_TEXT).apply { tag = "hex" },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) },
                    )
                },
            )
            val header = this
            gapped(
                segmented(listOf("RGB", tr("By eye"), "CMYK"), pickerMode) {
                    pickerMode = it
                    rerender("color", ::colorPanel)
                },
            )
            fun show(color: Int) {
                header.findViewWithTag<View>("currentColor")?.background = swatchBackground(color)
                header.findViewWithTag<android.widget.TextView>("hex")?.text = hex(color)
                header.findViewWithTag<View>("printNote")?.visibility = if (printsDuller(color)) View.VISIBLE else View.INVISIBLE
                header.findViewWithTag<View>("printed")?.background = swatchBackground(printedColor(color))
            }
            if (pickerMode == 2) {
                val amounts = inks?.takeIf { inkColor(it) == canvas.brushColor } ?: toCmyk(canvas.brushColor)
                inks = amounts
                listOf("Cyan", "Magenta", "Yellow", "Black").forEachIndexed { index, name ->
                    addView(toolSlider(tr(name), (amounts[index] * 100).roundToInt()) {
                        amounts[index] = it / 100f
                        val color = inkColor(amounts)
                        setColor(color)
                        show(color)
                    })
                }
            } else {
                val pick = { color: Int ->
                    setColor(color)
                    show(color)
                }
                val picker = if (pickerMode == 1) LightnessPicker(context, canvas.brushColor, pick) else ColorPicker(context, canvas.brushColor, onPick = pick)
                gapped(picker.apply { minimumHeight = dp(230) })
                if (pickerMode == 1) gapped(label(tr("Every color on a row looks equally light."), 12f, MUTED_TEXT))
                gapped(
                    LinearLayout(context).apply {
                        tag = "printNote"
                        gravity = Gravity.CENTER_VERTICAL
                        addView(View(context).apply { tag = "printed" }, LinearLayout.LayoutParams(dp(28), dp(22)))
                        addView(
                            label(tr("Prints duller"), 12f, MUTED_TEXT),
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
                        )
                        addView(
                            smallChip(tr("Use this")) {
                                setColor(printedColor(canvas.brushColor))
                                rerender("color", ::colorPanel)
                            },
                        )
                    },
                )
                show(canvas.brushColor)
            }
            gapped(label(tr("Values of this hue"), 13f, MUTED_TEXT))
            addView(swatchRow(valueScale(canvas.brushColor)))
            if (recentColors.isNotEmpty()) {
                gapped(label(tr("Recent"), 13f, MUTED_TEXT))
                addView(swatchRow(recentColors, 28))
            }
        }
        1 -> colorMixer()
        2 -> colorInLight()
        3 -> harmoniesFor(canvas.brushColor).forEach { harmony ->
            gapped(label(tr(harmony.name), 13f, MUTED_TEXT))
            addView(swatchRow(harmony.colors))
        }
        else -> {
            gapped(
                wrapRow(
                    listOf(
                        smallChip(tr("From artwork")) { paletteFromArtwork() },
                        chip(tr("From reference")) {
                    val reference = references.values.lastOrNull()
                    if (reference == null) {
                        say(tr("Open a reference first"))
                    } else {
                        onReferencePalette(reference)
                    }
                },
                        smallChip(tr("Save recent")) {
                            if (recentColors.size < 2) {
                                say(tr("Use at least two colors first"))
                            } else {
                                store.addPalette(tr("Recent colors"), recentColors.toList())
                                rerender("color", ::colorPanel)
                            }
                        },
                    ),
                ),
            )
            store.palettes().forEach { palette ->
                gapped(label(tr(palette.name), 13f, MUTED_TEXT))
                addView(swatchRow(palette.colors, onLongPress = { confirmDeletePalette(palette) }))
            }
            STARTER_PALETTES.forEach { palette ->
                gapped(label(tr(palette.name), 13f, MUTED_TEXT))
                addView(swatchRow(palette.colors))
            }
        }
    }
}

internal fun MainActivity.hex(color: Int) = String.format("#%06X", color and 0xFFFFFF)

internal fun MainActivity.confirmDeletePalette(palette: Palette) = confirmSheet(tr("Delete %1?", tr(palette.name)), null) {
    store.deletePalette(palette.id)
    rerender("color", ::colorPanel)
}

internal fun MainActivity.savePalette(name: String, colors: List<Int>) {
    runOnUiThread {
        if (isDestroyed) return@runOnUiThread
        if (colors.isEmpty()) {
            say(tr("There aren't any colors to collect yet"))
            return@runOnUiThread
        }
        store.addPalette(name, colors)
        rerender("color", ::colorPanel)
    }
}

internal fun MainActivity.paletteFromArtwork() {
    val width = ArtworkStore.THUMBNAIL_WIDTH
    val height = document.thumbnailHeight
    canvas.snapshot { engine ->
        val buffer = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readComposite(engine, width, height, buffer)
        saver.execute {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(buffer)
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            bitmap.recycle()
            savePalette(tr("%1 colors", document.name), extractPalette(pixels))
        }
    }
}
