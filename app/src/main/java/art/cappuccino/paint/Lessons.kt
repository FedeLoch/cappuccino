package art.cappuccino.paint

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.SweepGradient
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val LEVEL_NAMES = listOf("Easy", "Medium", "Hard")

/** Your best score at each level of each exercise, kept on the device. */
class Practice(private val preferences: SharedPreferences) {
    private fun key(kind: WarmupKind, level: Int) = "practice.${kind.name}.$level"

    fun best(kind: WarmupKind, level: Int) = preferences.getInt(key(kind, level), 0)

    fun passed(kind: WarmupKind, level: Int) = best(kind, level) >= PASSING_SCORE

    /** Whether every level is passed. */
    fun mastered(kind: WarmupKind) = levels(kind).all { passed(kind, it) }

    fun levels(kind: WarmupKind) = if (kind.hasLevels) 1..3 else 1..1

    /** The level to practice next: the first one you haven't passed, or the hardest. */
    fun next(kind: WarmupKind) = levels(kind).firstOrNull { !passed(kind, it) } ?: levels(kind).last

    /** Keeps [score] when it beats the best so far, and says what the best was before. */
    fun record(kind: WarmupKind, level: Int, score: Int): Int {
        val before = best(kind, level)
        if (score > before) preferences.edit().putInt(key(kind, level), score).apply()
        return before
    }
}

private const val CARD_DP = 124
private const val PREVIEW_PIXELS = 256
private const val DEMO_DP = 264
private const val WIDE_LESSON_DP = 560
private const val MUTED_COCOA = 0xFF9A7B66.toInt()
private const val EMPTY_DOT = 0xFFD8C6B2.toInt()

/** A small picture of the exercise solved, on white paper like the canvas. */
private fun Context.warmupPreview(warmup: Warmup, size: Int) = ImageView(this).apply {
    val layout = demoLayout(1)
    setImageBitmap(drawWarmupGuide(warmup.kind, PREVIEW_PIXELS, PREVIEW_PIXELS, layout).also { drawDemo(Canvas(it), warmupDemo(warmup.kind, layout), 1f, PREVIEW_PIXELS.toFloat()) })
    background = rounded(Color.WHITE, 10)
    clipToOutline = true
    scaleType = ImageView.ScaleType.FIT_CENTER
    layoutParams = LinearLayout.LayoutParams(size, size)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** One dot for each level, filled once you pass it. */
private fun Context.levelDots(practice: Practice, kind: WarmupKind): TextView {
    val levels = practice.levels(kind)
    val text = SpannableString(levels.joinToString(" ") { "●" })
    levels.forEachIndexed { index, level ->
        text.setSpan(ForegroundColorSpan(if (practice.passed(kind, level)) ACCENT else EMPTY_DOT), index * 2, index * 2 + 1, 0)
    }
    return label("", 9f).apply {
        this.text = text
        contentDescription = tr("%1 of %2 levels passed", levels.count { practice.passed(kind, it) }, levels.count())
    }
}

/**
 * Lets you pick an exercise, one group at a time so it all fits, with the one your notes point to
 * suggested first. Each opens its lesson before it starts.
 */
fun Activity.warmupPicker(look: CompanionLook, practice: Practice, suggested: Warmup, current: Warmup?, pick: (Warmup, Int) -> Unit) {
    lateinit var dialog: Dialog
    fun open(warmup: Warmup) {
        dialog.dismiss()
        lessonSheet(warmup, practice, back = { warmupPicker(look, practice, suggested, current, pick) }) { pick(warmup, it) }
    }
    val tabs = FlowRow(this, dp(8))
    val cards = FlowRow(this, dp(10)).apply { minimumHeight = dp(CARD_DP * 2) }
    fun show(group: String) {
        tabs.removeAllViews()
        WARMUP_GROUPS.forEach { name -> tabs.addView(creamChip(tr(name), name == group) { show(name) }) }
        cards.removeAllViews()
        WARMUPS.filter { it.group == group }.forEach { warmup ->
            cards.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = rounded(OAT, 16)
                    setPadding(dp(8), dp(8), dp(8), dp(9))
                    contentDescription = tr(warmup.title)
                    pressable()
                    setOnClickListener { open(warmup) }
                    addView(warmupPreview(warmup, dp(CARD_DP - 16)))
                    addView(
                        label(tr(warmup.title), 13f, ESPRESSO).apply {
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                        LinearLayout.LayoutParams(dp(CARD_DP - 16), -2).apply { topMargin = dp(7) },
                    )
                    addView(levelDots(practice, warmup.kind), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) })
                },
            )
        }
    }
    show(suggested.group)
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(26), dp(20), dp(26), dp(22))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    CompanionView(context).apply {
                        this.look = look
                        outline = COCOA
                        contentDescription = tr("Your companion")
                    },
                    LinearLayout.LayoutParams(dp(44), dp(44)),
                )
                addView(serif(tr("Warm up"), 24f), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
                addView(creamChip(tr("Not now")) { dialog.dismiss() })
            },
        )
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(OAT, 18)
                setPadding(dp(10), dp(10), dp(16), dp(10))
                pressable()
                setOnClickListener { open(suggested) }
                addView(warmupPreview(suggested, dp(84)))
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(label(tr("Suggested for you"), 12f, ACCENT))
                        addView(serif(tr(suggested.title), 20f))
                        addView(label(tr(suggested.steps), 13f, COCOA).apply { maxLines = 3 }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                    },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) },
                )
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) },
        )
        addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        addView(cards, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }
    dialog = sheet(content)
    dialog.show()
}

/**
 * A short lesson: the exercise being solved, how to do it, and the mistake to watch for. Without
 * [start] it's only a reminder while you practice.
 */
fun Activity.lessonSheet(warmup: Warmup, practice: Practice, level: Int = practice.next(warmup.kind), back: (() -> Unit)? = null, start: ((Int) -> Unit)? = null) {
    lateinit var dialog: Dialog
    var chosen = level
    val wide = resources.displayMetrics.widthPixels / resources.displayMetrics.density >= WIDE_LESSON_DP
    val demo = WarmupDemoView(this).apply {
        background = rounded(Color.WHITE, 16)
        clipToOutline = true
        contentDescription = tr("How it's done. Tap to play it again.")
        setOnClickListener { replay() }
    }
    val levels = FlowRow(this, dp(8))
    val best = label("", 13f, MUTED_COCOA)
    fun render() {
        demo.show(warmup.kind, demoLayout(chosen))
        levels.removeAllViews()
        if (warmup.kind.hasLevels && start != null) {
            practice.levels(warmup.kind).forEach { option ->
                val name = tr(LEVEL_NAMES[option - 1])
                levels.addView(
                    creamChip(if (practice.passed(warmup.kind, option)) "$name ✓" else name, option == chosen) {
                        chosen = option
                        render()
                    },
                )
            }
        }
        val score = practice.best(warmup.kind, chosen)
        best.text = if (score > 0) tr("Your best: %1", score) else tr("%1 or more passes it.", PASSING_SCORE)
    }
    render()
    val words = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(serif(tr(warmup.title), 26f))
        addView(label(tr(warmup.steps), 15f, ESPRESSO), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        fun part(title: String, text: String) {
            addView(label(title, 12f, ACCENT), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
            addView(label(text, 14f, COCOA), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(1) })
        }
        part(tr("Watch out for"), tr(warmup.watch))
        part(tr("Why it helps"), tr(warmup.purpose))
    }
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(24), dp(24), dp(20))
        addView(
            LinearLayout(context).apply {
                orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = if (wide) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
                addView(demo, LinearLayout.LayoutParams(dp(DEMO_DP), dp(DEMO_DP)))
                addView(
                    words,
                    if (wide) LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(24) } else LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) },
                )
            },
        )
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(if (start == null) View(context) else levels, LinearLayout.LayoutParams(0, -2, 1f))
                if (back != null) addView(creamChip(tr("Back")) { dialog.dismiss(); back() })
                addView(
                    sheetButton(if (start == null) tr("Got it") else tr("Start"), ACCENT) {
                        dialog.dismiss()
                        start?.invoke(chosen)
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) },
                )
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) },
        )
        if (start != null) addView(best, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
    }
    dialog = sheet(content)
    dialog.show()
}

/** Small moving pictures for the tour: a pen drawing while two fingers pan, and the color wheel. */
private class TourScene(context: Context, private val wheel: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val whole = Path()
    private val part = Path()
    private val startedAt = android.os.SystemClock.uptimeMillis()
    private val moves = android.animation.ValueAnimator.areAnimatorsEnabled()

    private fun ease(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    override fun onDraw(canvas: Canvas) {
        val time = if (moves) (android.os.SystemClock.uptimeMillis() - startedAt) / 1000f else 1.6f
        if (wheel) drawWheel(canvas, time) else drawPen(canvas, time % 4.4f)
        if (moves) postInvalidateOnAnimation()
    }

    /** The pen draws a wave, then two fingers slide the drawing aside and back. */
    private fun drawPen(canvas: Canvas, time: Float) {
        val unit = height / 100f
        val slide = (ease((time - 2f) / 0.8f) - ease((time - 3.2f) / 0.8f)) * 22f * unit
        val middle = width / 2f
        whole.rewind()
        whole.moveTo(middle - 78 * unit + slide, 62 * unit)
        whole.cubicTo(middle - 40 * unit + slide, 0f, middle - 24 * unit + slide, 108 * unit, middle + 14 * unit + slide, 50 * unit)
        whole.cubicTo(middle + 34 * unit + slide, 20 * unit, middle + 56 * unit + slide, 34 * unit, middle + 74 * unit + slide, 52 * unit)
        val measure = PathMeasure(whole, false)
        val drawn = measure.length * ease(time / 1.7f)
        part.rewind()
        measure.getSegment(0f, drawn, part, true)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7 * unit
        paint.color = ACCENT
        canvas.drawPath(part, paint)
        paint.style = Paint.Style.FILL
        if (time < 1.9f) {
            val tip = FloatArray(2)
            measure.getPosTan(drawn, tip, null)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 8 * unit
            paint.color = ESPRESSO
            canvas.drawLine(tip[0] + 6 * unit, tip[1] - 9 * unit, tip[0] + 26 * unit, tip[1] - 40 * unit, paint)
            paint.strokeWidth = 3 * unit
            canvas.drawLine(tip[0], tip[1], tip[0] + 6 * unit, tip[1] - 9 * unit, paint)
        } else if (time < 4.1f) {
            paint.color = COCOA
            paint.alpha = (130 * ease((time - 1.9f) / 0.2f) * (1f - ease((time - 3.9f) / 0.2f))).toInt()
            canvas.drawCircle(middle - 14 * unit + slide, 82 * unit, 9 * unit, paint)
            canvas.drawCircle(middle + 12 * unit + slide, 76 * unit, 9 * unit, paint)
        }
    }

    /** A dot travels around the wheel, and the middle takes its color. */
    private fun drawWheel(canvas: Canvas, time: Float) {
        val middle = width / 2f
        val center = height / 2f
        val radius = height * 0.38f
        val hues = IntArray(13) { Color.HSVToColor(floatArrayOf(it * 30f % 360f, 0.62f, 0.95f)) }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = height * 0.13f
        paint.color = Color.WHITE
        paint.shader = SweepGradient(middle, center, hues, null)
        canvas.drawCircle(middle, center, radius, paint)
        paint.shader = null
        val hue = (time * 52f) % 360f
        paint.style = Paint.Style.FILL
        paint.color = Color.HSVToColor(floatArrayOf(hue, 0.62f, 0.95f))
        canvas.drawCircle(middle, center, height * 0.2f, paint)
        val angle = hue * PI.toFloat() / 180f
        val x = middle + radius * cos(angle)
        val y = center + radius * sin(angle)
        canvas.drawCircle(x, y, height * 0.075f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = height * 0.025f
        paint.color = Color.WHITE
        canvas.drawCircle(x, y, height * 0.075f, paint)
    }
}

private const val TOUR_SCENE_DP = 132

/** Five small pages the first time the app opens, each with a moving picture of what it says. */
fun Activity.tourSheet(look: CompanionLook, finished: () -> Unit) {
    val pages = listOf(
        tr("Hi, I'm your companion.") to tr("I look at your art while you draw and leave small notes. Tap me to read them, or drag me out of the way."),
        tr("Draw with your pen") to tr("Your fingers move the canvas. Two fingers tap to undo, three to redo, four to hide everything."),
        tr("Pick any color") to tr("Hold the pen still, or hold a finger on the canvas, and the color wheel appears. It works on references too."),
        tr("Practice a little") to tr("Warm up has 24 short lessons. Each one shows you how, watches you try, and tells you how it went."),
        tr("Need some quiet?") to tr("Ask me to hide and I'll peek from the toolbar's corner. Tap me when you want me back."),
    )
    var page = 0
    lateinit var dialog: Dialog
    val scene = FrameLayout(this)
    val heading = serif("", 24f)
    val text = label("", 15f, COCOA).apply { minLines = 3 }
    val dots = label("", 10f)
    val next = sheetButton("", ACCENT) {}
    fun companion() = CompanionView(this).apply {
        this.look = look
        outline = COCOA
        contentDescription = tr("Your companion")
    }
    fun show() {
        heading.text = pages[page].first
        text.text = pages[page].second
        next.text = if (page == pages.lastIndex) tr("Start drawing") else tr("Next")
        dots.text = SpannableString(pages.joinToString(" ") { "●" }).apply {
            pages.indices.forEach { setSpan(ForegroundColorSpan(if (it == page) ACCENT else EMPTY_DOT), it * 2, it * 2 + 1, 0) }
        }
        dots.contentDescription = tr("Page %1 of %2", page + 1, pages.size)
        scene.removeAllViews()
        when (page) {
            0 -> scene.addView(companion(), FrameLayout.LayoutParams(dp(104), dp(104), Gravity.CENTER))
            1, 2 -> scene.addView(TourScene(this, wheel = page == 2), FrameLayout.LayoutParams(-1, -1))
            3 -> scene.addView(
                WarmupDemoView(this).apply {
                    background = rounded(Color.WHITE, 12)
                    clipToOutline = true
                    show(WarmupKind.SPHERE_LIGHT, demoLayout(1))
                },
                FrameLayout.LayoutParams(dp(TOUR_SCENE_DP), dp(TOUR_SCENE_DP), Gravity.CENTER),
            )
            else -> {
                // The companion slips behind the edge of a toolbar and peeks out.
                val face = companion()
                scene.addView(face, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER))
                scene.addView(View(this).apply { background = rounded(OAT, 14) }, FrameLayout.LayoutParams(dp(220), dp(46), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
                face.translationY = -dp(16).toFloat()
                face.animate().translationY(dp(4).toFloat()).setStartDelay(500).setDuration(600)
            }
        }
        scene.alpha = 0f
        scene.animate().alpha(1f).duration = 180
    }
    next.setOnClickListener {
        if (page == pages.lastIndex) {
            dialog.dismiss()
        } else {
            page++
            show()
        }
    }
    show()
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(28), dp(24), dp(28), dp(22))
        addView(scene, LinearLayout.LayoutParams(-1, dp(TOUR_SCENE_DP)))
        addView(heading, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
        addView(text.apply { gravity = Gravity.CENTER_HORIZONTAL }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        addView(dots, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
        addView(next, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
    }
    dialog = smallSheet(content)
    dialog.setOnDismissListener { finished() }
    dialog.show()
}
