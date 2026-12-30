package art.cappuccino.paint

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// The companion: its peek, notes, and what it notices. Part of MainActivity, which holds the state.

private const val LOCKED_ALPHA = 0.45f
private const val NEW_SITTING_MS = 6L * 60 * 60 * 1000
private const val PEEK_TILT = 10f
private const val HANDS_WIDTH = 24
private const val HIDE_MS = 480L
private const val HIDE_HOP_DP = 26
private const val REFERENCE_PROFILE_SIZE = 240

internal fun MainActivity.referenceProfiles(files: List<File>): List<VisualProfile> = files.mapNotNull { file ->
    referenceCache.getOrPut(file.name) {
        val bitmap = decodeReference(file, REFERENCE_PROFILE_SIZE) ?: return@mapNotNull null
        val small = Bitmap.createScaledBitmap(
            bitmap, REFERENCE_PROFILE_SIZE, max(1, REFERENCE_PROFILE_SIZE * bitmap.height / bitmap.width), true,
        )
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        profileImage(pixels, small.width, small.height)
    }
}

internal fun MainActivity.analyze(thumbnail: java.nio.ByteBuffer, referenceSet: Pair<List<File>, AspectChoice>) {
    val (files, choice) = referenceSet
    thumbnail.rewind()
    val raw = thumbnail.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
    val pixels = IntArray(raw.remaining())
    raw.get(pixels)
    for (index in pixels.indices) {
        val value = pixels[index]
        pixels[index] = (0xFF shl 24) or
            ((value and 0xFF) shl 16) or (value and 0xFF00) or ((value shr 16) and 0xFF)
    }
    val result = analyzeArtwork(
        pixels, ArtworkStore.THUMBNAIL_WIDTH, document.thumbnailHeight, document.light.takeIf { it != Light.OFF }?.degrees,
    )
    val now = ArtSnapshot(System.currentTimeMillis(), result.contrast, result.coverage, result.colored)
    latestSnapshot = now
    if (!earlierLoaded && warmup == null) {
        earlierLoaded = true
        store.saveFirstSnapshot(document.id, now)
        val saved = store.snapshot(document.id)
        if (saved == null || now.time - saved.time >= NEW_SITTING_MS) {
            store.saveSnapshot(document.id, now)
            earlier = saved
        }
    }
    val note = earlier?.let { progressNote(it, now) }
    val cover = document.print?.let { coverRead(it, pixels, ArtworkStore.THUMBNAIL_WIDTH, document.thumbnailHeight) }
    val artProfile = profileImage(pixels, ArtworkStore.THUMBNAIL_WIDTH, document.thumbnailHeight)
    val profiles = referenceProfiles(files)
    val matched = if (profiles.size == files.size) compareWithReferences(artProfile, profiles, choice.aspects) else compareWithReferences(artProfile, profiles)
    runOnUiThread {
        if (isDestroyed) return@runOnUiThread
        val changed = result.tips.map { it.text } != report?.tips?.map { it.text } || cover?.text != coverNote?.text ||
            matched?.summary != referenceMatch?.summary
        report = result
        coverNote = cover
        progress = note
        referenceMatch = matched
        matchedFiles = files
        matchedScope = choice.scope
        matchedBoards = choice.boards
        if (changed && result.tips.isNotEmpty()) unreadTips = true
        result.tips.firstOrNull { it.topic in WARMUP_TOPICS }?.takeIf { warmup == null }?.let {
            preferences.edit().putString("warmupTopic", it.topic).apply()
        }
        if (unreadTips) peek?.mood = Mood.TIP
        companion.mood = if (unreadTips) Mood.TIP else Mood.IDLE
    }
}

@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.showCompanion() {
    val size = dp(56)
    val window = PopupWindow(companion, size, size).apply { isClippingEnabled = false }
    var x = preferences.getInt("companionX", dp(12)).coerceIn(0, max(0, canvas.width - size))
    var y = preferences.getInt("companionY", canvas.height - size - dp(12))
        .coerceIn(0, max(0, canvas.height - size))
    companionX = x
    companionY = y
    var startX = 0f
    var startY = 0f
    var originX = x
    var originY = y
    var dragged = false
    companion.setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                originX = x
                originY = y
                dragged = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - startX
                val dy = event.rawY - startY
                if (abs(dx) + abs(dy) > dp(8)) dragged = true
                if (dragged) {
                    x = (originX + dx).toInt().coerceIn(0, canvas.width - size)
                    y = (originY + dy).toInt().coerceIn(0, canvas.height - size)
                    companionX = x
                    companionY = y
                    window.update(x, y, -1, -1)
                    if (panelKey == "companion") closePanel()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragged) {
                    preferences.edit().putInt("companionX", x).putInt("companionY", y).apply()
                } else {
                    unreadTips = false
                    companion.mood = Mood.IDLE
                    togglePanel("companion", ::companionPanel)
                }
            }
        }
        true
    }
    window.showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
    companionWindow = window
    handler.postDelayed(nap, NAP_DELAY_MS)
}

/**
 * A resting companion peeking from behind the toolbar's top right corner. Its window opens
 * first, so the toolbar stays in front of it. Tap it to wake the companion.
 */
internal fun MainActivity.showPeek(x: Int, y: Int) {
    val resting = CompanionView(this).apply {
        look = companion.look
        bodyColor = canvas.brushColor
        mood = if (unreadTips) Mood.TIP else Mood.IDLE
        peekShare = 1f
        rotation = PEEK_TILT
    }
    peek = resting
    val hidden = !preferences.getBoolean("companion", true)
    val frame = FrameLayout(this).apply {
        contentDescription = tr("Wake your companion")
        visibility = if (hidden) View.VISIBLE else View.INVISIBLE
        addView(resting, FrameLayout.LayoutParams(dp(PEEK_SIZE), dp(PEEK_SIZE), Gravity.CENTER))
        setOnClickListener { setCompanionVisible(true) }
    }
    peekFrame = frame
    peekX = x
    peekY = y
    peekWindow = PopupWindow(frame, dp(PEEK_SIZE), dp(PEEK_SIZE)).apply {
        isClippingEnabled = false
        isTouchable = hidden
        showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
    }
    peekWindow?.let(chrome::add)
}

/** Holds the toolbar from above it, so this window opens after the toolbar's. */
internal fun MainActivity.showPeekHands(x: Int, y: Int, height: Int) {
    val hands = CompanionHands(this).apply {
        look = companion.look
        bodyColor = canvas.brushColor
        visibility = if (preferences.getBoolean("companion", true)) View.INVISIBLE else View.VISIBLE
    }
    peekHands = hands
    PopupWindow(hands, dp(HANDS_WIDTH), height).apply {
        isTouchable = false
        isClippingEnabled = false
        showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
        chrome.add(this)
    }
}

internal fun MainActivity.setCompanionVisible(visible: Boolean) {
    preferences.edit().putBoolean("companion", visible).apply()
    peek?.look = companion.look
    peek?.bodyColor = canvas.brushColor
    peek?.mood = if (unreadTips) Mood.TIP else Mood.IDLE
    peekHands?.look = companion.look
    peekHands?.bodyColor = canvas.brushColor
    peekHands?.visibility = View.INVISIBLE
    peekFrame?.visibility = View.VISIBLE
    peekWindow?.let {
        it.isTouchable = false
        it.update()
    }
    companionWindow?.dismiss()
    companionWindow = null
    closePanel()
    moveCompanion(hiding = !visible) {
        if (visible) {
            peekFrame?.visibility = View.INVISIBLE
            peekWindow?.update(peekX, peekY, -1, -1)
            showCompanion()
        } else {
            peekHands?.visibility = View.VISIBLE
            peekWindow?.let {
                it.isTouchable = true
                it.update()
            }
        }
    }
}

/**
 * Hops between the companion's spot and the toolbar in the window below the toolbar, so it
 * really goes behind it. Its hands appear only once it has arrived.
 */
internal fun MainActivity.moveCompanion(hiding: Boolean, arrived: () -> Unit) {
    val size = dp(56)
    val restX = preferences.getInt("companionX", dp(12)).coerceIn(0, max(0, canvas.width - size)) - (dp(PEEK_SIZE) - size) / 2
    val restY = preferences.getInt("companionY", canvas.height - size - dp(12))
        .coerceIn(0, max(0, canvas.height - size)) - (dp(PEEK_SIZE) - size) / 2
    hideMotion?.removeAllListeners()
    hideMotion?.cancel()
    hideMotion = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = HIDE_MS
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            val share = if (hiding) it.animatedFraction else 1f - it.animatedFraction
            val hop = sin(it.animatedFraction * PI.toFloat()) * dp(HIDE_HOP_DP)
            peekWindow?.update(
                (restX + (peekX - restX) * share).toInt(),
                (restY + (peekY - restY) * share - hop).toInt(),
                -1, -1,
            )
            peek?.peekShare = share
            peek?.rotation = PEEK_TILT * share
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) = arrived()
        })
        start()
    }
}

/** A small dot inside a larger touch area, so it stays quiet but easy to grab. */
internal fun MainActivity.quietHandle() = android.graphics.drawable.InsetDrawable(
    rounded(Color.WHITE, 7).apply { setStroke(dp(2), ROAST) },
    dp(11),
)

internal fun MainActivity.hideShapeHandles() {
    shapeHandles.forEach { it.dismiss() }
    shapeHandles.clear()
}

/** Two handles that stay on a snapped shape until the next stroke, so it can still be adjusted. */
internal fun MainActivity.showShapeHandles(kind: BrushKind, shape: FloatArray, pressure: Float) {
    hideShapeHandles()
    val size = dp(36)
    var current = shape
    var anchors = shapeAnchors(shape)
    fun place(window: PopupWindow, end: Int) {
        val spot = canvas.canvasToScreen(anchors[end], anchors[end + 1])
        window.update(spot[0].toInt() - size / 2, spot[1].toInt() - size / 2, -1, -1)
    }
    listOf(0, 2).forEach { end ->
        val handle = View(this).apply {
            background = quietHandle()
            contentDescription = tr("Adjust shape")
        }
        val window = PopupWindow(handle, size, size).apply { isClippingEnabled = false }
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val point = canvas.screenToCanvas(event.rawX, event.rawY)
                    anchors = anchors.copyOf().also {
                        it[end] = point[0]
                        it[end + 1] = point[1]
                    }
                    place(window, end)
                }
                MotionEvent.ACTION_UP -> {
                    current = reshapeShape(current, shapeAnchors(current), anchors)
                    undoEdit()
                    canvas.redrawShape(kind, current, pressure)
                }
            }
            true
        }
        val spot = canvas.canvasToScreen(anchors[end], anchors[end + 1])
        window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0].toInt() - size / 2, spot[1].toInt() - size / 2)
        shapeHandles.add(window)
    }
}

/** The overlay exists only while a note is open, so drawing never pays for it. */
internal fun MainActivity.showNoteMarks(marks: List<NoteMark>) {
    if (marks.isEmpty()) {
        noteWindow?.dismiss()
        noteWindow = null
        noteOverlay = null
        return
    }
    val overlay = noteOverlay ?: NoteOverlay(this, document.width, document.height, canvas::canvasToScreen).also {
        noteOverlay = it
        noteWindow = PopupWindow(it, canvas.width, canvas.height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
    }
    overlay.show(marks)
}

/** Places the bubble beside the companion, on whichever side has room. */
internal fun MainActivity.bubbleSpot(width: Int, height: Int): IntArray {
    val size = dp(56)
    val gap = dp(2)
    val right = companionX + size + gap
    val x = if (right + width <= canvas.width) right else max(0, companionX - gap - width)
    val y = (companionY + size / 2 - height / 2).coerceIn(0, max(0, canvas.height - height))
    return intArrayOf(x, y)
}

internal fun MainActivity.mutedNotes() = preferences.getStringSet("mutedNotes", emptySet()).orEmpty()

internal fun MainActivity.mutedTopics(): Map<String, Int> =
    preferences.getString("mutedTopics", "").orEmpty().split('|').filter { it.contains('=') }
        .associate { it.substringBefore('=') to (it.substringAfter('=').toIntOrNull() ?: 0) }

internal fun MainActivity.muteNote(tip: Tip) {
    val topics = mutedTopics().toMutableMap()
    topics[tip.topic] = (topics[tip.topic] ?: 0) + 1
    preferences.edit()
        .putStringSet("mutedNotes", mutedNotes() + tip.text)
        .putString("mutedTopics", topics.entries.joinToString("|") { "${it.key}=${it.value}" })
        .apply()
    companionSection = 0
    rerender("companion", ::companionPanel)
}

internal fun MainActivity.compareVariations(family: List<ArtworkInfo>) {
    saver.execute {
        val readable = family.mapNotNull { art ->
            val bitmap = BitmapFactory.decodeFile(store.thumbnail(art.id).path) ?: return@mapNotNull null
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            art to analyzeArtwork(pixels, bitmap.width, bitmap.height)
        }
        val best = readable.getOrNull(clearestAtASmallSize(readable.map { it.second }))?.first
        runOnUiThread {
            comparison = best?.let { tr("%1 reads clearest at a small size. Its lights and darks separate the most.", it.name) }
            companionSection = 6
            rerender("companion", ::companionPanel)
        }
    }
}

internal fun MainActivity.companionTips(): List<Tip> = withoutMuted(allTips(), mutedNotes(), mutedTopics())

internal fun MainActivity.allTips(): List<Tip> = listOfNotNull(
    progress?.let { Tip("Progress", it) },
    coverNote,
    referenceMatch?.let {
        Tip(
            "Your references",
            listOfNotNull(
                it.summary, it.advice,
                matchedBoards[it.weakest]?.firstOrNull()?.let { board -> tr("From your %1 references.", tr(board)) },
            ).joinToString(" "),
            it.why,
            if (it.marksCanvas) {
                listOf(NoteMark(tr("Furthest from your reference"), MarkShape.RING, it.farthest.first, it.farthest.second, 0.07f))
            } else {
                emptyList()
            },
            NoteAction.OPEN_REFERENCE,
        )
    },
    perspectiveLog.summary()?.let {
        Tip(
            "Perspective", it, tr("A straight line counts as drifted when it's over 4° from the guide."),
            perspectiveLog.driftedLine?.let { line ->
                listOf(
                    NoteMark(
                        tr("This line drifts"), MarkShape.LINE,
                        line[0] / document.width, line[1] / document.height,
                        line[2] / document.width, line[3] / document.height,
                    ),
                )
            }.orEmpty(),
            NoteAction.OPEN_GUIDES,
        )
    },
) + report?.tips.orEmpty()

internal fun MainActivity.companionPanel(): View = FrameLayout(this).apply {
    addView(companionNote())
    addView(
        iconButton(R.drawable.ic_hidden, tr("Hide companion")) { setCompanionVisible(false) }.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            tooltipText = contentDescription
        },
        FrameLayout.LayoutParams(dp(HIDE_BUTTON_DP), dp(HIDE_BUTTON_DP), Gravity.TOP or Gravity.END),
    )
}

internal fun MainActivity.companionNote(): View = warmupFeedbackNote() ?: column().apply {
    // Keeps the first lines clear of the hide button in the corner.
    fun beside(view: View) = view.apply { setPaddingRelative(0, 0, dp(HIDE_BUTTON_DP), 0) }
    val tips = companionTips()
    val tip = tips.getOrNull(tipIndex.mod(max(tips.size, 1)))
    if (tip == null) {
        addView(beside(label(tr("Draw a little more, then pause. I'll have a note for you."), 14f)))
    } else {
        addView(beside(noteHeader(tip, tips)))
        gapped(label(tip.text, 15f).apply { setLineSpacing(0f, 1.1f) })
        // What to do about the note comes first; everything else about it sits quietly below.
        gapped(
            wrapRow(
                listOfNotNull(
                    noteChip(tip),
                    smallChip(tr("Next")) {
                        tipIndex++
                        rerender("companion", ::companionPanel)
                    }.takeIf { tips.size > 1 },
                ),
            ),
        )
        gapped(View(context).apply { setBackgroundColor(SURFACE_RAISED) }.also { it.minimumHeight = dp(1) })
    }
    val actions = ArrayList<View>()
    if (tip?.why?.isNotEmpty() == true) {
        actions += smallChip(tr("Why"), companionSection == 1) {
            companionSection = if (companionSection == 1) 0 else 1
            rerender("companion", ::companionPanel)
        }
    }
    if (referenceMatch != null) {
        actions += smallChip(tr("Match"), companionSection == 3) {
            companionSection = if (companionSection == 3) 0 else 3
            rerender("companion", ::companionPanel)
        }
    }
    if (report?.ideas?.isNotEmpty() == true) {
        actions += smallChip(tr("Idea"), companionSection == 5) {
            if (companionSection == 5) ideaIndex++
            companionSection = 5
            rerender("companion", ::companionPanel)
        }
    }
    actions += smallChip(tr("Companion"), companionSection == 2) {
        companionSection = if (companionSection == 2) 0 else 2
        rerender("companion", ::companionPanel)
    }
    gapped(wrapRow(actions))
    report?.ideas?.takeIf { companionSection == 5 && it.isNotEmpty() }?.let { ideas ->
        val idea = ideas[ideaIndex.mod(ideas.size)]
        gapped(label(tr("Idea"), 12f, MUTED_TEXT))
        addView(label(idea.text, 14f))
        val brush = (BrushKind.entries + customBrushes).firstOrNull { it.id == idea.brushId }
        if (brush != null || idea.accentHue != null) {
            gapped(
                wrapRow(
                    listOf(
                        smallChip(tr("Try it"), main = true) {
                            brush?.let(::selectTool)
                            idea.accentHue?.let { hue ->
                                flashPickRing(
                                    Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.85f)),
                                    companionX + dp(28).toFloat(),
                                    companionY.toFloat(),
                                )
                            }
                            closePanel()
                        },
                    ),
                ),
            )
        }
    }
    val match = referenceMatch
    if (companionSection == 3 && match != null) {
        gapped(
            label(
                when (matchedScope) {
                    ReferenceScope.OPEN -> tr("Compared with your open references")
                    ReferenceScope.BOARDS -> tr("Compared with: %1", matchedBoards.values.flatten().distinct().joinToString(", ") { tr(it) })
                    ReferenceScope.STARRED -> tr("Compared with your starred references")
                    ReferenceScope.NEWEST -> tr("Compared with your %1 newest references", matchedFiles.size)
                },
                12f, MUTED_TEXT,
            ),
        )
        match.areas.forEach { area ->
            gapped(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(tr(area.name), 13f, MUTED_TEXT), LinearLayout.LayoutParams(dp(96), -2))
                    addView(
                        android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                            max = 100
                            progress = (area.score * 100).roundToInt()
                            progressTintList = ColorStateList.valueOf(ACCENT)
                            contentDescription = tr("%1 match", tr(area.name))
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                },
            )
        }
        if (match.colors.isNotEmpty()) {
            gapped(label(tr("Colors to try"), 13f, MUTED_TEXT))
            addView(
                LinearLayout(context).apply {
                    match.colors.forEach { color ->
                        addView(
                            View(context).apply {
                                background = rounded(color, 8)
                                contentDescription = tr("Use this color")
                                setOnClickListener { spot ->
                                    val place = IntArray(2).also(spot::getLocationOnScreen)
                                    flashPickRing(color, place[0] + spot.width / 2f, place[1].toFloat())
                                }
                            },
                            LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(3) },
                        )
                    }
                },
            )
        }
    }
    if (companionSection == 1 && tip != null) {
        gapped(label(tip.why, 13f, MUTED_TEXT))
        val current = report
        val images = ArrayList<Pair<String, Bitmap?>>()
        if (tip.topic == "Your references" && match != null) {
            images += tr("Yours") to BitmapFactory.decodeFile(store.thumbnail(document.id).path)
            images += tr("Closest reference") to matchedFiles.getOrNull(match.closest)?.let { decodeReference(it, dp(150)) }
        } else if (current != null && (tip.topic == "Values" || tip.topic == "Silhouette")) {
            val pixels = if (tip.topic == "Values") current.values else current.silhouette
            images += tr("Preview") to Bitmap.createBitmap(pixels, current.width, current.height, Bitmap.Config.ARGB_8888)
        }
        if (images.isNotEmpty()) {
            gapped(
                LinearLayout(context).apply {
                    images.forEach { (name, bitmap) ->
                        addView(
                            column().apply {
                                addView(label(name, 12f, MUTED_TEXT))
                                addView(
                                    ImageView(context).apply {
                                        setImageBitmap(bitmap)
                                        scaleType = ImageView.ScaleType.FIT_START
                                        contentDescription = name
                                    },
                                    LinearLayout.LayoutParams(-1, dp(96)),
                                )
                            },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) },
                        )
                    }
                },
            )
        }
    }
    if (companionSection == 6) comparison?.let { gapped(label(it, 14f)) }
    if (companionSection == 2) {
        val family = store.variations(document.id)
        gapped(
            wrapRow(
                listOfNotNull(
                    tip?.let { note -> smallChip(tr("Not useful")) { muteNote(note) } },
                    if (family.size > 1) smallChip(tr("Compare")) { compareVariations(family) } else null,
                ) +
                    (
                        if (mutedNotes().isEmpty()) {
                            emptyList()
                        } else {
                            listOf(
                                smallChip(tr("Bring notes back")) {
                                    preferences.edit().remove("mutedNotes").remove("mutedTopics").apply()
                                    rerender("companion", ::companionPanel)
                                },
                            )
                        }
                    ),
            ),
        )
        gapped(
            LinearLayout(context).apply {
                CompanionLook.entries.forEach { look ->
                    addView(
                        FrameLayout(context).apply {
                            if (companion.look == look) background = rounded(SURFACE_RAISED, 12)
                            val locked = isLocked(look)
                            contentDescription = if (locked) tr("%1, locked", tr(look.label)) else tr(look.label)
                            setOnClickListener { if (locked) offerFlatWhite() else chooseCompanion(look) }
                            val preview = CompanionView(context).also {
                                it.look = look
                                it.still = true
                                it.bodyColor = canvas.brushColor
                                it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                if (locked) it.alpha = LOCKED_ALPHA
                            }
                            addView(preview, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
                            if (locked) {
                                addView(
                                    ImageView(context).apply {
                                        setImageResource(R.drawable.ic_lock)
                                        background = rounded(SURFACE, 9)
                                        setPadding(dp(2), dp(2), dp(2), dp(2))
                                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                    },
                                    FrameLayout.LayoutParams(dp(18), dp(18), Gravity.BOTTOM or Gravity.END),
                                )
                            }
                        },
                        LinearLayout.LayoutParams(0, dp(48), 1f),
                    )
                }
            },
        )
    }
}

/** What the note is about, and a dot for each note there is, with this one lit. */
internal fun MainActivity.noteHeader(tip: Tip, tips: List<Tip>): View = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    addView(
        ImageView(context).apply {
            setImageResource(topicIcon(tip.topic))
            background = rounded(SURFACE_RAISED, 14)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },
        LinearLayout.LayoutParams(dp(28), dp(28)),
    )
    addView(label(tr(tip.topic), 13f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
    if (tips.size > 1) {
        val current = tips.indexOf(tip)
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                contentDescription = tr("Note %1 of %2", current + 1, tips.size)
                tips.indices.forEach { index ->
                    addView(
                        View(context).apply { background = rounded(if (index == current) ACCENT else MUTED_TEXT, 3).apply { alpha = if (index == current) 255 else 110 } },
                        LinearLayout.LayoutParams(dp(if (index == current) 12 else 5), dp(5)).apply { marginStart = dp(4) },
                    )
                }
            },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
        )
    }
}

internal fun MainActivity.topicIcon(topic: String) = when (topic) {
    "Palette" -> R.drawable.ic_palette
    "Values" -> R.drawable.ic_adjust
    "Light" -> R.drawable.ic_fx_light
    "Silhouette" -> R.drawable.ic_figure
    "Your references" -> R.drawable.ic_references
    "Next step" -> R.drawable.ic_brush
    "Composition", "Perspective" -> R.drawable.ic_view
    else -> R.drawable.ic_companion
}

/** One tap from a note to the tool that helps with it. */
internal fun MainActivity.noteChip(tip: Tip): View? {
    fun toggle(active: Boolean, on: String, off: String, change: () -> Unit) = smallChip(if (active) off else on, main = true) {
        change()
        canvas.post { applyViewOptions() }
        rerender("companion", ::companionPanel)
    }
    fun open(name: String, run: () -> Unit) = smallChip(name, main = true) {
        closePanel()
        run()
    }
    return when (tip.action) {
        NoteAction.SEE_VALUES -> toggle(viewMode == 1, tr("See in gray"), tr("Back to color")) {
            viewMode = if (viewMode == 1) 0 else 1
        }
        NoteAction.CHECK_SHAPES -> toggle(viewMode == 2, tr("See big shapes"), tr("Back to color")) {
            viewMode = if (viewMode == 2) 0 else 2
        }
        NoteAction.SHOW_THIRDS -> toggle(guide == 1, tr("Show thirds"), tr("Hide thirds")) {
            guide = if (guide == 1) 0 else 1
        }
        NoteAction.OPEN_COLORS -> open(tr("Open colors")) {
            colorBeforePanel = canvas.brushColor
            showPanel("color", colorPanel())
        }
        NoteAction.OPEN_GUIDES -> open(tr("Open guides")) { showPanel("view", viewPanel()) }
        NoteAction.BLOCK_IN -> open(tr("Use Chalk")) {
            BrushKind.entries.firstOrNull { it.id == "chalk" }?.let(::selectTool)
        }
        NoteAction.SHADOW_LAYER -> open(tr("Add a shadow layer")) {
            addLayer()
            activeLayer()?.let { layer -> editLayers(structural = false) { layer.blend = 1 } }
        }
        NoteAction.OPEN_REFERENCE -> {
            val file = referenceMatch?.let { matchedFiles.getOrNull(it.closest) }
            if (file == null || references.containsKey(file.name)) null else open(tr("Open this reference")) { toggleReference(file) }
        }
        null -> null
    }
}

/** The Flat white waits for its purchase, unless it's already your companion from an earlier version. */
internal fun MainActivity.isLocked(look: CompanionLook) =
    look == CompanionLook.FLAT_WHITE && !flatWhite.owned && companion.look != CompanionLook.FLAT_WHITE

/** Shows the Flat white steaming, and offers it through Google Play. */
internal fun MainActivity.offerFlatWhite() {
    val dialog = android.app.Dialog(this)
    val body = column().apply {
        background = rounded(SURFACE, 20)
        setPadding(dp(22), dp(20), dp(22), dp(20))
        gravity = Gravity.CENTER_HORIZONTAL
        addView(
            CompanionView(context).apply {
                look = CompanionLook.FLAT_WHITE
                bodyColor = canvas.brushColor
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(96), dp(96)),
        )
        gapped(label(tr("Flat white"), 18f).apply { gravity = Gravity.CENTER })
        gapped(
            label(tr("A steaming flat white that keeps you company, even while it hides. Buying it supports Cappuccino, which stays free and ad-free for everyone."), 14f, MUTED_TEXT)
                .apply { gravity = Gravity.CENTER },
        )
        val price = flatWhite.price
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER
                addView(smallChip(tr("Not now")) { dialog.dismiss() })
                if (price != null) {
                    addView(
                        smallChip(tr("Support Cappuccino · %1", price), main = true) {
                            dialog.dismiss()
                            pendingFlatWhite = true
                            if (!flatWhite.buy(this@offerFlatWhite)) say(tr("Google Play couldn't open the purchase. Try again in a moment."))
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
                    )
                }
            },
        )
        if (price == null) gapped(label(tr("Buying it needs Google Play. Install Cappuccino from the Play Store, then try again."), 12f, MUTED_TEXT).apply { gravity = Gravity.CENTER })
    }
    dialog.setContentView(body)
    dialog.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        setLayout(min(dp(400), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    dialog.show()
}

/** Once Play confirms the purchase, the Flat white joins you right away. */
internal fun MainActivity.flatWhiteChanged() = runOnUiThread {
    if (isDestroyed) return@runOnUiThread
    if (flatWhite.owned && pendingFlatWhite) {
        pendingFlatWhite = false
        chooseCompanion(CompanionLook.FLAT_WHITE)
        say(tr("Thank you for supporting Cappuccino!"), long = true)
    }
    rerender("companion", ::companionPanel)
}

internal fun MainActivity.chooseCompanion(look: CompanionLook) {
    companion.look = look
    preferences.edit().putString("mascot", look.name).apply()
    peek?.look = look
    peekHands?.look = look
    rerender("companion", ::companionPanel)
}
