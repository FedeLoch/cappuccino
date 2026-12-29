package art.cappuccino.paint

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

// The two toolbars, the sliders, and the panels' buttons. Part of MainActivity, which holds the state.

private const val MIN_BRUSH = 4
private const val MAX_BRUSH = 300
private const val RECENT_BRUSHES = 4
private const val SIZE_RING_MS = 700L
// The bar button to light for a panel: its own, or the one whose panel opened it.
private val PANEL_MARKS = PANEL_BUTTONS + mapOf(
    "filter" to "layers", "adjust" to "layers", "adjustment" to "layers", "figure" to "study", "model" to "study", "poses" to "study", "frames" to "view", "corrections" to "artwork",
)
private const val LIFT_MS = 380L
private const val DROP_WIDTH = 56
private const val DROP_HEIGHT = 70
private const val QUICK_COLORS = 4
private const val PEEK_OVERLAP = 24
private const val HANDS_OVERLAP = 19
private const val HANDS_OVERHANG = 1

/** Gives the canvas the shape and turning you picked for [kind], if you picked any. */
internal fun MainActivity.applyShape(kind: BrushKind) {
    val shape = preferences.getString("shape-${kind.id}", null)
    if (shape == null || shape == BRUSH_SHAPES.first()) canvas.shapeTips.remove(kind.id) else canvas.shapeTips[kind.id] = shapeTip(shape, 1f - kind.hardness)
    if (preferences.contains("follow-${kind.id}")) {
        canvas.followChoices[kind.id] = preferences.getBoolean("follow-${kind.id}", false)
    } else {
        canvas.followChoices.remove(kind.id)
    }
    val surface = preferences.getString("surface-${kind.id}", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }
    if (surface?.size == 3) {
        canvas.surfaces[kind.id] = BrushSurface(surface[0], surface[1].toInt().coerceIn(PAPERS.indices), surface[2])
    } else {
        canvas.surfaces.remove(kind.id)
    }
}

/** The shapes a brush can paint with, each as a small picture of its tip. */
internal fun MainActivity.shapeRow(kind: BrushKind): View {
    val current = preferences.getString("shape-${kind.id}", null) ?: BRUSH_SHAPES.first()
    val grid = GridLayout(this).apply { columnCount = 5 }
    BRUSH_SHAPES.forEach { shape ->
        val tip = if (shape == BRUSH_SHAPES.first()) kind.tip ?: shapeTip("Round", 1f - kind.hardness) else shapeTip(shape, 1f - kind.hardness)
        val picture = Bitmap.createBitmap(BRUSH_TIP_SIZE, BRUSH_TIP_SIZE, Bitmap.Config.ARGB_8888).apply {
            setPixels(IntArray(tip.size) { Color.argb(tip[it].toInt() and 0xFF, 241, 239, 232) }, 0, BRUSH_TIP_SIZE, 0, 0, BRUSH_TIP_SIZE, BRUSH_TIP_SIZE)
        }
        grid.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = rounded(SURFACE_RAISED, 10).apply { if (shape == current) setStroke(dp(2), ACCENT) }
                setPadding(dp(4), dp(6), dp(4), dp(4))
                contentDescription = tr(shape)
                addView(ImageView(context).apply { setImageBitmap(picture) }, LinearLayout.LayoutParams(dp(30), dp(30)))
                addView(label(tr(shape), 10f, MUTED_TEXT).apply { gravity = Gravity.CENTER; maxLines = 1 })
                setOnClickListener {
                    preferences.edit().putString("shape-${kind.id}", shape).apply()
                    applyShape(kind)
                    rerender("brushes", ::brushPanel)
                }
            },
            GridLayout.LayoutParams().apply {
                width = dp(52)
                setMargins(dp(2), dp(2), dp(2), dp(2))
            },
        )
    }
    return grid
}

internal fun MainActivity.toolFor(kind: BrushKind) = tools.getOrPut(kind.id) { ToolSettings(kind.defaultSize) }

internal fun MainActivity.selectTool(kind: BrushKind) {
    val settings = toolFor(kind)
    canvas.brushKind = kind
    canvas.brushDiameter = settings.diameter
    canvas.brushOpacity = settings.opacity
    canvas.stabilizerStrength = settings.stabilizer
    canvas.colorVariety = preferences.getFloat("variety-${kind.id}", 0f)
    canvas.brushTaper = preferences.getFloat("taper-${kind.id}", kind.taper)
    // The pressure curve does what the engine's soft-to-firm setting did, so that stays straight.
    canvas.pressureCurve = curveTable(pressurePoints(kind))
    canvas.pressureGamma = 1f
    if (kind.mode == BrushMode.CLONE) showCloneRing() else hideCloneRing()
    applyShape(kind)
    canvas.speedDynamics = preferences.getFloat("speed-${kind.id}", 0f)
    canvas.tiltAmount = preferences.getFloat("tilt-${kind.id}", 1f)
    if (kind.isEraser) {
        lastEraser = kind
        canvas.eraserKind = kind
    } else if (!kind.isTool) {
        lastBrush = kind
        rememberBrush(kind)
    }
    sizeBar?.progress = sizeProgress()
    opacityBar?.progress = (settings.opacity * 1000f).roundToInt()
    markTools()
}

/**
 * Lights each bar button that's in use: the tool you paint with, the button whose panel is
 * open, More while its bar shows, and Layers in the accent while you paint on a mask.
 */
internal fun MainActivity.markBars() {
    val kind = canvas.brushKind
    val open = PANEL_MARKS[panelKey].takeIf { panel?.isShowing == true }
    barButtons.forEach { (key, button) ->
        val inUse = key == open || when (key) {
            "brushes" -> !kind.isEraser && !kind.isTool
            "eraser" -> kind.isEraser
            "tools" -> hasSelection || kind.isTool
            // More stays lit while a panel from its bar is open, since that button is tucked away.
            "more" -> moreWindow?.isShowing == true || (open != null && open in bars[MORE_BAR])
            else -> false
        }
        button.background = when {
            key == "layers" && editingMask -> rounded(ACCENT, 18)
            inUse -> rounded(SURFACE_RAISED, 18)
            else -> null
        }
    }
}

internal fun MainActivity.markTools() {
    markBars()
    toolsButton?.setImageResource(
        when {
            canvas.selectionTool == SelectionTool.WAND -> R.drawable.ic_wand
            canvas.selectionTool == SelectionTool.LASSO -> R.drawable.ic_select
            canvas.brushKind.mode == BrushMode.SMUDGE -> R.drawable.ic_smudge
            canvas.brushKind === BrushKind.CLONE -> R.drawable.ic_clone
            canvas.brushKind === BrushKind.FILL -> R.drawable.ic_fill
            canvas.brushKind === BrushKind.GRADIENT -> R.drawable.ic_gradient
            canvas.brushKind === BrushKind.LASSO_FILL -> R.drawable.ic_lasso_fill
            else -> R.drawable.ic_select
        },
    )
}

internal fun MainActivity.swatchBackground(color: Int) = rounded(color, 12).apply {
    setStroke(dp(2), TEXT_COLOR)
}

internal fun MainActivity.rememberColor() {
    recentColors.remove(canvas.brushColor)
    recentColors.add(0, canvas.brushColor)
    if (recentColors.size > 8) recentColors.removeAt(recentColors.size - 1)
    // Kept between sessions, so your colors are still there tomorrow.
    preferences.edit().putString("recentColors", recentColors.joinToString(",")).apply()
    showRecentColors()
}

internal fun MainActivity.loadRecentColors() {
    recentColors.clear()
    preferences.getString("recentColors", null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.let(recentColors::addAll)
}

/** The last few brushes you drew with, newest first. */
internal fun MainActivity.recentBrushes(): List<BrushKind> {
    val all = BrushKind.BRUSH_FAMILIES.flatMap { it.second } + customBrushes
    return preferences.getString("recentBrushes", null).orEmpty().split(',')
        .mapNotNull { id -> all.firstOrNull { it.id == id } }
}

internal fun MainActivity.rememberBrush(kind: BrushKind) {
    val ids = (listOf(kind.id) + recentBrushes().map { it.id }.filter { it != kind.id }).take(RECENT_BRUSHES)
    preferences.edit().putString("recentBrushes", ids.joinToString(",")).apply()
}

internal fun MainActivity.showRecentColors() {
    val strip = recentStrip ?: return
    strip.visibility = if (recentColors.isEmpty()) View.INVISIBLE else View.VISIBLE
    for (index in 0 until strip.childCount) {
        val dot = strip.getChildAt(index)
        val color = recentColors.getOrNull(index)
        dot.visibility = if (color == null) View.INVISIBLE else View.VISIBLE
        if (color == null) continue
        dot.background = rounded(color, 11).apply { setStroke(dp(1), TEXT_COLOR) }
        dot.contentDescription = tr("Use this color")
        dot.setOnClickListener { setColor(color) }
    }
}

/** A bar button by key, ready to tap, or to hold and carry to another bar. */
@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.barButton(key: String): View {
    fun group(panel: String, content: () -> View) = {
        hideMoreBar()
        togglePanel(panel, content)
    }
    val (icon, title, action) = when (key) {
        "projects" -> Triple(R.drawable.ic_gallery, "Projects") {
            save()
            startActivity(
                Intent(this@barButton, GalleryActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            finish()
        }
        "more" -> Triple(R.drawable.ic_actions, "More") { toggleMoreBar() }
        "references" -> Triple(R.drawable.ic_references, "References", group("references", ::referencesPanel))
        "view" -> Triple(R.drawable.ic_view, "Art direction", group("view", ::viewPanel))
        "tools" -> Triple(R.drawable.ic_select, "Tools", group("tools", ::toolsPanel))
        "brushes" -> Triple(R.drawable.ic_brush, "Brushes") {
            hideMoreBar()
            if (canvas.brushKind.isEraser || canvas.brushKind.isTool) {
                closePanel()
                selectTool(lastBrush)
            } else {
                togglePanel("brushes", ::brushPanel)
            }
        }
        "eraser" -> Triple(R.drawable.ic_eraser, "Eraser") {
            hideMoreBar()
            if (canvas.brushKind.isEraser) {
                togglePanel("erasers", ::eraserPanel)
            } else {
                closePanel()
                selectTool(lastEraser)
            }
        }
        "layers" -> Triple(R.drawable.ic_layers, "Layers", group("layers", ::layersPanel))
        "create" -> Triple(R.drawable.ic_create, "Create", group("create", ::createPanel))
        "study" -> Triple(R.drawable.ic_figure, "Study", group("study", ::studyPanel))
        "artwork" -> Triple(R.drawable.ic_rename, "Artwork", group("artwork", ::artworkPanel))
        "export" -> Triple(R.drawable.ic_export, "Export", group("export", ::exportPanel))
        "quick" -> Triple(R.drawable.ic_quick, "QuickMenu") {
            hideMoreBar()
            closePanel()
            showQuickMenu(canvas.width / 2f, canvas.height / 2f)
        }
        else -> Triple(R.drawable.ic_settings, "Settings", group("settings", ::settingsPanel))
    }
    val button = iconButton(icon, tr(title)) { action() }
    button.tag = key
    button.setOnTouchListener { view, event -> barTouch(view, key, event) }
    // Holding a bar button lifts it, so its demo waits for the pen to rest on it.
    button.setOnLongClickListener(null)
    button.isLongClickable = false
    button.explained(tr(title), hold = false)
    when (key) {
        "brushes" -> brushButton = button
        "eraser" -> eraserButton = button
        "layers" -> layersButton = button
        "tools" -> toolsButton = button
    }
    return button
}

internal fun MainActivity.toggleMoreBar() = if (moreWindow?.isShowing == true) hideMoreBar() else showMoreBar()

/** The bar under More, opening below whichever bar holds More. */
internal fun MainActivity.showMoreBar() {
    if (moreWindow?.isShowing == true || isDestroyed) return
    closePanel()
    val host = bars.indexOfFirst { "more" in it }
    val bar = pill().apply {
        bars[MORE_BAR].forEach { key ->
            val button = barButtons.getValue(key)
            (button.parent as? ViewGroup)?.removeView(button)
            addView(button)
        }
    }
    val window = PopupWindow(bar, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.TOP or (if (host == 1) Gravity.END else Gravity.START), dp(12), dp(12) + barHeight + dp(8))
    }
    chrome.add(window)
    moreWindow = window
    barViews[MORE_BAR] = bar
    barWindows[MORE_BAR] = window
    if (interfaceHidden) bar.alpha = 0f
    markBars()
}

internal fun MainActivity.hideMoreBar() {
    val window = moreWindow ?: return
    if (liftedKey != null) return
    window.dismiss()
    chrome.remove(window)
    moreWindow = null
    barViews[MORE_BAR] = null
    barWindows[MORE_BAR] = null
    markBars()
}

/** Holding a button lifts it as a drop of ink; it can then be carried to any bar. */
internal fun MainActivity.barTouch(view: View, key: String, event: MotionEvent): Boolean {
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            pressedKey = key
            pressedView = view
            pressSpot = floatArrayOf(event.rawX, event.rawY)
            handler.postDelayed(lift, LIFT_MS)
        }
        MotionEvent.ACTION_MOVE -> {
            if (liftedKey == null) {
                if (hypot(event.rawX - pressSpot[0], event.rawY - pressSpot[1]) > dp(10)) handler.removeCallbacks(lift)
                return false
            }
            carryDrop(event.rawX, event.rawY)
            return true
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            handler.removeCallbacks(lift)
            if (liftedKey != null) {
                landDrop(event.actionMasked == MotionEvent.ACTION_CANCEL)
                return true
            }
        }
    }
    return false
}

internal fun MainActivity.liftBarItem() {
    val key = pressedKey ?: return
    val view = pressedView ?: return
    liftedKey = key
    view.isPressed = false
    view.cancelLongPress()
    view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
    closePanel()
    // The bar under More opens too, so it can take the drop.
    showMoreBar()
    val drop = InkDrop(this, (view as ImageButton).drawable.constantState?.newDrawable()?.mutate())
    dropView = drop
    dropWindow = PopupWindow(drop, dp(DROP_WIDTH), dp(DROP_HEIGHT)).apply {
        isTouchable = false
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
    }
    drop.scaleX = 0.4f
    drop.scaleY = 0.4f
    drop.animate().scaleX(1f).scaleY(1f).setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).setDuration(220).start()
    // The other buttons close the gap it leaves.
    view.visibility = View.GONE
    barViews.indices.forEach(::resizeBar)
    carryDrop(pressSpot[0], pressSpot[1])
}

internal fun MainActivity.resizeBar(index: Int) {
    val bar = barViews[index] ?: return
    val window = barWindows[index] ?: return
    bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    window.update(bar.measuredWidth, bar.measuredHeight)
}

internal fun MainActivity.carryDrop(x: Float, y: Float) {
    val drop = dropView ?: return
    val origin = IntArray(2).also(canvas::getLocationOnScreen)
    // Held above the finger, so the finger doesn't cover it, or below it near the top edge,
    // swaying as it's carried.
    val left = (x - origin[0] - dp(DROP_WIDTH) / 2f).roundToInt()
    val above = (y - origin[1] - dp(DROP_HEIGHT) - dp(12)).roundToInt()
    val top = if (above >= 0) above else (y - origin[1] + dp(20)).roundToInt()
    dropWindow?.update(left, top, -1, -1)
    drop.rotation = ((x - pressSpot[0]) * 0.6f).coerceIn(-14f, 14f)
    pressSpot = floatArrayOf(x, y)
    // Where it would land: the bar under it, and the spot between buttons.
    var target = -1
    var index = -1
    val reach = dp(28)
    for (bar in barViews.indices) {
        val view = barViews[bar] ?: continue
        val at = IntArray(2).also(view::getLocationOnScreen)
        if (x < at[0] - reach || x > at[0] + view.width + reach || y < at[1] - reach || y > at[1] + view.height + reach) continue
        target = bar
        index = (0 until view.childCount).map(view::getChildAt).count { child ->
            child !== slot && child.tag is String && child.visibility == View.VISIBLE &&
                IntArray(2).also(child::getLocationOnScreen)[0] + child.width / 2f < x
        }
        break
    }
    if (target == slotBar && index == slotIndex) return
    (slot?.parent as? ViewGroup)?.removeView(slot)
    val old = slotBar
    slotBar = target
    slotIndex = index
    if (target >= 0) {
        val bar = barViews[target]!!
        val place = View(this).apply { background = rounded(SURFACE_RAISED, 22) }
        slot = place
        // Before the button now at that spot, or after the last one, ahead of the color.
        val buttons = (0 until bar.childCount).map(bar::getChildAt).filter { it.tag is String && it.visibility == View.VISIBLE }
        val at = buttons.getOrNull(index)?.let(bar::indexOfChild)
            ?: buttons.lastOrNull()?.let { bar.indexOfChild(it) + 1 } ?: 0
        bar.addView(place, at, LinearLayout.LayoutParams(dp(44), dp(44)))
        resizeBar(target)
    }
    if (old >= 0 && old != target) resizeBar(old)
}

internal fun MainActivity.landDrop(cancelled: Boolean) {
    val key = liftedKey ?: return
    liftedKey = null
    dropWindow?.dismiss()
    dropWindow = null
    dropView = null
    (slot?.parent as? ViewGroup)?.removeView(slot)
    slot = null
    val target = slotBar
    val index = slotIndex
    slotBar = -1
    slotIndex = -1
    if (!cancelled && target >= 0) {
        val moved = moveBarItem(bars, key, target, index)
        if (moved == null) {
            say(tr("Each bar keeps at least one tool."))
        } else {
            preferences.edit().putString(BARS_KEY, writeBars(moved)).apply()
        }
    }
    rebuildChrome()
    if (target == MORE_BAR) showMoreBar()
}

internal fun MainActivity.showChrome() {
    if (isDestroyed) return
    hideMotion?.removeAllListeners()
    hideMotion?.cancel()
    bars = readBars(preferences.getString(BARS_KEY, null)).map { it.toMutableList() }.toMutableList()
    barButtons.clear()
    BAR_KEYS.forEach { key -> barButtons[key] = barButton(key) }
    moreWindow = null
    barViews.fill(null)
    barWindows.fill(null)
    val left = pill().apply { bars[0].forEach { addView(barButtons.getValue(it)) } }
    left.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    barHeight = left.measuredHeight
    showPeek(
        dp(12) + left.measuredWidth - dp(PEEK_OVERLAP),
        dp(12) + left.measuredHeight / 2 - dp(PEEK_SIZE) / 2,
    )
    place(left, Gravity.TOP or Gravity.START, dp(12), dp(12))
    barViews[0] = left
    barWindows[0] = chrome.last()
    showPeekHands(dp(12) + left.measuredWidth - dp(HANDS_OVERLAP), dp(12) - dp(HANDS_OVERHANG), left.measuredHeight + dp(HANDS_OVERHANG) * 2)

    val colorButton = View(this).apply {
        background = swatchBackground(canvas.brushColor)
        contentDescription = tr("Color")
        layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            setMargins(dp(10), dp(10), dp(10), dp(10))
        }
        setOnClickListener {
            colorBeforePanel = canvas.brushColor
            togglePanel("color", ::colorPanel)
        }
    }
    swatch = colorButton
    dropColorFrom(colorButton) { canvas.brushColor }
    val right = pill().apply {
        bars[1].forEach { addView(barButtons.getValue(it)) }
        addView(colorButton)
    }
    place(right, Gravity.TOP or Gravity.END, dp(12), dp(12))
    barViews[1] = right
    barWindows[1] = chrome.last()

    val sliders = pill(vertical = true).apply {
        addView(verticalSlider(tr("Brush size"), sizeProgress(), { sizeBar = it }) {
            val share = it / 1000f
            canvas.brushDiameter = MIN_BRUSH + (MAX_BRUSH - MIN_BRUSH) * share * share
            toolFor(canvas.brushKind).diameter = canvas.brushDiameter
            showSizeRing()
        })
        addView(verticalSlider(tr("Brush opacity"), (canvas.brushOpacity * 1000f).roundToInt(), { opacityBar = it }) {
            canvas.brushOpacity = max(it, 10) / 1000f
            toolFor(canvas.brushKind).opacity = canvas.brushOpacity
        })
    }
    place(sliders, Gravity.START or Gravity.CENTER_VERTICAL, dp(6), 0)
    sliders.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    val strip = pill(vertical = true).apply {
        setPadding(dp(5), dp(5), dp(5), dp(5))
        repeat(QUICK_COLORS) { index ->
            val dot = View(context)
            dropColorFrom(dot) { recentColors.getOrNull(index) }
            addView(dot, LinearLayout.LayoutParams(dp(22), dp(22)).apply { setMargins(0, dp(2), 0, dp(2)) })
        }
    }
    recentStrip = strip
    strip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    place(strip, Gravity.START or Gravity.CENTER_VERTICAL, dp(9), (sliders.measuredHeight + strip.measuredHeight) / 2 + dp(8))
    showRecentColors()
    selectTool(canvas.brushKind)
    markMaskEditing()
    if (preferences.getBoolean("companion", true)) showCompanion()
}

internal fun MainActivity.resizeBrush(factor: Float) {
    canvas.brushDiameter = (canvas.brushDiameter * factor).coerceIn(MIN_BRUSH.toFloat(), MAX_BRUSH.toFloat())
    toolFor(canvas.brushKind).diameter = canvas.brushDiameter
    sizeBar?.progress = sizeProgress()
    showSizeRing()
}

internal fun MainActivity.sizeProgress(): Int {
    val share = (canvas.brushDiameter - MIN_BRUSH) / (MAX_BRUSH - MIN_BRUSH)
    return (kotlin.math.sqrt(share) * 1000f).roundToInt()
}

internal fun MainActivity.verticalSlider(
    name: String,
    value: Int,
    created: (SeekBar) -> Unit,
    change: (Int) -> Unit,
): View {
    val length = dp(150)
    val bar = SeekBar(this).apply {
        max = 1000
        progress = value
        rotation = -90f
        contentDescription = name
        progressTintList = ColorStateList.valueOf(ACCENT)
        thumbTintList = ColorStateList.valueOf(ACCENT)
        progressBackgroundTintList = ColorStateList.valueOf(Color.GRAY)
        onChange(change)
    }
    created(bar)
    return FrameLayout(this).apply {
        clipChildren = false
        layoutParams = LinearLayout.LayoutParams(dp(36), length + dp(8))
        addView(bar, FrameLayout.LayoutParams(length, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }
}

/** While the size slider moves, a ring in the middle of the screen shows the brush's real size. */
internal fun MainActivity.showSizeRing() {
    val ring = sizeRing ?: BrushRing(this).also { view ->
        sizeRing = view
        sizeRingWindow = PopupWindow(view, canvas.width, canvas.height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
    }
    ring.move(canvas.width / 2f, canvas.height / 2f, canvas.brushDiameter / 2f * canvas.viewZoom)
    handler.removeCallbacks(hideSizeRing)
    handler.postDelayed(hideSizeRing, SIZE_RING_MS)
}
