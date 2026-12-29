package art.cappuccino.paint

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Animation and time-lapse. Part of MainActivity, which holds the state.

private const val ANIMATION_SIDE = 1280
private const val ANIMATION_SECONDS = 6

internal fun MainActivity.askTimelapseLength() = choiceSheet(
    tr("Time-lapse length"),
    listOf(15, 30, 60).map { seconds -> SheetChoice(tr("%1 seconds", seconds)) { exportTimelapse(seconds) } } +
        SheetChoice(tr("Every saved moment")) { exportTimelapse(null) },
)

internal fun MainActivity.exportTimelapse(seconds: Int?) {
    val frames = store.timelapseFrames(document.id)
    if (frames.size < 2) {
        say(tr("Draw a little more to build a time-lapse"))
        return
    }
    val name = document.name
    val width = ArtworkStore.THUMBNAIL_WIDTH * 2
    val height = document.thumbnailHeight * 2
    say(tr("Exporting time-lapse"))
    val outro = CompanionView(this).apply {
        look = companion.look
        bodyColor = canvas.brushColor
        still = true
    }
    val signature = tr("Made with Cappuccino")
    saver.execute {
        val saved = runCatching {
            val target = store.exportTimelapseTarget(name)!!
            contentResolver.openFileDescriptor(target, "w")!!.use {
                TimelapseEncoder.encode(frames, width, height, seconds, it.fileDescriptor, outro, signature)
            }
        }.isSuccess
        runOnUiThread {
            val message = if (saved) tr("Saved to Movies/Cappuccino") else tr("Couldn't export this time-lapse")
            say(message, long = true)
        }
    }
}

/** How much each layer shows while animating, by id. Empty when the artwork isn't animated. */
internal fun MainActivity.animationShares(): Map<Int, Float> {
    if (!document.animation) return emptyMap()
    val current = if (playingFrame >= 0) playingFrame else document.layers.indexOfFirst { it.id == document.activeLayer }
    val shares = frameShares(
        document.layers.size, current, onionSkin && playingFrame < 0,
        preferences.getInt("onionDepth", 1), preferences.getFloat("onionStrength", ONION_SHARE),
    )
    return document.layers.withIndex().associate { (index, layer) -> layer.id to shares[index] }
}

internal fun MainActivity.setAnimation(on: Boolean) {
    stopPlaying()
    document.animation = on
    markUnsaved()
    syncLayers(structural = false)
    if (on) {
        showAnimationBar()
        say(tr("Each layer is a frame now. Add frames with +, and the frames beside this one show faintly."), long = true)
    } else {
        hideAnimationBar()
    }
}

internal fun MainActivity.hideAnimationBar() {
    animationBar?.let {
        chrome.remove(it)
        it.dismiss()
    }
    animationBar = null
    animationContent = null
}

internal fun MainActivity.showAnimationBar() {
    hideAnimationBar()
    val holder = FrameLayout(this)
    animationContent = holder
    animationBar = PopupWindow(holder, -2, -2).apply {
        showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
        chrome.add(this)
    }
    refreshAnimationBar()
}

internal fun MainActivity.refreshAnimationBar() {
    val holder = animationContent ?: return
    val window = animationBar ?: return
    val current = if (playingFrame >= 0) playingFrame else document.layers.indexOfFirst { it.id == document.activeLayer }
    holder.removeAllViews()
    val bar = pill().apply {
            setPadding(dp(8), dp(6), dp(8), dp(6))
            addView(chip(if (playingFrame >= 0) tr("Stop") else tr("Play"), playingFrame >= 0) { togglePlaying() })
            val frames = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            document.layers.forEachIndexed { index, layer ->
                frames.addView(
                    smallChip(if (layer.hold > 1) "${index + 1}·${layer.hold}" else "${index + 1}", index == current) {
                        stopPlaying()
                        selectLayer(layer)
                        refreshLayers()
                    },
                    LinearLayout.LayoutParams(if (layer.hold > 1) dp(44) else dp(32), -2).apply { marginStart = dp(4) },
                )
            }
            frames.addView(smallChip("+") { addLayer() }, LinearLayout.LayoutParams(dp(32), -2).apply { marginStart = dp(4) })
            addView(frames, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            fun gap() = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }
            addView(
                chip(tr("Onion skin"), onionSkin) {
                    onionSkin = !onionSkin
                    syncLayers(structural = false)
                    refreshAnimationBar()
                },
                gap(),
            )
            if (onionSkin) {
                val depth = preferences.getInt("onionDepth", 1)
                addView(
                    chip(tr("±%1", depth)) {
                        preferences.edit().putInt("onionDepth", ONION_DEPTHS[(ONION_DEPTHS.indexOf(depth) + 1).mod(ONION_DEPTHS.size)]).apply()
                        syncLayers(structural = false)
                        refreshAnimationBar()
                    }.apply { contentDescription = tr("Frames onion skin shows") },
                    gap(),
                )
                val strength = preferences.getFloat("onionStrength", ONION_SHARE)
                val strengthIndex = ONION_STRENGTHS.indexOfFirst { kotlin.math.abs(it - strength) < 0.01f }.coerceAtLeast(0)
                addView(
                    chip("${(strength * 100).roundToInt()}%") {
                        preferences.edit().putFloat("onionStrength", ONION_STRENGTHS[(strengthIndex + 1).mod(ONION_STRENGTHS.size)]).apply()
                        syncLayers(structural = false)
                        refreshAnimationBar()
                    }.apply { contentDescription = tr("Onion skin strength") },
                    gap(),
                )
            }
            val frame = document.layers.getOrNull(current)
            if (frame != null) {
                addView(
                    chip(tr("Hold ×%1", frame.hold), frame.hold > 1) {
                        frame.hold = frame.hold % MOST_HOLD + 1
                        markUnsaved()
                        refreshAnimationBar()
                    }.apply { contentDescription = tr("How long this frame stays") },
                    gap(),
                )
            }
            addView(
                chip(tr(document.playMode.label)) {
                    document.playMode = PlayMode.entries[(document.playMode.ordinal + 1) % PlayMode.entries.size]
                    markUnsaved()
                    refreshAnimationBar()
                },
                gap(),
            )
            addView(
                chip(tr("%1 fps", document.fps)) {
                    document.fps = ANIMATION_SPEEDS[(ANIMATION_SPEEDS.indexOf(document.fps) + 1).mod(ANIMATION_SPEEDS.size)]
                    markUnsaved()
                    refreshAnimationBar()
                },
                gap(),
            )
            addView(chip(tr("Video")) { exportAnimation(gif = false) }, gap())
            addView(chip(tr("GIF")) { exportAnimation(gif = true) }, gap())
        }
    // On a narrow screen the bar scrolls sideways instead of squeezing its buttons.
    holder.addView(
        HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        },
    )
    holder.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    window.update(min(holder.measuredWidth, canvas.width - dp(32)), holder.measuredHeight)
}

internal fun MainActivity.togglePlaying() {
    if (playingFrame >= 0) {
        stopPlaying()
        syncLayers(structural = false)
        return
    }
    if (document.layers.size < 2) {
        say(tr("Add a second frame to make an animation"))
        return
    }
    val start = document.layers.indexOfFirst { it.id == document.activeLayer }.coerceAtLeast(0)
    val order = playOrder(document.layers.map { it.hold }, document.playMode)
    playStep = order.indexOf(start).coerceAtLeast(0)
    playingFrame = start
    syncLayers(structural = false)
    handler.postDelayed(nextFrame, 1000L / document.fps)
}

internal fun MainActivity.stopPlaying() {
    playingFrame = -1
    handler.removeCallbacks(nextFrame)
}

/** Renders each frame alone and plays them a few times in a video. */
internal fun MainActivity.exportAnimation(gif: Boolean) {
    stopPlaying()
    val layers = document.layers.map { it.copy() }
    if (layers.size < 2) {
        say(tr("Add a second frame to make an animation"))
        return
    }
    val scale = min(1f, ANIMATION_SIDE / max(document.width, document.height).toFloat())
    val width = (document.width * scale).toInt() and 1.inv()
    val height = (document.height * scale).toInt() and 1.inv()
    val fps = document.fps
    val name = document.name
    val restore = animationShares()
    val dir = File(cacheDir, "animation").apply {
        deleteRecursively()
        mkdirs()
    }
    say(tr("Exporting animation"))
    canvas.snapshot { engine ->
        val pixels = ArtworkStore.pixelBuffer(width, height)
        val files = layers.indices.map { frame ->
            val shares = frameShares(layers.size, frame, onion = false)
            layers.forEachIndexed { index, layer -> applyLayerProperties(engine, layer, shares[index]) }
            pixels.rewind()
            NativeEngine.readComposite(engine, width, height, pixels)
            pixels.rewind()
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(pixels)
            File(dir, "frame-%04d.png".format(frame)).also { file ->
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
        layers.forEach { applyLayerProperties(engine, it, restore[it.id] ?: 1f) }
        val holds = layers.map { it.hold }
        val mode = document.playMode
        if (gif) {
            saver.execute {
                val saved = runCatching { saveGif(files, width, height, holds, mode, fps, name) }.isSuccess
                dir.deleteRecursively()
                runOnUiThread {
                    syncLayers(structural = false)
                    say(if (saved) tr("Saved to Pictures/Cappuccino") else tr("Couldn't export this animation"), long = true)
                }
            }
            return@snapshot
        }
        saver.execute {
            val pass = playOrder(holds, mode).size
            val loops = max(1, (ANIMATION_SECONDS * fps + pass - 1) / pass)
            val saved = runCatching {
                val target = store.exportVideoTarget(tr("%1 animation", name))!!
                contentResolver.openFileDescriptor(target, "w")!!.use {
                    TimelapseEncoder.encodeFrames(files, width, height, animationTimeline(holds, mode, loops), fps, it.fileDescriptor)
                }
            }.isSuccess
            dir.deleteRecursively()
            runOnUiThread {
                syncLayers(structural = false)
                say(if (saved) tr("Saved to Movies/Cappuccino") else tr("Couldn't export this animation"), long = true)
            }
        }
    }
}

/** Writes the frames as a GIF that plays as the animation does, holds and all. */
internal fun MainActivity.saveGif(files: List<File>, width: Int, height: Int, holds: List<Int>, mode: PlayMode, fps: Int, name: String) {
    val order = animationTimeline(holds, mode, 1)
    // Frames that hold become one longer frame, so the file stays small.
    val runs = ArrayList<Pair<Int, Int>>()
    order.forEach { frame ->
        if (runs.lastOrNull()?.first == frame) runs[runs.size - 1] = frame to runs.last().second + 1 else runs.add(frame to 1)
    }
    val pixels = files.map { file ->
        val bitmap = BitmapFactory.decodeFile(file.path)
        IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height); bitmap.recycle() }
    }
    val target = store.exportImageTarget(tr("%1 animation", name), "image/gif", "gif")!!
    contentResolver.openOutputStream(target)!!.use { out ->
        GifEncoder.encode(
            runs.map { pixels[it.first] }, width, height,
            runs.map { (it.second * 100f / fps).roundToInt() }, loop = mode != PlayMode.ONCE, out.buffered(),
        )
    }
}
