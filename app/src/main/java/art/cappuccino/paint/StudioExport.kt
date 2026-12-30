package art.cappuccino.paint

import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

// Exporting pictures, layers, and print files. Part of MainActivity, which holds the state.

private const val FINISH_NOTE_DELAY_MS = 3500L
private const val PREFLIGHT_WIDTH = 800

internal fun MainActivity.exportPanel(): View = column().apply {
    addView(label(tr("Export"), 16f))
    gapped(
        actionRow(R.drawable.ic_layers, tr("Design sheet"), tr("All variations on one page")) {
            closePanel()
            exportSheet()
        },
    )
    gapped(
        actionRow(R.drawable.ic_export, tr("Frames as PNGs"), tr("One image per thumbnail frame")) {
            closePanel()
            exportFrames()
        },
    )
    gapped(
        actionRow(
            R.drawable.ic_export, tr("Print-ready PDF"),
            if (document.print != null) tr("With bleed at 300 dpi, saved to Download") else tr("At 300 dpi, saved to Download"),
        ) {
            closePanel()
            exportPrintPdf()
        },
    )
    if (document.print != null) {
        gapped(
            actionRow(R.drawable.ic_export, tr("Front cover JPEG"), tr("Trimmed, for online stores and ebooks")) {
                closePanel()
                exportFrontCover()
            },
        )
    }
    gapped(
        actionRow(R.drawable.ic_export, tr("PNG image"), tr("Flattened, saved to Pictures")) {
            closePanel()
            exportPng()
        },
    )
    gapped(
        actionRow(R.drawable.ic_layersfile, tr("PSD file"), tr("Keeps your layers, saved to Download")) {
            closePanel()
            exportPsd()
        },
    )
    gapped(
        actionRow(R.drawable.ic_video, tr("Time-lapse"), tr("A video of your progress")) {
            closePanel()
            askTimelapseLength()
        },
    )
}

/** Sends one layer at a time through the GL thread, so a tablet isn't short of memory. */
internal fun MainActivity.exportPsd() {
    val layers = document.layers.map { it.copy() }
    val groups = document.groups.map { it.copy() }
    val name = document.name
    val width = document.width
    val height = document.height
    say(tr("Exporting PSD"))
    canvas.snapshot { engine ->
        val parts = layers.map { layer ->
            val pixels = ArtworkStore.pixelBuffer(width, height)
            // Other apps don't have every adjustment, so each one goes out as the picture it makes.
            if (layer.adjust != null) {
                NativeEngine.readAdjustedLayer(engine, layer.id, width, height, false, pixels)
            } else {
                NativeEngine.readLayer(engine, layer.id, pixels)
            }
            if (layer.maskId != 0 && layer.maskEnabled) {
                val mask = ArtworkStore.pixelBuffer(width, height)
                NativeEngine.readLayer(engine, layer.maskId, mask)
                applyMaskPixels(pixels, mask)
            }
            layer to pixels
        }
        val flat = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readComposite(engine, width, height, flat)
        saver.execute {
            val saved = runCatching {
                val flatLayers = parts.map { (layer, pixels) ->
                    val bytes = ByteArray(pixels.capacity())
                    pixels.rewind()
                    pixels.get(bytes)
                    PsdLayer(layer.name, layer.opacity, layer.visible, layer.blend, layer.clip, bytes)
                }
                val psdLayers = withPsdGroups(
                    flatLayers,
                    { index -> groups.firstOrNull { it.id == parts[index].first.groupId } },
                    { group -> psdFolder(group.name, group.opacity, group.visible) },
                )
                val merged = ByteArray(flat.capacity())
                flat.rewind()
                flat.get(merged)
                store.exportPsd(name, width, height, psdLayers, merged)
            }.getOrDefault(false)
            runOnUiThread {
                val message = if (saved) tr("Saved to Download/Cappuccino") else tr("Couldn't export this PSD")
                say(message, long = true)
            }
        }
    }
}

/** PSD layers carry their masks baked in, so they look the same in other apps. */
internal fun MainActivity.applyMaskPixels(pixels: java.nio.ByteBuffer, mask: java.nio.ByteBuffer) {
    for (index in 0 until pixels.capacity() step 4) {
        val hidden = mask.get(index + 3).toInt() and 0xFF
        if (hidden == 0) continue
        for (channel in 0 until 4) {
            val value = pixels.get(index + channel).toInt() and 0xFF
            pixels.put(index + channel, (value * (255 - hidden) / 255).toByte())
        }
    }
}

internal fun MainActivity.exportPng() {
    val name = document.name
    val width = document.width
    val height = document.height
    canvas.snapshot { engine ->
        val pixels = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readComposite(engine, width, height, pixels)
        saver.execute {
            val saved = runCatching { store.exportPng(name, width, height, pixels) }.getOrDefault(false)
            runOnUiThread {
                val message = if (saved) tr("Saved to Pictures/Cappuccino") else tr("Couldn't export this PNG")
                say(message, long = true)
                if (saved) celebrateFinish()
            }
        }
    }
}

/** Reads the flattened artwork into a bitmap off the GL thread, then hands it to [use]. */
internal fun MainActivity.withComposite(use: (Bitmap) -> Boolean, message: String, failed: String) {
    val width = document.width
    val height = document.height
    canvas.snapshot { engine ->
        val pixels = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readComposite(engine, width, height, pixels)
        saver.execute {
            val saved = runCatching {
                val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                pixels.rewind()
                image.copyPixelsFromBuffer(pixels)
                use(image).also { image.recycle() }
            }.getOrDefault(false)
            runOnUiThread {
                say(if (saved) message else failed, long = true)
                if (saved) celebrateFinish()
            }
        }
    }
}

/** Checks a book cover for print problems first, and asks before exporting one that has any. */
internal fun MainActivity.exportPrintPdf() {
    val print = document.print ?: return writePrintPdf()
    val width = PREFLIGHT_WIDTH
    val height = max(1, width * document.height / document.width)
    val texts = document.layers.filter { it.visible && it.text != null }.map { it.id to it.name }
    val findWidth = TEXT_FIND_WIDTH
    val findHeight = max(1, findWidth * document.height / document.width)
    val scale = document.width / findWidth.toFloat()
    say(tr("Checking your cover for print"))
    canvas.snapshot { engine ->
        val composite = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readComposite(engine, width, height, composite)
        val boxes = texts.mapNotNull { (id, name) ->
            val small = ArtworkStore.pixelBuffer(findWidth, findHeight)
            NativeEngine.readLayerThumbnail(engine, id, findWidth, findHeight, small)
            inkBounds(small, findWidth, findHeight)?.let { box ->
                PlacedBox(name, box[0] * scale, box[1] * scale, box[2] * scale, box[3] * scale)
            }
        }
        saver.execute {
            composite.rewind()
            val raw = composite.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
            val pixels = IntArray(raw.remaining()).also(raw::get)
            for (index in pixels.indices) {
                val value = pixels[index]
                pixels[index] = (value and 0xFF000000.toInt()) or
                    ((value and 0xFF) shl 16) or (value and 0xFF00) or ((value shr 16) and 0xFF)
            }
            val issues = preflight(print, pixels, width, height, boxes)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (issues.isEmpty()) writePrintPdf() else showPreflight(issues)
            }
        }
    }
}

/** The edges of what's drawn in a small copy of a layer: left, top, right, bottom, or null if it's empty. */
internal fun MainActivity.inkBounds(pixels: java.nio.ByteBuffer, width: Int, height: Int): FloatArray? {
    pixels.rewind()
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    for (y in 0 until height) {
        for (x in 0 until width) {
            if (pixels.get((y * width + x) * 4 + 3).toInt() and 0xFF <= 8) continue
            left = min(left, x)
            right = max(right, x + 1)
            top = min(top, y)
            bottom = max(bottom, y + 1)
        }
    }
    return if (right < 0) null else floatArrayOf(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}

internal fun MainActivity.showPreflight(issues: List<String>) {
    val dialog = android.app.Dialog(this)
    val body = column().apply {
        background = rounded(SURFACE, 20)
        setPadding(dp(20), dp(18), dp(20), dp(18))
        addView(label(tr("Before you print"), 18f))
        issues.forEach { gapped(label("• $it", 14f)) }
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.END
                addView(smallChip(tr("Fix first")) { dialog.dismiss() })
                addView(
                    smallChip(tr("Export anyway"), main = true) {
                        dialog.dismiss()
                        writePrintPdf()
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
                )
            },
        )
    }
    dialog.setContentView(body)
    dialog.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        setLayout(min(dp(480), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    dialog.show()
}

/** One page at the cover's exact print size, bleed included, or the canvas at 300 dpi. */
internal fun MainActivity.writePrintPdf() {
    val name = document.name
    val print = document.print
    val widthInches = print?.let { it.trimmedWidth + it.bleed * 2 } ?: (document.width / PRINT_DPI.toFloat())
    val heightInches = print?.let { it.trimHeight + it.bleed * 2 } ?: (document.height / PRINT_DPI.toFloat())
    say(tr("Making your PDF"))
    withComposite(
        { image -> store.exportPdf(name, image, widthInches, heightInches) },
        tr("Saved to Download/Cappuccino"), tr("Couldn't export this PDF"),
    )
}

/** The front panel alone, trimmed, as shops and ebooks show it. */
internal fun MainActivity.exportFrontCover() {
    val print = document.print ?: return
    val name = document.name
    val front = print.front()
    withComposite(
        { image ->
            val left = front[0].coerceIn(0, image.width - 1)
            val top = front[1].coerceIn(0, image.height - 1)
            val crop = Bitmap.createBitmap(image, left, top, min(front[2], image.width) - left, min(front[3], image.height) - top)
            store.exportJpeg(tr("%1 front cover", name), crop).also { crop.recycle() }
        },
        tr("Saved to Pictures/Cappuccino"), tr("Couldn't export this image"),
    )
}

/** After an export, the companion looks back at how far the piece came. */
internal fun MainActivity.celebrateFinish() {
    val now = latestSnapshot ?: return
    saver.execute {
        val first = store.firstSnapshot(document.id) ?: return@execute
        val note = finishNote(first, now)
        handler.postDelayed({
            if (!isDestroyed) {
                companion.cheer()
                say(note, long = true)
            }
        }, FINISH_NOTE_DELAY_MS)
    }
}
