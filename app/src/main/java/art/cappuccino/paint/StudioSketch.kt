package art.cappuccino.paint

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import kotlin.math.PI
import kotlin.math.roundToInt

// 3D layers: their pencils, the surface they land on, and turning them. web/studio/sketch.js is the
// same on the web. Part of MainActivity, which holds the state.

private const val SKETCH_DREW = 1
private const val SKETCH_TURNED = 2
private const val SKETCH_MADE_SURFACE = 4
private const val CURVED_SHEET = 5
private const val SKETCH_HANDLE_DP = 13
private const val GLIDE_MS = 260L

private class SketchSurfaceChoice(val shape: Int, val icon: Int, val title: String)

/** The surfaces to draw on, by the engine's number. */
private val SKETCH_SURFACES = listOf(
    SketchSurfaceChoice(1, R.drawable.ic_sheet, "Sheet"),
    SketchSurfaceChoice(CURVED_SHEET, R.drawable.ic_sheet_curved, "Curved sheet"),
    SketchSurfaceChoice(2, R.drawable.ic_sphere, "Ball"),
    SketchSurfaceChoice(3, R.drawable.ic_cylinder, "Cylinder"),
    SketchSurfaceChoice(4, R.drawable.ic_cube, "Box"),
    SketchSurfaceChoice(6, R.drawable.ic_figure, "Figure"),
    SketchSurfaceChoice(7, R.drawable.ic_head, "Head"),
    SketchSurfaceChoice(SCENE_SHAPE, R.drawable.ic_dice, "Your reference"),
)

internal val MainActivity.onSketch get() = activeLayer()?.sketch == true && !editingMask

internal fun MainActivity.lastPencil(): BrushKind {
    val id = preferences.getString("sketchPencil", null)
    return BrushKind.SKETCH_PENCILS.firstOrNull { it.id == id } ?: BrushKind.SKETCH_PENCILS.first()
}

internal fun MainActivity.rememberPencil(kind: BrushKind) {
    preferences.edit().putString("sketchPencil", kind.id).apply()
}

/** The pencils go with the layer: a 3D one takes 3D pencils, and paint gets its last brush back. */
internal fun MainActivity.followLayer() {
    val on = onSketch
    canvas.sketching = on
    val handle = if (on) dp(SKETCH_HANDLE_DP).toFloat() else 0f
    canvas.act { NativeEngine.setSketchGuide(it, handle) }
    val kind = canvas.brushKind
    when {
        on && kind.sketch < 0 && !kind.isEraser -> selectTool(lastPencil())
        !on && kind.sketch >= 0 -> selectTool(lastBrush)
        else -> syncBrushSliders()
    }
    showSketchBar()
}

/** The surfaces, at the bottom while you're on a 3D layer. A selection's bar takes its place. */
internal fun MainActivity.showSketchBar() {
    if (!onSketch || hasSelection || isDestroyed) {
        sketchBar?.dismiss()
        sketchBar = null
        return
    }
    val bar = pill().apply {
        setPadding(dp(8), dp(2), dp(8), dp(2))
        fun button(icon: Int, name: String, on: Boolean, action: () -> Unit) = addView(
            iconButton(icon, name) { action() }.apply {
                tooltipText = name
                if (on) darkened().background = rounded(SELECTED, 18)
            },
        )
        SKETCH_SURFACES.forEach { choice ->
            button(choice.icon, tr(choice.title), choice.shape == sketchShape) {
                pickSurface(choice.shape)
                if (choice.shape == CURVED_SHEET) say(tr("Draw a line. It becomes a sheet with that curve."), long = true)
            }
        }
        addView(
            View(context).apply { setBackgroundColor(SURFACE_RAISED) },
            LinearLayout.LayoutParams(dp(1), dp(20)).apply { setMargins(dp(6), 0, dp(6), 0) },
        )
        button(R.drawable.ic_front, tr("Look from the front"), false) {
            canvas.act { engine ->
                val (yaw, pitch) = NativeEngine.sketchView(engine)
                val round = (2 * PI).toFloat()
                canvas.post { glide((yaw / round).roundToInt() * round - yaw, -pitch) }
            }
        }
    }
    // A popup keeps its first content while it's up, so the bar changes inside a frame.
    (sketchBar?.contentView as? FrameLayout)?.let {
        it.removeAllViews()
        it.addView(bar)
        return
    }
    if (!canvas.isAttachedToWindow) {
        canvas.post { if (!isDestroyed && sketchBar == null) showSketchBar() }
        return
    }
    sketchBar = PopupWindow(FrameLayout(this).apply { addView(bar) }, -2, -2).apply {
        showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(if (document.animation) 84 else 24))
        if (interfaceHidden) contentView.alpha = 0f
    }
}

internal fun MainActivity.pickSurface(shape: Int) {
    sketchShape = shape
    if (shape == SCENE_SHAPE) {
        // Made on the 3D model's thread, so it waits for the plan it was just given.
        applyScene()
        modelRenderer.execute { canvas.act { NativeEngine.setSketchSurface(it, shape) } }
    } else {
        canvas.act { NativeEngine.setSketchSurface(it, shape) }
    }
    showSketchBar()
}

internal fun MainActivity.turnSketchTo(yaw: Float, pitch: Float) {
    canvas.act { NativeEngine.setSketchView(it, yaw, pitch) }
    keepSketchView(floatArrayOf(yaw, pitch))
}

/** Turns every 3D layer smoothly, then draws them sharp. */
private fun MainActivity.glide(yaw: Float, pitch: Float) {
    sketchTurn?.end()
    var done = 0f
    sketchTurn = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = GLIDE_MS
        interpolator = DecelerateInterpolator(1.6f)
        addUpdateListener {
            val share = it.animatedValue as Float
            val step = share - done
            done = share
            canvas.act { engine -> NativeEngine.turnSketch(engine, yaw * step, pitch * step) }
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                sketchTurn = null
                if (isDestroyed) return
                canvas.act { engine ->
                    NativeEngine.settleSketches(engine)
                    val view = NativeEngine.sketchView(engine)
                    canvas.post { keepSketchView(view) }
                }
            }
        })
        start()
    }
}

private fun MainActivity.keepSketchView(view: FloatArray) {
    document.sketchView = view.toList()
    markUnsaved()
}

/** A pen or finger lifted from a 3D layer: [did] is what the engine made of it. */
internal fun MainActivity.sketchDone(did: Int, view: FloatArray) {
    when (did) {
        SKETCH_DREW -> {
            history.record(Edit.Sketch)
            poseSession?.mark()
            markUnsaved()
        }
        SKETCH_TURNED -> keepSketchView(view)
        SKETCH_MADE_SURFACE -> glide(0.75f, 0.22f)
    }
}

internal fun MainActivity.addSketchLayer() {
    val count = document.layers.size
    addLayer(sketch = true)
    if (document.layers.size == count || preferences.getBoolean("sketchSeen", false)) return
    preferences.edit().putBoolean("sketchSeen", true).apply()
    say(tr("Draw on the sheet. Drag outside it to turn everything."), long = true)
}

/** Leaves the 3D layer hidden and works on a painted copy of it, so nothing is lost. */
internal fun MainActivity.convertToPaint(layer: LayerInfo) {
    val count = document.layers.size
    duplicateLayer(layer) { copy ->
        canvas.act { NativeEngine.flattenSketch(it, copy.id) }
        copy.sketch = false
        copy.name = layer.name
        layer.visible = false
    }
    if (document.layers.size > count) say(tr("Now it's paint. The 3D layer waits under it, hidden."), long = true)
}

/** Brings a saved 3D layer back, on the GL thread. */
internal fun loadSketch(engine: Long, document: ArtworkDocument, id: Int) {
    val view = document.sketchView
    if (view.size == 2) NativeEngine.setSketchView(engine, view[0], view[1])
    NativeEngine.makeSketch(engine, id)
    val saved = document.sketches[id] ?: return
    NativeEngine.writeSketch(engine, id, android.util.Base64.decode(saved, android.util.Base64.DEFAULT))
}
