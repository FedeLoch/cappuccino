package art.cappuccino.paint

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import kotlin.math.max
import kotlin.math.roundToInt

// Adjustments and filters. Part of MainActivity, which holds the state.

private const val FILTER_STEPS = 240
// The Curves line's color for each channel: value, red, green, blue.
private val CURVE_COLORS = listOf(TEXT_COLOR, 0xFFE0604A.toInt(), 0xFF6BBF6A.toInt(), 0xFF5B8FE0.toInt())
private const val SOFT_LIGHT_BLEND = 6

internal fun MainActivity.adjustPanel(): View = column().apply {
    addView(label(tr("Adjust layer"), 16f))
    adjustment = floatArrayOf(0f, 1f, 0f, 0f, 0f, 0f)
    pushAdjustment()
    fun slider(title: String, index: Int, low: Float, high: Float, start: Int) {
        addView(toolSlider(title, start) {
            adjustment[index] = low + (high - low) * it / 100f
            pushAdjustment()
        })
    }
    slider(tr("Hue"), 0, -0.5f, 0.5f, 50)
    slider(tr("Saturation"), 1, 0f, 2f, 50)
    slider(tr("Brightness"), 2, -0.5f, 0.5f, 50)
    slider(tr("Shadows"), 3, -0.5f, 0.5f, 50)
    slider(tr("Midtones"), 4, -0.5f, 0.5f, 50)
    slider(tr("Highlights"), 5, -0.5f, 0.5f, 50)
    gapped(
        wrapRow(
            listOf(
                smallChip(tr("Cancel")) { closePanel() },
                smallChip(tr("Apply"), main = true) {
                    panelKey = ""
                    panel?.dismiss()
                    applyAdjustment()
                },
            ),
        ),
    )
}

internal fun MainActivity.filterPanel(): View = column().apply {
    addView(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(tr("Filters"), 16f), LinearLayout.LayoutParams(0, -2, 1f))
            // Which layer it lands on, since the panel covers the layer list.
            activeLayer()?.let { layer ->
                addView(
                    label(layer.name, 12f, MUTED_TEXT).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        maxWidth = dp(140)
                    },
                )
            }
        },
    )
    val kinds = (FILTERS + CURVES_KIND).associateBy { it.id }
    gapped(
        segmented(FILTER_GROUPS.map { tr(it.first) }, filterGroup) {
            filterGroup = it
            chooseFilter(kinds.getValue(FILTER_GROUPS[it].second.first()))
        },
    )
    gapped(tileGrid(FILTER_GROUPS[filterGroup].second.map(kinds::getValue).map { kind -> iconTile(filterIcon(kind), tr(kind.label), kind === filter) { chooseFilter(kind) } }))
    gapped(label(tr(filter.about), 12f, MUTED_TEXT))
    if (filter === CURVES_KIND) {
        gapped(
            segmented(CURVE_CHANNELS.map { tr(it) }, curveChannel) {
                curveChannel = it
                rerender("filter", ::filterPanel)
            },
        )
        gapped(
            CurvesEditor(context, curves[curveChannel], CURVE_COLORS[curveChannel]) { pushFilter() },
        )
    }
    // Its place on the canvas is set by dragging there, so those two need no sliders.
    val placed = if (filter.place >= 0) filter.place..filter.place + 1 else IntRange.EMPTY
    filter.sliders.forEachIndexed { index, slider -> if (index !in placed) addView(filterSlider(slider, index)) }
    if (filter.usesColor) {
        gapped(label(tr("Color"), 12f, MUTED_TEXT))
        gapped(filterColors())
    }
    gapped(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(compareChip())
            addView(smallChip(tr("Reset")) { chooseFilter(filter) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(smallChip(tr("Cancel")) { closePanel() })
            addView(
                smallChip(tr("Apply"), main = true) {
                    panelKey = ""
                    panel?.dismiss()
                    stopPlacingFilter()
                    commitFilter()
                },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
            )
        },
    )
}

internal fun MainActivity.filterIcon(kind: FilterKind) = when (kind.id) {
    1 -> R.drawable.ic_fx_blur
    2 -> R.drawable.ic_fx_motion
    3 -> R.drawable.ic_fx_sharpen
    4 -> R.drawable.ic_fx_noise
    5 -> R.drawable.ic_fx_gradient_map
    6 -> R.drawable.ic_fx_levels
    7 -> R.drawable.ic_fx_depth
    8 -> R.drawable.ic_fx_light
    10 -> R.drawable.ic_fx_balance
    11 -> R.drawable.ic_fx_recolor
    12 -> R.drawable.ic_fx_bloom
    13 -> R.drawable.ic_fx_halftone
    14 -> R.drawable.ic_fx_chromatic
    15 -> R.drawable.ic_fx_glitch
    16 -> R.drawable.ic_fx_zoom
    17 -> R.drawable.ic_fx_lamp
    18 -> R.drawable.ic_fx_rim
    19 -> R.drawable.ic_fx_rays
    20 -> R.drawable.ic_fx_shadow
    21 -> R.drawable.ic_fx_daylight
    22 -> R.drawable.ic_fx_paper
    23 -> R.drawable.ic_fx_impasto
    24 -> R.drawable.ic_fx_watercolor
    25 -> R.drawable.ic_fx_hue
    else -> R.drawable.ic_fx_curves
}

/** A slider with its name on the left and its value, in pixels, degrees, or percent, on the right. */
internal fun MainActivity.filterSlider(
    slider: FilterSlider, index: Int, values: FloatArray = filterValues, push: () -> Unit = ::pushFilter,
): View = column().apply {
    val span = slider.high - slider.low
    val value = label(tr(filterValueText(slider, values[index])), 12f)
    gapped(
        LinearLayout(context).apply {
            addView(label(tr(slider.label), 12f, MUTED_TEXT), LinearLayout.LayoutParams(0, -2, 1f))
            addView(value)
        },
    )
    addView(
        SeekBar(context).apply {
            max = FILTER_STEPS
            progress = ((values[index] - slider.low) / span * FILTER_STEPS).roundToInt()
            contentDescription = tr(slider.label)
            progressTintList = ColorStateList.valueOf(SELECTED)
            thumbTintList = ColorStateList.valueOf(SELECTED)
            onChange {
                values[index] = slider.low + span * it / FILTER_STEPS
                value.text = tr(filterValueText(slider, values[index]))
                push()
            }
        },
    )
}

/** Your color and recent ones, for the filters that tint; picking one updates the preview. */
internal fun MainActivity.filterColors(): View = colorRow(canvas.brushColor) { color ->
    setColor(color)
    pushFilter()
    rerender("filter", ::filterPanel)
}

/** [current], your color, and recent ones, with [current] marked. */
internal fun MainActivity.colorRow(current: Int, pick: (Int) -> Unit): View = LinearLayout(this).apply {
    (listOf(current, canvas.brushColor) + recentColors).distinct().take(8).forEach { color ->
        addView(
            View(context).apply {
                background = if (color == current) swatchBackground(color) else rounded(color, 12)
                contentDescription = tr("Color swatch")
                setOnClickListener { pick(color) }
            },
            LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) },
        )
    }
}

/** Held down, shows the layer as it was; let go and the filter is back. */
@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.compareChip(show: (Boolean) -> Unit = { showFilter(it) }): View = smallChip(tr("Compare")) { }.apply {
    contentDescription = tr("Hold to see the layer without the filter")
    setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                background = rounded(SELECTED, 14)
                setTextColor(SURFACE)
                show(false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                background = rounded(SURFACE_RAISED, 14)
                setTextColor(TEXT_COLOR)
                show(true)
            }
        }
        true
    }
}

/** Moves a filter's lamp, or whatever else it places, with one finger while its panel is open. */
internal fun MainActivity.filterTouch(event: MotionEvent): Boolean {
    val place = filter.place
    if (panelKey != "filter" || place < 0) return touchBeforeFilter?.invoke(event) ?: false
    if (event.pointerCount > 1) return true
    val spot = canvas.screenToCanvas(event.x, event.y)
    filterValues[place] = (spot[0] / document.width).coerceIn(0f, 1f)
    filterValues[place + 1] = (spot[1] / document.height).coerceIn(0f, 1f)
    pushFilter()
    if (event.actionMasked == MotionEvent.ACTION_UP) rerender("filter", ::filterPanel)
    return true
}

internal fun MainActivity.chooseFilter(kind: FilterKind) {
    if (kind === CURVES_KIND) {
        curves = List(CURVE_CHANNELS.size) { straightCurve() }
        curveChannel = 0
    }
    filter = kind
    filterGroup = FILTER_GROUPS.indexOfFirst { kind.id in it.second }.coerceAtLeast(0)
    filterValues = FloatArray(FILTER_VALUES).also { values -> kind.sliders.forEachIndexed { i, s -> values[i] = s.start } }
    pushFilter()
    rerender("filter", ::filterPanel)
}

/**
 * Adds a layer that recolors everything below it and stays editable. A selection limits where it
 * shows, as with masks: its own paint hides it.
 */
internal fun MainActivity.addAdjustment(kind: FilterKind = HUE_KIND) {
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    setEditingMask(false)
    val id = document.nextLayerId++
    engineLayers.add(id)
    canvas.act {
        NativeEngine.createLayer(it, id)
        NativeEngine.hideOutsideSelection(it, id)
        NativeEngine.clearSelection(it)
    }
    markSelection(false)
    editLayers {
        val active = activeLayer()
        val index = document.layers.indexOfLast { it.id == active?.id } + 1
        document.layers.add(
            index,
            LayerInfo(id, tr(kind.label), groupId = active?.groupId ?: 0, adjust = Adjustment.of(kind, canvas.brushColor)),
        )
        document.activeLayer = id
    }
    openAdjustment()
}

internal fun MainActivity.openAdjustment() {
    if (activeLayer()?.adjust == null) return
    closePanel()
    curveChannel = 0
    showPanel("adjustment", adjustmentPanel())
}

/** Changes the active adjustment. A run of changes, such as a slider drag, undoes in one step. */
internal fun MainActivity.setAdjustmentLayer(adjust: Adjustment) {
    val id = activeLayer()?.takeIf { it.adjust != null }?.id ?: return
    editLayers(mergeKey = "adjust$id-${adjust.kind}", structural = false) { layerById(id)?.adjust = adjust }
}

internal fun MainActivity.chooseAdjustment(kind: FilterKind) {
    val layer = activeLayer() ?: return
    val before = ADJUSTMENT_KINDS.firstOrNull { it.id == layer.adjust?.kind }
    editLayers(structural = false) {
        // It keeps a name you gave it, and otherwise goes by what it does.
        if (before != null && layer.name == tr(before.label)) layer.name = tr(kind.label)
        layer.adjust = Adjustment.of(kind, layer.adjust?.color ?: canvas.brushColor)
    }
    curveChannel = 0
    rerender("adjustment", ::adjustmentPanel)
}

/** True, with a word about it, when the active layer has no paint of its own to work on. */
internal fun MainActivity.onAdjustment(strokesToo: Boolean = false): Boolean {
    // 3D layers hold strokes, so tools that change paint don't apply.
    if (activeLayer()?.sketch == true && !editingMask && !strokesToo) {
        say(tr("That works on paint. Convert this 3D layer to 2D first, from Layers."), long = true)
        return true
    }
    if (activeLayer()?.adjust == null) return false
    say(tr("This layer only changes color. Pick a layer with paint first."))
    return true
}

internal fun MainActivity.adjustmentPanel(): View = column().apply {
    val layer = activeLayer() ?: return@apply
    val adjust = layer.adjust ?: return@apply
    val kind = ADJUSTMENT_KINDS.first { it.id == adjust.kind }
    addView(label(tr("Adjustment layer"), 16f))
    gapped(label(tr("Recolors everything below it. Paint on it to hide the effect, and erase to bring it back."), 12f, MUTED_TEXT))
    gapped(tileGrid(ADJUSTMENT_KINDS.map { each -> iconTile(filterIcon(each), tr(each.label), each === kind) { if (each !== kind) chooseAdjustment(each) } }, columns = 4))
    if (kind === CURVES_KIND) {
        gapped(
            segmented(CURVE_CHANNELS.map { tr(it) }, curveChannel) {
                curveChannel = it
                rerender("adjustment", ::adjustmentPanel)
            },
        )
        val lines = adjust.curves.map { line -> line.map { it.toFloatArray() }.toMutableList() }
        gapped(
            CurvesEditor(context, lines[curveChannel], CURVE_COLORS[curveChannel]) {
                setAdjustmentLayer(adjust.with(curves = lines.map { line -> line.map { it.toList() } }))
            },
        )
    }
    val values = adjust.values.toFloatArray()
    fun push() = setAdjustmentLayer((activeLayer()?.adjust ?: adjust).with(values = values.toList()))
    kind.sliders.forEachIndexed { index, slider -> addView(filterSlider(slider, index, values, ::push)) }
    if (kind.usesColor) {
        gapped(label(tr("Color"), 12f, MUTED_TEXT))
        gapped(
            colorRow(adjust.color) { color ->
                setAdjustmentLayer((activeLayer()?.adjust ?: adjust).with(color = color))
                rerender("adjustment", ::adjustmentPanel)
            },
        )
    }
    gapped(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                compareChip { shown ->
                    if (shown) {
                        syncLayers(structural = false)
                    } else {
                        canvas.act { NativeEngine.setLayerProperties(it, layer.id, 1f, false, 0, layer.clip) }
                    }
                }.apply { contentDescription = tr("Hold to see the artwork without this adjustment") },
            )
            addView(smallChip(tr("Reset")) { chooseAdjustment(kind) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(
                smallChip(tr("Remove")) {
                    closePanel()
                    activeLayer()?.let(::deleteLayer)
                },
            )
            addView(smallChip(tr("Done"), main = true) { closePanel() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        },
    )
}

internal fun MainActivity.openFilters() {
    if (activeLayer()?.adjust != null) return openAdjustment()
    if (onAdjustment()) return
    setEditingMask(false)
    closePanel()
    chooseFilter(filter)
    touchBeforeFilter = canvas.guideTouch
    canvas.guideTouch = ::filterTouch
    showPanel("filter", filterPanel())
}

internal fun MainActivity.pushFilter() = showFilter(true)

internal fun MainActivity.stopPlacingFilter() {
    canvas.guideTouch = touchBeforeFilter
    touchBeforeFilter = null
}

internal fun MainActivity.showFilter(shown: Boolean, shadeOnly: Boolean = false) {
    val id = filter.id
    val values = engineFilterValues(filter, filterValues)
    val color = canvas.brushColor
    // The light filter reads its color slot as a switch: shading alone, for its own layer.
    val rgb = if (id == LIGHT_FILTER) {
        floatArrayOf(0f, if (shadeOnly) 1f else 0f, 0f)
    } else {
        floatArrayOf(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f)
    }
    val table = if (filter === CURVES_KIND) curvesBytes(curves) else null
    canvas.act {
        table?.let { bytes -> NativeEngine.setCurves(it, bytes) }
        NativeEngine.setFilter(it, shown, id, values, rgb)
    }
}

/** Light lands on a copy of the layer, clipped to it in Soft light, so it stays editable. */
internal fun MainActivity.commitLight() {
    val source = activeLayer() ?: return
    duplicateLayer(source)
    val light = activeLayer() ?: return
    if (light.id == source.id) return
    editLayers(structural = false) {
        light.name = tr("%1 light", source.name)
        light.clip = true
        light.blend = SOFT_LIGHT_BLEND
        light.opacity = 1f
    }
    showFilter(true, shadeOnly = true)
    canvas.act { NativeEngine.commitFilter(it) }
    history.record(Edit.Stroke)
    markUnsaved()
    refreshLayers()
}

internal fun MainActivity.commitFilter() {
    if (filter.id == LIGHT_FILTER) {
        commitLight()
        return
    }
    pushFilter()
    canvas.act { NativeEngine.commitFilter(it) }
    history.record(Edit.Stroke)
    markUnsaved()
}

internal fun MainActivity.applyFilter(kind: FilterKind, vararg values: Float) {
    filter = kind
    filterValues = FloatArray(FILTER_VALUES).also { values.copyInto(it) }
    commitFilter()
}

internal fun MainActivity.applyAdjustment(values: FloatArray = adjustment) {
    adjustment = values
    pushAdjustment()
    canvas.act { NativeEngine.commitAdjustment(it) }
    history.record(Edit.Stroke)
    markUnsaved()
}

internal fun MainActivity.hideActiveGroup() {
    val id = activeLayer()?.groupId ?: return
    editLayers(structural = false) { document.groups.firstOrNull { it.id == id }?.visible = false }
}

internal fun MainActivity.pushAdjustment() {
    val values = adjustment.copyOf()
    canvas.act { NativeEngine.setAdjustment(it, true, values) }
}
